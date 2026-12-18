package com.gitpocket.app.vpn;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.net.VpnService;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.util.Log;

import androidx.core.app.NotificationCompat;
import androidx.core.app.ServiceCompat;

import com.gitpocket.app.MainActivity;
import com.gitpocket.app.R;
import com.gitpocket.app.core.AppPrefs;
import com.gitpocket.app.core.NetworkUtils;
import com.gitpocket.app.dns.DnsPacket;
import com.gitpocket.app.dns.DnsWire;
import com.gitpocket.app.dns.DohClient;
import com.gitpocket.app.dns.DohProvider;

import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;

/**
 * DNS-only VPN: establishes a tiny point-to-point TUN network whose only route is
 * the virtual DNS server (10.26.0.1). All DNS questions are relayed to DoH over
 * bootstrap IPs; regular page/download traffic never enters this tunnel.
 */
public class GitDnsVpnService extends VpnService {
    private static final String TAG = "GitDnsVpnService";
    public static final String ACTION_START = "com.gitpocket.app.action.VPN_START";
    public static final String ACTION_STOP = "com.gitpocket.app.action.VPN_STOP";

    private static final String CHANNEL_ID = "gitpocket_vpn";
    private static final int NOTIFICATION_ID = 2001;
    private static final String VPN_ADDRESS = "10.26.0.2";
    private static final String DNS_ADDRESS = "10.26.0.1";
    private static final String VPN_NETWORK = "10.26.0.0";

    private volatile boolean running = false;
    private volatile boolean errorState = false;
    private ParcelFileDescriptor tun;
    private FileInputStream input;
    private FileOutputStream output;
    private Thread readerThread;
    private ExecutorService workers;
    private DohClient doh;
    private DohProvider provider;
    private final Object writeLock = new Object();
    private Handler mainHandler;

    @Override
    public void onCreate() {
        super.onCreate();
        mainHandler = new Handler(Looper.getMainLooper());
        createChannel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? ACTION_START : intent.getAction();
        if (ACTION_STOP.equals(action)) {
            errorState = false;
            releaseResources();
            VpnState.setStopped();
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE);
            stopSelf();
            return START_NOT_STICKY;
        }
        if (!running) {
            errorState = false;
            if (!startAsForeground(buildNotification("正在建立加密 DNS 通道…"))) {
                return START_NOT_STICKY;
            }
            startVpn();
        }
        return START_NOT_STICKY;
    }

    private boolean startAsForeground(Notification notification) {
        int type = Build.VERSION.SDK_INT >= 34 ? ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE : 0;
        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type);
            return true;
        } catch (Exception e) {
            Log.w(TAG, "startForeground failed", e);
            fail("无法启动前台服务：" + (e.getMessage() == null ? "系统限制" : e.getMessage()));
            return false;
        }
    }

    private void startVpn() {
        provider = DohProvider.fromId(AppPrefs.getProviderId(this));
        closeDoh();
        doh = new DohClient(provider);

        Builder builder = new Builder();
        builder.setSession("GitPocket 直连加速");
        builder.setMtu(1500);
        builder.addAddress(VPN_ADDRESS, 24);
        builder.addDnsServer(DNS_ADDRESS);
        // Only the virtual /24 containing our DNS server is routed into the TUN.
        builder.addRoute(VPN_NETWORK, 24);
        builder.setBlocking(true);
        builder.setMetered(false);
        try {
            builder.addDisallowedApplication(getPackageName());
        } catch (Exception ignored) {
        }

        ParcelFileDescriptor fd;
        try {
            fd = builder.establish();
        } catch (Exception e) {
            Log.w(TAG, "establish failed", e);
            fd = null;
        }
        if (fd == null) {
            fail("无法建立 VPN 通道，请确认已授予 VPN 权限并关闭其他 VPN 后重试");
            return;
        }

        try {
            tun = fd;
            input = new FileInputStream(fd.getFileDescriptor());
            output = new FileOutputStream(fd.getFileDescriptor());
            workers = Executors.newFixedThreadPool(6, r -> {
                Thread t = new Thread(r, "gitpocket-doh");
                t.setDaemon(true);
                return t;
            });
            running = true;
            VpnState.setRunning(provider.displayName, provider.id);
            updateNotification("运行中 · " + provider.displayName + " · 仅 DNS 加速");
            readerThread = new Thread(this::readLoop, "gitpocket-tun");
            readerThread.start();
        } catch (Exception e) {
            Log.w(TAG, "tun stream init failed", e);
            fail("无法打开 VPN 通道：" + e.getMessage());
        }
    }

    private void readLoop() {
        byte[] buffer = new byte[16384];
        while (running) {
            int length;
            try {
                length = input.read(buffer);
            } catch (IOException e) {
                if (running) {
                    postFail("VPN 通道已断开，请重新开启直连加速");
                }
                break;
            }
            if (length <= 0) {
                continue;
            }
            DnsPacket.UdpQuery query = DnsPacket.parseQuery(buffer, length);
            if (query == null) {
                continue;
            }
            ExecutorService pool = workers;
            if (pool == null) {
                continue;
            }
            try {
                pool.execute(() -> handleQuery(query));
            } catch (RejectedExecutionException ignored) {
            }
        }
    }

    private void handleQuery(DnsPacket.UdpQuery query) {
        long start = SystemClock.elapsedRealtime();
        DohClient client = doh;
        byte[] response;
        if (client == null) {
            return;
        }
        try {
            response = client.resolve(query.payload);
        } catch (Exception e) {
            response = DnsWire.buildErrorResponse(query.payload, query.payload.length, 2); // SERVFAIL
        }
        if (!running || response == null) {
            return;
        }
        byte[] packet = DnsPacket.buildUdpResponse(query, response);
        if (packet == null) {
            return;
        }
        synchronized (writeLock) {
            FileOutputStream out = output;
            if (out == null) {
                return;
            }
            try {
                out.write(packet);
                out.flush();
            } catch (IOException e) {
                return;
            }
        }
        String domain = DnsWire.questionName(query.payload, query.payload.length);
        List<String> ips = DnsWire.extractIPv4(response, response.length);
        String answer;
        if (!ips.isEmpty()) {
            answer = ips.get(0);
        } else if (DnsWire.rcode(response, response.length) == 0) {
            answer = "无 A 记录";
        } else {
            answer = "解析失败";
        }
        int latency = (int) Math.max(0L, SystemClock.elapsedRealtime() - start);
        if (domain != null) {
            VpnState.record(domain, answer, latency);
        }
    }

    private void postFail(String message) {
        Handler h = mainHandler;
        if (h != null) {
            h.post(() -> {
                if (running) {
                    fail(message);
                }
            });
        }
    }

    private void fail(String message) {
        releaseResources();
        errorState = true;
        VpnState.setError(message);
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE);
        stopSelf();
        NetworkUtils.toast(this, message);
    }

    private void releaseResources() {
        running = false;
        ParcelFileDescriptor oldTun = tun;
        tun = null;
        if (oldTun != null) {
            try {
                oldTun.close();
            } catch (IOException ignored) {
            }
        }
        if (input != null) {
            try {
                input.close();
            } catch (IOException ignored) {
            }
            input = null;
        }
        if (output != null) {
            try {
                output.close();
            } catch (IOException ignored) {
            }
            output = null;
        }
        if (readerThread != null) {
            readerThread.interrupt();
            readerThread = null;
        }
        if (workers != null) {
            workers.shutdownNow();
            workers = null;
        }
        closeDoh();
    }

    private void closeDoh() {
        if (doh != null) {
            doh.close();
            doh = null;
        }
    }

    @Override
    public void onRevoke() {
        releaseResources();
        errorState = false;
        VpnState.setStopped();
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE);
        stopSelf();
        super.onRevoke();
    }

    @Override
    public void onDestroy() {
        releaseResources();
        if (!errorState) {
            VpnState.setStopped();
        }
        super.onDestroy();
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm == null) {
                return;
            }
            NotificationChannel channel = new NotificationChannel(CHANNEL_ID, "直连加速",
                    NotificationManager.IMPORTANCE_LOW);
            channel.setDescription("GitPocket 的 DNS 加密解析状态");
            channel.setShowBadge(false);
            channel.enableVibration(false);
            nm.createNotificationChannel(channel);
        }
    }

    private Notification buildNotification(String text) {
        Intent open = new Intent(this, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent contentIntent = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Intent stop = new Intent(this, GitDnsVpnService.class).setAction(ACTION_STOP);
        PendingIntent stopIntent = PendingIntent.getService(this, 1, stop,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notif)
                .setContentTitle("GitPocket 直连加速")
                .setContentText(text)
                .setContentIntent(contentIntent)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setCategory(NotificationCompat.CATEGORY_SERVICE)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
                .addAction(R.drawable.ic_close, "断开", stopIntent)
                .build();
    }

    private void updateNotification(String text) {
        try {
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) {
                nm.notify(NOTIFICATION_ID, buildNotification(text));
            }
        } catch (Exception ignored) {
        }
    }
}
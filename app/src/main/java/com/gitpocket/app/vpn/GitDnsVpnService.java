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
import com.gitpocket.app.core.CrashLog;
import com.gitpocket.app.core.NetworkUtils;
import com.gitpocket.app.dns.DnsPacket;
import com.gitpocket.app.dns.DnsWire;
import com.gitpocket.app.dns.DohClient;
import com.gitpocket.app.dns.DohProvider;

import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.lang.reflect.Method;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;

/**
 * DNS-only VPN: establishes a tiny point-to-point TUN network whose only route is
 * the virtual DNS server (10.26.0.1). All DNS questions are relayed to DoH over
 * bootstrap IPs; regular page/download traffic never enters this tunnel.
 *
 * <p>Defensive notes: every entry point, worker and reader loop catches {@link Throwable}
 * so an OEM quirk or malformed packet degrades to an error state instead of killing
 * the process. Initialization runs on a background setup thread after the foreground
 * notification has been posted, keeping the 5-second ANR window safe.</p>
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
    private static final int WORKER_THREADS = 12;
    private static final String[] PREFETCH_HOSTS = {
            "github.com", "api.github.com", "github.githubassets.com",
            "avatars.githubusercontent.com", "raw.githubusercontent.com",
            "objects.githubusercontent.com", "codeload.github.com",
            "user-images.githubusercontent.com", "private-user-images.githubusercontent.com",
            "release-assets.githubusercontent.com", "gist.githubusercontent.com",
            "collector.github.com", "github.io", "github.dev"
    };
    private static final String[] PLAIN_FALLBACK_SERVERS = {"223.5.5.5", "119.29.29.29"};

    private volatile boolean running = false;
    private volatile boolean starting = false;
    private volatile boolean errorState = false;
    private volatile boolean foregroundStarted = false;
    private volatile ParcelFileDescriptor tun;
    private volatile FileInputStream input;
    private volatile FileOutputStream output;
    private volatile Thread readerThread;
    private volatile ExecutorService workers;
    private volatile ExecutorService setupExecutor;
    private volatile DohClient doh;
    private volatile DohProvider provider;
    private volatile boolean fallbackLogged;
    private final Object writeLock = new Object();
    private Handler mainHandler;

    @Override
    public void onCreate() {
        super.onCreate();
        mainHandler = new Handler(Looper.getMainLooper());
        setupExecutor = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "gitpocket-vpn-setup");
            t.setDaemon(true);
            return t;
        });
        try {
            createChannel();
        } catch (Throwable t) {
            CrashLog.mark(this, "vpn:createChannel error " + describe(t));
        }
        CrashLog.mark(this, "vpn:service created");
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        try {
            return handleStartCommand(intent);
        } catch (Throwable t) {
            Log.e(TAG, "onStartCommand failed", t);
            CrashLog.mark(this, "vpn:onStartCommand error " + describe(t));
            if (!foregroundStarted) {
                failNow("加速服务启动失败：" + describe(t));
            } else {
                postFail("加速服务启动失败：" + describe(t));
            }
            return START_NOT_STICKY;
        }
    }

    private int handleStartCommand(Intent intent) {
        String action = intent == null ? ACTION_START : intent.getAction();
        if (ACTION_STOP.equals(action)) {
            stopEverything();
            return START_NOT_STICKY;
        }
        if (running || starting) {
            return START_NOT_STICKY;
        }
        starting = true;
        errorState = false;
        VpnState.clearError();
        CrashLog.mark(this, "vpn:start requested provider=" + AppPrefs.getProviderId(this));

        Notification notification;
        try {
            notification = buildNotification("正在建立加密 DNS 通道…");
        } catch (Throwable t) {
            starting = false;
            failNow("无法创建通知：" + describe(t));
            return START_NOT_STICKY;
        }
        if (!startAsForeground(notification)) {
            starting = false;
            return START_NOT_STICKY;
        }
        ExecutorService setup = setupExecutor;
        if (setup == null) {
            starting = false;
            failNow("加速服务尚未就绪，请重试");
            return START_NOT_STICKY;
        }
        try {
            setup.execute(() -> {
                try {
                    startVpn();
                } catch (Throwable t) {
                    Log.e(TAG, "startVpn failed", t);
                    CrashLog.mark(this, "vpn:startVpn error " + describe(t));
                    postFail("启动直连加速失败：" + describe(t));
                }
            });
        } catch (Throwable t) {
            starting = false;
            failNow("无法调度加速初始化：" + describe(t));
        }
        return START_NOT_STICKY;
    }

    private boolean startAsForeground(Notification notification) {
        int type = Build.VERSION.SDK_INT >= 34 ? ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE : 0;
        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type);
            foregroundStarted = true;
            CrashLog.mark(this, "vpn:foreground ok type=" + type);
            return true;
        } catch (Throwable e) {
            Log.w(TAG, "startForeground failed", e);
            CrashLog.mark(this, "vpn:foreground error " + describe(e));
            failNow("无法启动前台服务：" + describe(e));
            return false;
        }
    }

    private void startVpn() {
        DohProvider selected = DohProvider.fromId(AppPrefs.getProviderId(this));
        provider = selected == null ? DohProvider.ALI : selected;
        closeDoh();
        fallbackLogged = false;
        DohClient client = new DohClient(provider);
        doh = client;

        Builder builder = new Builder();
        builder.setSession("GitPocket 直连加速");
        builder.setMtu(1500);
        builder.addAddress(VPN_ADDRESS, 24);
        builder.addDnsServer(DNS_ADDRESS);
        // Only the virtual /24 containing our DNS server is routed into the TUN.
        builder.addRoute(VPN_NETWORK, 24);
        builder.setBlocking(true);
        applyMeteredCompat(builder);
        // NOTE: deliberately do NOT call addDisallowedApplication(getPackageName()).
        // Our own WebView / API traffic must also resolve through this virtual DNS;
        // only 10.26.0.0/24 is routed into the tunnel, so all other traffic still
        // leaves through the underlying network, and the DoH client itself dials
        // fixed bootstrap IPs (no DNS lookup → no loop).

        ParcelFileDescriptor fd;
        try {
            fd = builder.establish();
        } catch (Throwable e) {
            Log.w(TAG, "establish failed", e);
            CrashLog.mark(this, "vpn:establish error " + describe(e));
            fd = null;
        }
        if (fd == null) {
            CrashLog.mark(this, "vpn:establish returned null");
            postFail("无法建立 VPN 通道，请确认已授予 VPN 权限并关闭其他 VPN 后重试");
            return;
        }

        synchronized (writeLock) {
            if (!starting || errorState) {
                // Stop was requested while we were establishing; drop the interface.
                CrashLog.mark(this, "vpn:stopped during setup");
                try {
                    fd.close();
                } catch (Throwable ignored) {
                }
                closeDoh();
                return;
            }
            try {
                tun = fd;
                input = new FileInputStream(fd.getFileDescriptor());
                output = new FileOutputStream(fd.getFileDescriptor());
                workers = Executors.newFixedThreadPool(WORKER_THREADS, r -> {
                    Thread t = new Thread(r, "gitpocket-doh");
                    t.setDaemon(true);
                    return t;
                });
                running = true;
                starting = false;
            } catch (Throwable e) {
                Log.w(TAG, "tun stream init failed", e);
                CrashLog.mark(this, "vpn:stream init error " + describe(e));
                try {
                    fd.close();
                } catch (Throwable ignored) {
                }
                postFail("无法打开 VPN 通道：" + describe(e));
                return;
            }
        }

        CrashLog.mark(this, "vpn:running provider=" + provider.id);
        VpnState.setRunning(provider.displayName, provider.id);
        updateNotification("运行中 · " + provider.displayName + " · DNS 加速");
        startPrefetch(client);
        Thread thread = new Thread(this::readLoop, "gitpocket-tun");
        thread.setDaemon(true);
        readerThread = thread;
        thread.start();
    }

    /**
     * VpnService.Builder.setMetered(boolean) only exists on Android 10 (API 29)+.
     * Calling it directly on Android 8/9 throws NoSuchMethodError. Keep the call behind a
     * version guard and reflection so older ART verifiers never resolve the missing method.
     */
    static boolean supportsMetered(int sdkInt) {
        return sdkInt >= Build.VERSION_CODES.Q;
    }

    @SuppressWarnings("JavaReflectionMemberAccess")
    private void applyMeteredCompat(Builder builder) {
        if (!supportsMetered(Build.VERSION.SDK_INT)) {
            return;
        }
        try {
            Method setMetered = Builder.class.getMethod("setMetered", boolean.class);
            setMetered.invoke(builder, false);
        } catch (Throwable t) {
            // OEM might hide the API even on newer releases; metered is only a hint.
            CrashLog.mark(this, "vpn:setMetered skipped " + describe(t));
        }
    }

    private void readLoop() {
        byte[] buffer = new byte[16384];
        FileInputStream in = input;
        if (in == null) {
            return;
        }
        try {
            while (running) {
                int length;
                try {
                    length = in.read(buffer);
                } catch (Throwable e) {
                    if (running) {
                        CrashLog.mark(this, "vpn:read ended " + describe(e));
                        postFail("VPN 通道已断开，请重新开启直连加速");
                    }
                    break;
                }
                if (length <= 0) {
                    continue;
                }
                DnsPacket.UdpQuery query;
                try {
                    query = DnsPacket.parseQuery(buffer, length);
                } catch (Throwable e) {
                    // Malformed or unexpected packet: ignore it instead of dying.
                    continue;
                }
                if (query == null) {
                    continue;
                }
                ExecutorService pool = workers;
                if (pool == null || !running) {
                    continue;
                }
                try {
                    pool.execute(() -> {
                        try {
                            handleQuery(query);
                        } catch (Throwable e) {
                            CrashLog.mark(this, "vpn:query error " + describe(e));
                        }
                    });
                } catch (RejectedExecutionException ignored) {
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable t) {
            if (running) {
                CrashLog.mark(this, "vpn:readLoop fatal " + describe(t));
                postFail("加速通道异常：" + describe(t));
            }
        }
    }

    /**
     * Warm the DoH TLS connection and prefill the DNS cache before the user opens a page.
     * Netd's first github.com query then either hits cache or joins the in-flight request.
     */
    private void startPrefetch(final DohClient client) {
        CrashLog.mark(this, "vpn:prefetch start hosts=" + PREFETCH_HOSTS.length);
        for (int lane = 0; lane < 4; lane++) {
            final int offset = lane;
            Thread t = new Thread(() -> {
                for (int i = offset; i < PREFETCH_HOSTS.length; i += 4) {
                    if (!running || doh != client) {
                        return;
                    }
                    try {
                        client.resolveIPv4(PREFETCH_HOSTS[i]);
                    } catch (Throwable ignored) {
                    }
                }
                CrashLog.mark(this, "vpn:prefetch lane done " + offset);
            }, "gitpocket-dns-prefetch-" + lane);
            t.setDaemon(true);
            t.start();
        }
    }

    /**
     * IPv4-only tunnel: answering AAAA/HTTPS locally with NODATA is correct for this network and
     * removes two useless DoH round-trips per domain. Browsers immediately use the A record.
     */
    static boolean isLocalNoDataType(int qtype) {
        return qtype == DnsWire.TYPE_AAAA || qtype == DnsWire.TYPE_HTTPS;
    }

    private byte[] resolvePlainUdpFallback(byte[] query) {
        for (String server : PLAIN_FALLBACK_SERVERS) {
            DatagramSocket socket = null;
            try {
                socket = new DatagramSocket();
                if (!protect(socket)) {
                    continue;
                }
                socket.setSoTimeout(900);
                InetAddress address = InetAddress.getByName(server);
                socket.send(new DatagramPacket(query, query.length, address, 53));
                byte[] buffer = new byte[2048];
                DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
                socket.receive(packet);
                byte[] response = Arrays.copyOf(packet.getData(), packet.getLength());
                if (DnsWire.isResponse(response, response.length)
                        && response[0] == query[0] && response[1] == query[1]) {
                    if (!fallbackLogged) {
                        fallbackLogged = true;
                        CrashLog.mark(this, "vpn:plain fallback ok server=" + server);
                    }
                    return response;
                }
            } catch (Throwable ignored) {
            } finally {
                if (socket != null) {
                    try {
                        socket.close();
                    } catch (Throwable ignored) {
                    }
                }
            }
        }
        return null;
    }

    private void handleQuery(DnsPacket.UdpQuery query) {
        long start = SystemClock.elapsedRealtime();
        DohClient client = doh;
        if (client == null || query == null) {
            return;
        }
        DnsWire.Question question = null;
        try {
            question = DnsWire.parseQuestion(query.payload, query.payload.length);
        } catch (Throwable ignored) {
        }
        boolean localNoData = question != null && isLocalNoDataType(question.type);
        byte[] response = null;
        String answerSource = null;
        try {
            if (localNoData) {
                response = DnsWire.buildNoDataResponse(query.payload, query.payload.length);
            } else {
                try {
                    response = client.resolve(query.payload);
                } catch (Throwable firstError) {
                    response = resolvePlainUdpFallback(query.payload);
                    if (response != null) {
                        answerSource = "备用 DNS";
                    }
                }
                if (response == null) {
                    response = DnsWire.buildErrorResponse(query.payload, query.payload.length, 2); // SERVFAIL
                }
            }
        } catch (Throwable e) {
            try {
                response = DnsWire.buildErrorResponse(query.payload, query.payload.length, 2); // SERVFAIL
            } catch (Throwable ignored) {
                return;
            }
        }
        if (!running || response == null) {
            return;
        }
        try {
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
                } catch (Throwable e) {
                    return;
                }
            }
            String domain = question != null ? question.name
                    : DnsWire.questionName(query.payload, query.payload.length);
            if (!localNoData) {
                List<String> ips = DnsWire.extractIPv4(response, response.length);
                String answer;
                if (!ips.isEmpty()) {
                    answer = ips.get(0);
                } else if (DnsWire.rcode(response, response.length) == 0) {
                    answer = "无 A 记录";
                } else {
                    answer = "解析失败";
                }
                if (answerSource != null) {
                    answer = answerSource + " · " + answer;
                }
                int latency = (int) Math.max(0L, SystemClock.elapsedRealtime() - start);
                if (domain != null) {
                    VpnState.record(domain, answer, latency);
                }
            }
        } catch (Throwable e) {
            CrashLog.mark(this, "vpn:reply error " + describe(e));
        }
    }

    private void postFail(String message) {
        if (!running && !starting) {
            return;
        }
        Handler h = mainHandler;
        if (h == null) {
            failNow(message);
            return;
        }
        h.post(() -> {
            if (running || starting) {
                fail(message);
            }
        });
    }

    private void failNow(String message) {
        fail(message);
    }

    private void fail(String message) {
        if (errorState && !running && !starting) {
            return;
        }
        String safe = message == null ? "直连加速启动失败" : message;
        CrashLog.mark(this, "vpn:fail " + safe);
        running = false;
        starting = false;
        errorState = true;
        foregroundStarted = false;
        releaseResources();
        VpnState.setError(safe);
        try {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE);
        } catch (Throwable ignored) {
        }
        try {
            stopSelf();
        } catch (Throwable ignored) {
        }
        NetworkUtils.toast(this, safe);
    }

    private void stopEverything() {
        CrashLog.mark(this, "vpn:stop requested");
        running = false;
        starting = false;
        errorState = false;
        foregroundStarted = false;
        releaseResources();
        VpnState.setStopped();
        try {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE);
        } catch (Throwable ignored) {
        }
        try {
            stopSelf();
        } catch (Throwable ignored) {
        }
    }

    private void releaseResources() {
        running = false;
        ParcelFileDescriptor oldTun;
        FileInputStream oldInput;
        FileOutputStream oldOutput;
        Thread oldReader;
        ExecutorService oldWorkers;
        synchronized (writeLock) {
            oldTun = tun;
            tun = null;
            oldInput = input;
            input = null;
            oldOutput = output;
            output = null;
            oldReader = readerThread;
            readerThread = null;
            oldWorkers = workers;
            workers = null;
        }
        if (oldInput != null) {
            try {
                oldInput.close();
            } catch (Throwable ignored) {
            }
        }
        if (oldOutput != null) {
            try {
                oldOutput.close();
            } catch (Throwable ignored) {
            }
        }
        if (oldTun != null) {
            try {
                oldTun.close();
            } catch (Throwable ignored) {
            }
        }
        if (oldReader != null) {
            try {
                oldReader.interrupt();
            } catch (Throwable ignored) {
            }
        }
        if (oldWorkers != null) {
            try {
                oldWorkers.shutdownNow();
            } catch (Throwable ignored) {
            }
        }
        closeDoh();
    }

    private void closeDoh() {
        DohClient old = doh;
        doh = null;
        if (old != null) {
            try {
                old.close();
            } catch (Throwable ignored) {
            }
        }
    }

    @Override
    public void onRevoke() {
        try {
            stopEverything();
        } catch (Throwable ignored) {
        }
        try {
            super.onRevoke();
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onDestroy() {
        try {
            releaseResources();
            if (!errorState) {
                VpnState.setStopped();
            }
            foregroundStarted = false;
            ExecutorService setup = setupExecutor;
            setupExecutor = null;
            if (setup != null) {
                setup.shutdownNow();
            }
        } catch (Throwable ignored) {
        }
        try {
            super.onDestroy();
        } catch (Throwable ignored) {
        }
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
        } catch (Throwable ignored) {
        }
    }

    private static String describe(Throwable t) {
        if (t == null) {
            return "未知错误";
        }
        String name = t.getClass().getSimpleName();
        String msg = t.getMessage();
        if (msg == null || msg.trim().isEmpty()) {
            return name;
        }
        String clean = msg.length() > 160 ? msg.substring(0, 160) + "…" : msg;
        return name + ": " + clean;
    }
}
package com.gitpocket.app.vpn;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import androidx.core.app.NotificationCompat;
import androidx.core.app.ServiceCompat;

import com.gitpocket.app.MainActivity;
import com.gitpocket.app.R;
import com.gitpocket.app.core.CrashLog;
import com.gitpocket.app.core.NetworkUtils;
import com.wireguard.android.backend.BackendException;
import com.wireguard.android.backend.GoBackend;
import com.wireguard.android.backend.Tunnel;
import com.wireguard.config.Config;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import okhttp3.Dns;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/**
 * Coordinates a real, full-tunnel Cloudflare WARP VPN built on WireGuard's GoBackend.
 *
 * <p>On first start the service registers a free WARP device, stores its WireGuard profile
 * locally, then tries a prioritised list of WARP entry points. A tunnel is only reported as
 * connected after Cloudflare's own trace endpoint confirms {@code warp=on}, so a plain direct
 * connection can never be mistaken for a working VPN. All device traffic (WebView, GitHub API,
 * downloads and other apps) is routed through the encrypted tunnel while it is active.</p>
 */
public class GitVpnService extends Service {
    private static final String TAG = "GitVpnService";
    public static final String ACTION_START = "com.gitpocket.app.action.GLOBAL_VPN_START";
    public static final String ACTION_STOP = "com.gitpocket.app.action.GLOBAL_VPN_STOP";
    private static final String CHANNEL_ID = "gitpocket_vpn";
    private static final int NOTIFICATION_ID = 2001;
    private static final String TUNNEL_NAME = "gitpocket";

    private final Object stateLock = new Object();
    private final Object tunnelLock = new Object();
    private volatile boolean running = false;
    private volatile boolean starting = false;
    private volatile boolean errorState = false;
    private volatile boolean foregroundStarted = false;
    private volatile int generation = 0;
    private volatile String activeEndpoint = "";
    private volatile boolean deliberateDown = false;
    private final Object lifecycleLock = new Object();
    private boolean awaitingDestroy = false;
    private CountDownLatch destroyLatch = null;

    private volatile ExecutorService executor;
    private volatile Handler mainHandler;
    private volatile GoBackend backend;
    private volatile SimpleTunnel tunnel;

    @Override
    public void onCreate() {
        super.onCreate();
        mainHandler = new Handler(Looper.getMainLooper());
        executor = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "gitpocket-warp");
            t.setDaemon(true);
            return t;
        });
        try {
            createChannel();
        } catch (Throwable t) {
            CrashLog.mark(this, "vpn:createChannel error " + describe(t));
        }
        CrashLog.mark(this, "vpn:service created (WARP full tunnel)");
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        try {
            String action = intent == null ? ACTION_START : intent.getAction();
            if (ACTION_STOP.equals(action)) {
                stopEverything();
                return START_NOT_STICKY;
            }
            return handleStart();
        } catch (Throwable t) {
            Log.e(TAG, "onStartCommand failed", t);
            CrashLog.mark(this, "vpn:onStartCommand error " + describe(t));
            if (!foregroundStarted) {
                failNow("全局加速启动失败：" + describe(t));
            } else {
                postFail("全局加速启动失败：" + describe(t));
            }
            return START_NOT_STICKY;
        }
    }

    private int handleStart() {
        final int gen;
        synchronized (stateLock) {
            if (running || starting) {
                return START_NOT_STICKY;
            }
            starting = true;
            errorState = false;
            generation++;
            gen = generation;
        }
        VpnState.clearError();
        CrashLog.mark(this, "vpn:start requested (WARP full tunnel)");

        Notification notification;
        try {
            notification = buildNotification("正在准备 WARP 全局加速…");
        } catch (Throwable t) {
            failNow("无法创建通知：" + describe(t));
            return START_NOT_STICKY;
        }
        if (!startAsForeground(notification)) {
            return START_NOT_STICKY;
        }
        ExecutorService pool = executor;
        if (pool == null) {
            failNow("加速服务尚未就绪，请重试");
            return START_NOT_STICKY;
        }
        try {
            pool.execute(() -> connect(gen));
        } catch (Throwable t) {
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

    private void connect(int gen) {
        try {
            // A previous session's GoBackend VpnService may still be shutting down; wait until
            // its onDestroy has reset WireGuard's static service future before starting again.
            awaitPendingDestroy(2500);
            if (!isStarting(gen)) {
                return;
            }
            WarpProfile profile = WarpStore.load(this);
            if (profile == null) {
                updateNotification("首次使用，正在注册 WARP 加速线路…");
                CrashLog.mark(this, "vpn:warp register start");
                profile = WarpClient.register();
                WarpStore.save(this, profile);
                CrashLog.mark(this, "vpn:warp registered host=" + profile.endpointHost);
            }
            if (!isStarting(gen)) {
                return;
            }

            List<String> candidates = WarpEndpoints.candidates(profile);
            String lastError = "";
            for (int i = 0; i < candidates.size(); i++) {
                if (!isStarting(gen)) {
                    return;
                }
                String endpoint = candidates.get(i);
                updateNotification("正在连接 WARP 线路 " + (i + 1) + "/" + candidates.size() + "…");
                try {
                    Config config = WarpTunnelConfig.build(profile, endpoint);
                    if (!bringUp(gen, config)) {
                        return;
                    }
                    Probe probe = probeTunnel();
                    if (probe.ok) {
                        boolean accepted;
                        synchronized (stateLock) {
                            accepted = starting && !errorState && generation == gen;
                            if (accepted) {
                                running = true;
                                starting = false;
                                activeEndpoint = endpoint;
                            }
                        }
                        if (!accepted) {
                            teardownLocked();
                            return;
                        }
                        profile.lastEndpoint = endpoint;
                        WarpStore.save(this, profile);
                        VpnState.setRunning("WARP 全局加速", "warp");
                        updateNotification("全局加速运行中 · WARP · " + endpoint);
                        CrashLog.mark(this, "vpn:warp up endpoint=" + endpoint
                                + " probe=" + probe.latencyMs + "ms");
                        return;
                    }
                    lastError = probe.error;
                    CrashLog.mark(this, "vpn:warp probe failed endpoint=" + endpoint
                            + " " + probe.error);
                } catch (Throwable t) {
                    lastError = describe(t);
                    CrashLog.mark(this, "vpn:warp attempt error endpoint=" + endpoint
                            + " " + lastError);
                }
                if (!isStarting(gen)) {
                    return;
                }
                teardownLocked();
                awaitPendingDestroy(2500);
            }
            String message = lastError.isEmpty() ? "所有 WARP 线路均不可用" : lastError;
            CrashLog.mark(this, "vpn:warp all candidates failed: " + message);
            postFail("全局加速连接失败：" + friendly(lastError) + " · 已尝试 " + candidates.size() + " 条线路");
        } catch (Throwable t) {
            Log.e(TAG, "WARP connect failed", t);
            CrashLog.mark(this, "vpn:warp connect error " + describe(t));
            if (isStarting(gen)) {
                postFail("全局加速连接失败：" + friendly(describe(t)));
            }
        }
    }

    private boolean isStarting(int gen) {
        return starting && !errorState && generation == gen;
    }

    private GoBackend ensureBackend() {
        GoBackend b = backend;
        if (b != null) {
            return b;
        }
        synchronized (tunnelLock) {
            if (backend == null) {
                backend = new GoBackend(getApplicationContext());
            }
            return backend;
        }
    }

    private boolean bringUp(int gen, Config config) throws Exception {
        synchronized (tunnelLock) {
            if (!isStarting(gen)) {
                return false;
            }
            GoBackend b = ensureBackend();
            if (tunnel == null) {
                tunnel = new SimpleTunnel();
            }
            b.setState(tunnel, Tunnel.State.UP, config);
            return true;
        }
    }

    private void teardownLocked() {
        synchronized (tunnelLock) {
            GoBackend b = backend;
            SimpleTunnel t = tunnel;
            if (b == null || t == null) {
                return;
            }
            boolean wasUp;
            try {
                wasUp = b.getState(t) == Tunnel.State.UP;
            } catch (Throwable e) {
                wasUp = false;
            }
            if (!wasUp) {
                return;
            }
            synchronized (lifecycleLock) {
                if (!awaitingDestroy) {
                    awaitingDestroy = true;
                    destroyLatch = new CountDownLatch(1);
                }
            }
            deliberateDown = true;
            try {
                b.setState(t, Tunnel.State.DOWN, null);
            } catch (Throwable ignored) {
                try {
                    b.setState(t, Tunnel.State.DOWN, null);
                } catch (Throwable ignored2) {
                }
            } finally {
                deliberateDown = false;
            }
        }
    }

    /**
     * Waits for WireGuard's internal VpnService to be fully destroyed. GoBackend reuses its
     * static service future, so starting the next endpoint before onDestroy would make that
     * pending stop tear down the brand-new tunnel.
     */
    private void awaitPendingDestroy(long timeoutMs) {
        CountDownLatch latch;
        synchronized (lifecycleLock) {
            if (!awaitingDestroy) {
                return;
            }
            latch = destroyLatch;
        }
        if (latch == null) {
            return;
        }
        try {
            if (!latch.await(timeoutMs, TimeUnit.MILLISECONDS)) {
                CrashLog.mark(this, "vpn:wait GoBackend destroy timeout");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /**
     * Probes 1.1.1.1 by IP (no DNS dependency) through the fresh tunnel. Cloudflare reports
     * warp=on only when traffic actually exits through WARP.
     */
    private Probe probeTunnel() {
        long start = SystemClock.elapsedRealtime();
        OkHttpClient client = new OkHttpClient.Builder()
                .dns(Dns.SYSTEM)
                .connectTimeout(4500, TimeUnit.MILLISECONDS)
                .readTimeout(5, TimeUnit.SECONDS)
                .writeTimeout(5, TimeUnit.SECONDS)
                .callTimeout(5, TimeUnit.SECONDS)
                .followRedirects(false)
                .build();
        try {
            Request request = new Request.Builder()
                    .url(WarpEndpoints.PROBE_URL)
                    .header("User-Agent", "GitPocket/1.1 (Android)")
                    .header("Connection", "close")
                    .build();
            try (Response response = client.newCall(request).execute()) {
                String body = response.body() == null ? "" : response.body().string();
                long ms = Math.max(1L, SystemClock.elapsedRealtime() - start);
                if (!response.isSuccessful()) {
                    return new Probe(false, "探测 HTTP " + response.code(), ms);
                }
                if (!WarpEndpoints.isWarpTrace(body)) {
                    return new Probe(false, "流量未经过 WARP", ms);
                }
                return new Probe(true, "", ms);
            }
        } catch (Throwable t) {
            long ms = Math.max(1L, SystemClock.elapsedRealtime() - start);
            return new Probe(false, describe(t), ms);
        } finally {
            try {
                client.dispatcher().executorService().shutdown();
                client.connectionPool().evictAll();
            } catch (Throwable ignored) {
            }
        }
    }

    private void postFail(String message) {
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
        String safe = message == null ? "全局加速启动失败" : message;
        CrashLog.mark(this, "vpn:fail " + safe);
        final int stopGen;
        synchronized (stateLock) {
            running = false;
            starting = false;
            errorState = true;
            generation++;
            stopGen = generation;
        }
        cleanupAsync(stopGen);
        VpnState.setError(safe);
        foregroundStarted = false;
        try {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE);
        } catch (Throwable ignored) {
        }
        try {
            stopSelf();
        } catch (Throwable ignored) {
        }
        Handler h = mainHandler;
        if (h != null) {
            h.post(() -> NetworkUtils.toast(this, safe));
        } else {
            NetworkUtils.toast(this, safe);
        }
    }

    private void stopEverything() {
        CrashLog.mark(this, "vpn:stop requested");
        final int stopGen;
        synchronized (stateLock) {
            running = false;
            starting = false;
            errorState = false;
            generation++;
            stopGen = generation;
            activeEndpoint = "";
        }
        VpnState.setStopped();
        foregroundStarted = false;
        try {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE);
        } catch (Throwable ignored) {
        }
        cleanupAsync(stopGen);
        try {
            stopSelf();
        } catch (Throwable ignored) {
        }
    }

    private void cleanupAsync(int stopGen) {
        Thread t = new Thread(() -> {
            synchronized (tunnelLock) {
                if (generation == stopGen) {
                    teardownLocked();
                }
            }
        }, "gitpocket-warp-down");
        t.setDaemon(true);
        t.start();
    }

    @Override
    public void onDestroy() {
        boolean wasActive = running || starting;
        synchronized (stateLock) {
            running = false;
            starting = false;
            generation++;
        }
        try {
            teardownLocked();
        } catch (Throwable ignored) {
        }
        try {
            if (!errorState && wasActive) {
                VpnState.setStopped();
            }
            foregroundStarted = false;
            ExecutorService pool = executor;
            executor = null;
            if (pool != null) {
                pool.shutdownNow();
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
            NotificationChannel channel = new NotificationChannel(CHANNEL_ID, "全局加速",
                    NotificationManager.IMPORTANCE_LOW);
            channel.setDescription("GitPocket 的 WARP 全局加密隧道状态");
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

        Intent stop = new Intent(this, GitVpnService.class).setAction(ACTION_STOP);
        PendingIntent stopIntent = PendingIntent.getService(this, 1, stop,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notif)
                .setContentTitle("GitPocket 全局加速")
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

    private static String friendly(String detail) {
        if (detail == null || detail.isEmpty()) {
            return "请检查网络或切换网络后重试";
        }
        if (detail.contains("VPN_NOT_AUTHORIZED") || detail.contains("not authorized")) {
            return "VPN 权限不可用，请重新授权";
        }
        if (detail.contains("DoH") || detail.contains("api.cloudflareclient.com")) {
            return "无法连接 WARP 注册服务，请检查网络后重试";
        }
        return detail.length() > 90 ? detail.substring(0, 90) + "…" : detail;
    }

    private static String describe(Throwable t) {
        if (t == null) {
            return "未知错误";
        }
        String name = t.getClass().getSimpleName();
        String msg = t.getMessage();
        if (t instanceof BackendException) {
            name = "BackendException(" + ((BackendException) t).getReason() + ")";
        }
        if (msg == null || msg.trim().isEmpty()) {
            return name;
        }
        String clean = msg.length() > 160 ? msg.substring(0, 160) + "…" : msg;
        return name + ": " + clean;
    }

    private static final class Probe {
        final boolean ok;
        final String error;
        final long latencyMs;

        Probe(boolean ok, String error, long latencyMs) {
            this.ok = ok;
            this.error = error;
            this.latencyMs = latencyMs;
        }
    }

    private final class SimpleTunnel implements Tunnel {
        @Override
        public String getName() {
            return TUNNEL_NAME;
        }

        @Override
        public void onStateChange(Tunnel.State state) {
            if (state != Tunnel.State.DOWN || deliberateDown) {
                return;
            }
            boolean expected;
            CountDownLatch latch;
            synchronized (lifecycleLock) {
                expected = awaitingDestroy;
                latch = destroyLatch;
            }
            Handler h = mainHandler;
            if (expected) {
                // GoBackend$VpnService.onDestroy invokes this before it resets its static
                // service future. Defer the release to the next main-loop turn so the future
                // is guaranteed fresh before our worker starts the next endpoint.
                Runnable signal = () -> {
                    synchronized (lifecycleLock) {
                        awaitingDestroy = false;
                        destroyLatch = null;
                    }
                    if (latch != null) {
                        latch.countDown();
                    }
                };
                if (h != null) {
                    h.post(signal);
                } else {
                    signal.run();
                }
                return;
            }
            // Unexpected destroy: Android revoked the VPN, the user disconnected it in system
            // settings, or another VPN took over.
            if (h != null) {
                h.post(() -> {
                    if ((running || starting) && !errorState) {
                        fail("VPN 连接已被系统中断，请重新开启全局加速");
                    }
                });
            }
        }
    }
}
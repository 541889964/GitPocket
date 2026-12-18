package com.gitpocket.app.vpn;

import android.os.Handler;
import android.os.Looper;

import java.util.ArrayList;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;

/** In-process state shared between the WARP acceleration service and UI. */
public final class VpnState {
    public interface Listener {
        void onVpnStateChanged();
    }

    private static volatile boolean running = false;
    private static volatile String providerName = "WARP 全局加速";
    private static volatile String providerId = "warp";
    private static volatile String errorMessage = null;
    private static volatile String lastDomain = "";
    private static volatile String lastAnswer = "";
    private static volatile int lastLatencyMs = 0;
    private static final AtomicLong RESOLVED_COUNT = new AtomicLong(0);
    private static final CopyOnWriteArrayList<Listener> LISTENERS = new CopyOnWriteArrayList<>();
    private static volatile Handler mainHandler;
    private static boolean metricScheduled = false;

    private VpnState() {
    }

    private static Handler handler() {
        Handler h = mainHandler;
        if (h == null) {
            synchronized (VpnState.class) {
                h = mainHandler;
                if (h == null) {
                    h = new Handler(Looper.getMainLooper());
                    mainHandler = h;
                }
            }
        }
        return h;
    }

    public static boolean isRunning() {
        return running;
    }

    public static String getProviderName() {
        return providerName;
    }

    public static String getProviderId() {
        return providerId;
    }

    public static String getErrorMessage() {
        return errorMessage;
    }

    public static long getResolvedCount() {
        return RESOLVED_COUNT.get();
    }

    public static String getLastDomain() {
        return lastDomain;
    }

    public static String getLastAnswer() {
        return lastAnswer;
    }

    public static int getLastLatencyMs() {
        return lastLatencyMs;
    }

    public static void setRunning(String name, String id) {
        running = true;
        providerName = name == null ? "WARP 全局加速" : name;
        providerId = id == null ? "" : id;
        errorMessage = null;
        lastDomain = "";
        lastAnswer = "";
        lastLatencyMs = 0;
        RESOLVED_COUNT.set(0);
        dispatchNow();
    }

    public static void setStopped() {
        running = false;
        dispatchNow();
    }

    public static void setError(String message) {
        running = false;
        errorMessage = message == null ? "全局加速初始化失败" : message;
        dispatchNow();
    }

    public static void clearError() {
        errorMessage = null;
    }

    public static void record(String domain, String answer, int latencyMs) {
        RESOLVED_COUNT.incrementAndGet();
        lastDomain = domain == null ? "" : domain;
        lastAnswer = answer == null ? "" : answer;
        lastLatencyMs = Math.max(0, latencyMs);
        if (metricScheduled) {
            return;
        }
        metricScheduled = true;
        try {
            handler().postDelayed(() -> {
                metricScheduled = false;
                dispatchNow();
            }, 180);
        } catch (Exception e) {
            metricScheduled = false;
        }
    }

    public static void addListener(Listener listener) {
        if (listener != null && !LISTENERS.contains(listener)) {
            LISTENERS.add(listener);
        }
    }

    public static void removeListener(Listener listener) {
        if (listener != null) {
            LISTENERS.remove(listener);
        }
    }

    private static void dispatchNow() {
        try {
            handler().post(() -> {
                for (Listener listener : new ArrayList<>(LISTENERS)) {
                    try {
                        listener.onVpnStateChanged();
                    } catch (Exception ignored) {
                    }
                }
            });
        } catch (Exception ignored) {
        }
    }

    /** Test hook. */
    public static void resetForTest() {
        running = false;
        providerName = "WARP 全局加速";
        providerId = "warp";
        errorMessage = null;
        lastDomain = "";
        lastAnswer = "";
        lastLatencyMs = 0;
        RESOLVED_COUNT.set(0);
        LISTENERS.clear();
        metricScheduled = false;
    }
}
package com.gitpocket.app.core;

import android.content.Context;
import android.os.Build;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Lightweight on-device diagnostics trail. Keeps the last uncaught crash plus a short
 * breadcrumb trace so failures on ROMs we cannot reproduce can still be diagnosed.
 * Nothing is ever uploaded off the device.
 */
public final class CrashLog {
    private static final String FILE_NAME = "diagnostics.log";
    private static final int MAX_BYTES = 96 * 1024;
    private static final Object LOCK = new Object();
    private static boolean installed = false;

    private CrashLog() {
    }

    public static void install(Context context) {
        final Context app = context.getApplicationContext();
        synchronized (LOCK) {
            if (installed) {
                return;
            }
            installed = true;
            final Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
            Thread.setDefaultUncaughtExceptionHandler((thread, error) -> {
                try {
                    write(app, "=== CRASH " + stamp() + " " + Build.MANUFACTURER + " " + Build.MODEL
                            + " Android " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")"
                            + " thread=" + thread.getName() + " ===\n" + stack(error) + "\n");
                } catch (Throwable ignored) {
                }
                if (previous != null) {
                    previous.uncaughtException(thread, error);
                } else {
                    android.os.Process.killProcess(android.os.Process.myPid());
                    System.exit(10);
                }
            });
            mark(app, "app:start " + Build.MANUFACTURER + " " + Build.MODEL + " Android " + Build.VERSION.RELEASE);
        }
    }

    /** Appends a one-line breadcrumb. Never throws and never logs secrets. */
    public static void mark(Context context, String message) {
        if (context == null || message == null) {
            return;
        }
        try {
            write(context.getApplicationContext(), "[" + stamp() + "] " + message + "\n");
        } catch (Throwable ignored) {
        }
    }

    private static void write(Context app, String text) {
        synchronized (LOCK) {
            File file = new File(app.getFilesDir(), FILE_NAME);
            try {
                byte[] incoming = text.getBytes(StandardCharsets.UTF_8);
                byte[] existing = readBytes(file);
                ByteArrayOutputStream out = new ByteArrayOutputStream(existing.length + incoming.length);
                out.write(existing);
                out.write(incoming);
                byte[] all = out.toByteArray();
                if (all.length > MAX_BYTES) {
                    int start = all.length - MAX_BYTES;
                    // Keep the tail, which holds the most recent crash and trace lines.
                    byte[] trimmed = new byte[MAX_BYTES];
                    System.arraycopy(all, start, trimmed, 0, MAX_BYTES);
                    all = trimmed;
                }
                try (FileOutputStream fos = new FileOutputStream(file, false)) {
                    fos.write(all);
                }
            } catch (Throwable ignored) {
            }
        }
    }

    public static String readAll(Context context) {
        if (context == null) {
            return "";
        }
        try {
            File file = new File(context.getApplicationContext().getFilesDir(), FILE_NAME);
            byte[] bytes = readBytes(file);
            return new String(bytes, StandardCharsets.UTF_8);
        } catch (Throwable ignored) {
            return "";
        }
    }

    public static boolean hasCrash(Context context) {
        String log = readAll(context);
        return log.contains("=== CRASH");
    }

    public static void clear(Context context) {
        if (context == null) {
            return;
        }
        synchronized (LOCK) {
            File file = new File(context.getApplicationContext().getFilesDir(), FILE_NAME);
            // Keep the file but reset contents.
            try (FileOutputStream fos = new FileOutputStream(file, false)) {
                fos.write(new byte[0]);
            } catch (Throwable ignored) {
            }
        }
    }

    private static byte[] readBytes(File file) {
        if (file == null || !file.exists()) {
            return new byte[0];
        }
        try (FileInputStream in = new FileInputStream(file)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        } catch (Throwable ignored) {
            return new byte[0];
        }
    }

    private static String stack(Throwable error) {
        if (error == null) {
            return "unknown";
        }
        StringBuilder sb = new StringBuilder();
        Throwable current = error;
        int depth = 0;
        while (current != null && depth < 6) {
            if (depth > 0) {
                sb.append("Caused by: ");
            }
            sb.append(current.getClass().getName());
            if (current.getMessage() != null) {
                sb.append(": ").append(current.getMessage());
            }
            sb.append('\n');
            StackTraceElement[] frames = current.getStackTrace();
            int max = Math.min(frames.length, 24);
            for (int i = 0; i < max; i++) {
                sb.append("    at ").append(frames[i]).append('\n');
            }
            if (frames.length > max) {
                sb.append("    ... ").append(frames.length - max).append(" more\n");
            }
            current = current.getCause();
            depth++;
        }
        return sb.toString();
    }

    private static String stamp() {
        return new SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US).format(new Date());
    }
}
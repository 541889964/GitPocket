package com.gitpocket.app.core;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.view.inputmethod.InputMethodManager;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Small Android utility belt. */
public final class NetworkUtils {
    private NetworkUtils() {
    }

    public static void toast(Context context, String message) {
        if (context == null || message == null) {
            return;
        }
        Toast.makeText(context.getApplicationContext(), message, Toast.LENGTH_SHORT).show();
    }

    public static boolean isNetworkAvailable(Context context) {
        try {
            ConnectivityManager cm = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) {
                return false;
            }
            Network network = cm.getActiveNetwork();
            if (network == null) {
                return false;
            }
            NetworkCapabilities caps = cm.getNetworkCapabilities(network);
            return caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
        } catch (Exception e) {
            return true;
        }
    }

    public static void copyToClipboard(Context context, String label, String text) {
        try {
            ClipboardManager cm = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText(label, text));
                toast(context, "已复制");
            }
        } catch (Exception e) {
            toast(context, "复制失败");
        }
    }

    public static void shareText(Context context, String text) {
        try {
            Intent intent = new Intent(Intent.ACTION_SEND);
            intent.setType("text/plain");
            intent.putExtra(Intent.EXTRA_TEXT, text);
            context.startActivity(Intent.createChooser(intent, "分享链接"));
        } catch (Exception e) {
            toast(context, "无法分享");
        }
    }

    public static boolean openExternal(Context context, String url) {
        if (url == null || url.isEmpty()) {
            return false;
        }
        try {
            Intent intent;
            if (url.startsWith("intent:")) {
                intent = Intent.parseUri(url, Intent.URI_INTENT_SCHEME);
                intent.addCategory(Intent.CATEGORY_BROWSABLE);
                intent.setComponent(null);
            } else {
                Uri uri = Uri.parse(url);
                String scheme = uri.getScheme();
                if (scheme == null || scheme.equalsIgnoreCase("file") || scheme.equalsIgnoreCase("content")
                        || scheme.equalsIgnoreCase("javascript") || scheme.equalsIgnoreCase("data")) {
                    return false;
                }
                intent = new Intent(Intent.ACTION_VIEW, uri);
                intent.addCategory(Intent.CATEGORY_BROWSABLE);
            }
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(intent);
            return true;
        } catch (ActivityNotFoundException e) {
            toast(context, "没有可处理该链接的应用");
            return false;
        } catch (Exception e) {
            return false;
        }
    }

    public static String timeAgo(long timestamp) {
        if (timestamp <= 0) {
            return "";
        }
        long diff = Math.max(0L, System.currentTimeMillis() - timestamp);
        long seconds = diff / 1000L;
        if (seconds < 60) {
            return "刚刚";
        }
        long minutes = seconds / 60L;
        if (minutes < 60) {
            return minutes + " 分钟前";
        }
        long hours = minutes / 60L;
        if (hours < 24) {
            return hours + " 小时前";
        }
        long days = hours / 24L;
        if (days == 1) {
            return "昨天";
        }
        if (days < 7) {
            return days + " 天前";
        }
        return new SimpleDateFormat("MM-dd", Locale.getDefault()).format(new Date(timestamp));
    }

    public static void hideKeyboard(Activity activity) {
        if (activity == null) {
            return;
        }
        try {
            if (activity.getCurrentFocus() != null) {
                InputMethodManager imm = (InputMethodManager) activity.getSystemService(Context.INPUT_METHOD_SERVICE);
                if (imm != null) {
                    imm.hideSoftInputFromWindow(activity.getCurrentFocus().getWindowToken(), 0);
                }
            }
        } catch (Exception ignored) {
        }
    }
}
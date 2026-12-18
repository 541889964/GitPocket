package com.gitpocket.app.core;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.appcompat.app.AppCompatDelegate;

/** Single source of truth for persisted user preferences. */
public final class AppPrefs {
    public static final String DEFAULT_GATEWAY = "https://gh-proxy.com/";
    public static final int THEME_SYSTEM = 0;
    public static final int THEME_LIGHT = 1;
    public static final int THEME_DARK = 2;

    private static final String FILE = "gitpocket_prefs";
    private static final String KEY_THEME = "theme_mode";
    private static final String KEY_PROVIDER = "doh_provider";
    private static final String KEY_DESKTOP = "desktop_mode";
    private static final String KEY_GATEWAY_ENABLED = "gateway_enabled";
    private static final String KEY_GATEWAY_URL = "gateway_url";
    private static final String KEY_LAST_TAB = "last_main_tab";
    private static final String KEY_AUTO_TRANSLATE = "auto_translate_pages";

    private AppPrefs() {
    }

    private static SharedPreferences sp(Context context) {
        return context.getApplicationContext().getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    public static int getThemeMode(Context context) {
        return sp(context).getInt(KEY_THEME, THEME_SYSTEM);
    }

    public static void setThemeMode(Context context, int mode) {
        sp(context).edit().putInt(KEY_THEME, mode).apply();
    }

    public static String getProviderId(Context context) {
        return sp(context).getString(KEY_PROVIDER, "ali");
    }

    public static void setProviderId(Context context, String id) {
        sp(context).edit().putString(KEY_PROVIDER, id).apply();
    }

    public static boolean isDesktopMode(Context context) {
        return sp(context).getBoolean(KEY_DESKTOP, false);
    }

    public static void setDesktopMode(Context context, boolean enabled) {
        sp(context).edit().putBoolean(KEY_DESKTOP, enabled).apply();
    }

    public static boolean isGatewayEnabled(Context context) {
        return sp(context).getBoolean(KEY_GATEWAY_ENABLED, false);
    }

    public static void setGatewayEnabled(Context context, boolean enabled) {
        sp(context).edit().putBoolean(KEY_GATEWAY_ENABLED, enabled).apply();
    }

    public static String getGatewayUrl(Context context) {
        String url = sp(context).getString(KEY_GATEWAY_URL, DEFAULT_GATEWAY);
        if (url == null || url.trim().isEmpty()) {
            return DEFAULT_GATEWAY;
        }
        return url.trim();
    }

    public static void setGatewayUrl(Context context, String url) {
        sp(context).edit().putString(KEY_GATEWAY_URL, url).apply();
    }

    public static int getLastMainTab(Context context) {
        return sp(context).getInt(KEY_LAST_TAB, 0);
    }

    public static void setLastMainTab(Context context, int tab) {
        sp(context).edit().putInt(KEY_LAST_TAB, tab).apply();
    }

    public static boolean isAutoTranslateEnabled(Context context) {
        return sp(context).getBoolean(KEY_AUTO_TRANSLATE, false);
    }

    public static void setAutoTranslateEnabled(Context context, boolean enabled) {
        sp(context).edit().putBoolean(KEY_AUTO_TRANSLATE, enabled).apply();
    }

    /** Applies the persisted mode. Safe to call before super.onCreate(). */
    public static void applySavedTheme(Context context) {
        int mode = getThemeMode(context);
        int night = mode == THEME_LIGHT ? AppCompatDelegate.MODE_NIGHT_NO
                : mode == THEME_DARK ? AppCompatDelegate.MODE_NIGHT_YES
                : AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM;
        if (AppCompatDelegate.getDefaultNightMode() != night) {
            AppCompatDelegate.setDefaultNightMode(night);
        }
    }
}
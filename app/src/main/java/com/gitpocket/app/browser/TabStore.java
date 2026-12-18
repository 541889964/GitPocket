package com.gitpocket.app.browser;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Persists lightweight tab metadata across process death / configuration changes. */
final class TabStore {
    private static final String FILE = "gitpocket_session";
    private static final String KEY_TABS = "tabs";
    private static final String KEY_ACTIVE = "active_index";
    private static final int MAX = 8;

    private TabStore() {
    }

    static int loadActiveIndex(Context context) {
        return sp(context).getInt(KEY_ACTIVE, 0);
    }

    static List<Tab> load(Context context) {
        List<Tab> tabs = new ArrayList<>();
        String raw = sp(context).getString(KEY_TABS, null);
        if (raw == null) {
            return tabs;
        }
        try {
            JSONArray arr = new JSONArray(raw);
            long id = 1;
            for (int i = 0; i < arr.length() && tabs.size() < MAX; i++) {
                JSONObject obj = arr.optJSONObject(i);
                if (obj == null) {
                    continue;
                }
                String url = obj.optString("url", "");
                if (!url.startsWith("http://") && !url.startsWith("https://")) {
                    continue;
                }
                Tab tab = new Tab(id++);
                tab.url = url;
                String title = obj.optString("title", "");
                tab.title = com.gitpocket.app.core.GitHubLinks.cleanTitle(title, url);
                tabs.add(tab);
            }
        } catch (Exception ignored) {
        }
        return tabs;
    }

    static void save(Context context, List<Tab> tabs, int activeIndex) {
        JSONArray arr = new JSONArray();
        for (Tab tab : tabs) {
            if (tab.url == null || (!tab.url.startsWith("http://") && !tab.url.startsWith("https://"))) {
                continue;
            }
            JSONObject obj = new JSONObject();
            try {
                obj.put("url", tab.url);
                obj.put("title", tab.title == null ? "" : tab.title);
            } catch (Exception ignored) {
            }
            arr.put(obj);
        }
        if (arr.length() == 0) {
            sp(context).edit().remove(KEY_TABS).remove(KEY_ACTIVE).apply();
        } else {
            sp(context).edit().putString(KEY_TABS, arr.toString()).putInt(KEY_ACTIVE, Math.max(0, activeIndex)).apply();
        }
    }

    private static SharedPreferences sp(Context context) {
        return context.getApplicationContext().getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }
}
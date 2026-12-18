package com.gitpocket.app.core;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Small JSON-backed list store used for bookmarks and history. */
public final class RecordStore {
    private final SharedPreferences sp;
    private final String key;
    private final int maxItems;
    private final List<RecordItem> items = new ArrayList<>();

    public RecordStore(Context context, String key, int maxItems) {
        this.sp = context.getApplicationContext().getSharedPreferences("gitpocket_records", Context.MODE_PRIVATE);
        this.key = key;
        this.maxItems = maxItems;
        load();
    }

    private void load() {
        items.clear();
        String raw = sp.getString(key, null);
        if (raw == null) {
            return;
        }
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length() && items.size() < maxItems; i++) {
                RecordItem item = RecordItem.fromJson(arr.optJSONObject(i));
                if (item != null) {
                    items.add(item);
                }
            }
        } catch (Exception ignored) {
        }
    }

    private void save() {
        JSONArray arr = new JSONArray();
        for (RecordItem item : items) {
            arr.put(item.toJson());
        }
        sp.edit().putString(key, arr.toString()).apply();
    }

    /** Re-reads persisted data so separate store instances stay coherent. */
    public synchronized void reload() {
        load();
    }

    public synchronized List<RecordItem> all() {
        return new ArrayList<>(items);
    }

    public synchronized boolean contains(String url) {
        if (url == null) {
            return false;
        }
        for (RecordItem item : items) {
            if (url.equals(item.url)) {
                return true;
            }
        }
        return false;
    }

    public synchronized void add(String title, String url) {
        if (url == null || url.isEmpty()) {
            return;
        }
        items.removeIf(item -> url.equals(item.url));
        String safeTitle = title == null ? "" : title.replace('\n', ' ').replace('\r', ' ').trim();
        if (safeTitle.isEmpty()) {
            safeTitle = GitHubLinks.fallbackTitle(url);
        }
        items.add(0, new RecordItem(safeTitle, url, System.currentTimeMillis()));
        while (items.size() > maxItems) {
            items.remove(items.size() - 1);
        }
        save();
    }

    public synchronized void remove(String url) {
        if (url != null && items.removeIf(item -> url.equals(item.url))) {
            save();
        }
    }

    public synchronized void clear() {
        if (!items.isEmpty()) {
            items.clear();
            save();
        }
    }

    public synchronized int size() {
        return items.size();
    }
}
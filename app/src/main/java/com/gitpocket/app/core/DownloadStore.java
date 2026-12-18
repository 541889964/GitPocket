package com.gitpocket.app.core;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;

import java.util.ArrayList;
import java.util.List;

/** JSON-backed download history, newest first. */
public final class DownloadStore {
    private static final String KEY = "download_history";
    private static final int MAX_ITEMS = 60;
    private final SharedPreferences sp;
    private final List<DownloadRecord> items = new ArrayList<>();

    public DownloadStore(Context context) {
        sp = context.getApplicationContext().getSharedPreferences("gitpocket_records", Context.MODE_PRIVATE);
        load();
    }

    private void load() {
        items.clear();
        String raw = sp.getString(KEY, null);
        if (raw == null) {
            return;
        }
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length() && items.size() < MAX_ITEMS; i++) {
                DownloadRecord record = DownloadRecord.fromJson(arr.optJSONObject(i));
                if (record != null) {
                    items.add(record);
                }
            }
        } catch (Exception ignored) {
        }
    }

    private void save() {
        JSONArray arr = new JSONArray();
        for (DownloadRecord record : items) {
            arr.put(record.toJson());
        }
        sp.edit().putString(KEY, arr.toString()).apply();
    }

    public synchronized List<DownloadRecord> all() {
        return new ArrayList<>(items);
    }

    public synchronized void add(DownloadRecord record) {
        if (record == null) {
            return;
        }
        items.add(0, record);
        while (items.size() > MAX_ITEMS) {
            items.remove(items.size() - 1);
        }
        save();
    }

    public synchronized void remove(long id) {
        if (items.removeIf(r -> r.id == id)) {
            save();
        }
    }

    public synchronized void clear() {
        if (!items.isEmpty()) {
            items.clear();
            save();
        }
    }
}
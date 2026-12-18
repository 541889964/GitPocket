package com.gitpocket.app.core;

import org.json.JSONObject;

/** Metadata for a file handed to Android's DownloadManager. */
public final class DownloadRecord {
    public final long id;
    public final String sourceUrl;
    public final String fileName;
    public final long timestamp;
    public final boolean accelerated;

    public DownloadRecord(long id, String sourceUrl, String fileName, long timestamp, boolean accelerated) {
        this.id = id;
        this.sourceUrl = sourceUrl == null ? "" : sourceUrl;
        this.fileName = fileName == null ? "" : fileName;
        this.timestamp = timestamp;
        this.accelerated = accelerated;
    }

    public JSONObject toJson() {
        JSONObject obj = new JSONObject();
        try {
            obj.put("id", id);
            obj.put("url", sourceUrl);
            obj.put("name", fileName);
            obj.put("ts", timestamp);
            obj.put("acc", accelerated);
        } catch (Exception ignored) {
        }
        return obj;
    }

    public static DownloadRecord fromJson(JSONObject obj) {
        if (obj == null) {
            return null;
        }
        long id = obj.optLong("id", -1L);
        if (id <= 0) {
            return null;
        }
        return new DownloadRecord(id, obj.optString("url", ""), obj.optString("name", ""),
                obj.optLong("ts", 0L), obj.optBoolean("acc", false));
    }
}
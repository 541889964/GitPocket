package com.gitpocket.app.core;

import org.json.JSONException;
import org.json.JSONObject;

/** One bookmarked or visited page. */
public final class RecordItem {
    public final String title;
    public final String url;
    public final long timestamp;

    public RecordItem(String title, String url, long timestamp) {
        this.title = title == null ? "" : title;
        this.url = url == null ? "" : url;
        this.timestamp = timestamp;
    }

    public JSONObject toJson() {
        JSONObject obj = new JSONObject();
        try {
            obj.put("title", title);
            obj.put("url", url);
            obj.put("ts", timestamp);
        } catch (JSONException ignored) {
        }
        return obj;
    }

    public static RecordItem fromJson(JSONObject obj) {
        if (obj == null) {
            return null;
        }
        String url = obj.optString("url", "");
        if (url.isEmpty()) {
            return null;
        }
        return new RecordItem(obj.optString("title", url), url, obj.optLong("ts", 0L));
    }
}
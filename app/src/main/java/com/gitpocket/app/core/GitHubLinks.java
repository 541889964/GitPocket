package com.gitpocket.app.core;

import android.net.Uri;
import android.text.TextUtils;

import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.util.Locale;

/** URL helpers shared by the home screen, browser and download pipeline. */
public final class GitHubLinks {
    public static final String HOME = "https://github.com/";
    public static final String TRENDING = "https://github.com/trending";
    public static final String EXPLORE = "https://github.com/explore";
    public static final String STARS = "https://github.com/stars";
    public static final String ISSUES = "https://github.com/issues";
    public static final String PULLS = "https://github.com/pulls";
    public static final String NOTIFICATIONS = "https://github.com/notifications";
    public static final String SEARCH_PREFIX = "https://github.com/search?q=";
    public static final String SOURCE_REPO = "https://github.com/541889964/GitPocket";

    private GitHubLinks() {
    }

    public static String searchUrl(String query) {
        String q = query == null ? "" : query.trim();
        // Use the String overload: URLEncoder.encode(String, Charset) needs API 33.
        try {
            return SEARCH_PREFIX + URLEncoder.encode(q, "UTF-8") + "&type=repositories";
        } catch (UnsupportedEncodingException e) {
            return SEARCH_PREFIX + Uri.encode(q) + "&type=repositories";
        }
    }

    /** Turns whatever the user typed into a safe https URL or a GitHub search. */
    public static String normalizeInput(String raw) {
        if (raw == null) {
            return null;
        }
        String input = raw.trim();
        if (input.isEmpty()) {
            return null;
        }
        String lower = input.toLowerCase(Locale.ROOT);
        if (lower.startsWith("https://")) {
            return input;
        }
        if (lower.startsWith("http://")) {
            return "https://" + input.substring(7);
        }
        boolean looksLikeHost = !input.contains(" ") && input.contains(".")
                || input.startsWith("localhost");
        if (looksLikeHost) {
            return "https://" + input;
        }
        return searchUrl(input);
    }

    public static String normalizeUrl(String raw) {
        if (raw == null) {
            return HOME;
        }
        String url = raw.trim();
        if (url.isEmpty()) {
            return HOME;
        }
        String lower = url.toLowerCase(Locale.ROOT);
        if (lower.startsWith("http://")) {
            return "https://" + url.substring(7);
        }
        if (!lower.startsWith("https://") && !lower.startsWith("about:")) {
            return "https://" + url;
        }
        return url;
    }

    public static String hostOf(String url) {
        if (url == null) {
            return "";
        }
        try {
            Uri uri = Uri.parse(url);
            String host = uri.getHost();
            return host == null ? "" : host.toLowerCase(Locale.ROOT);
        } catch (Exception e) {
            return "";
        }
    }

    public static boolean isGithubHost(String url) {
        String host = hostOf(url);
        return host.equals("github.com")
                || host.endsWith(".github.com")
                || host.equals("githubusercontent.com")
                || host.endsWith(".githubusercontent.com")
                || host.equals("github.io")
                || host.endsWith(".github.io")
                || host.equals("githubassets.com")
                || host.endsWith(".githubassets.com")
                || host.equals("github.dev")
                || host.equals("github.blog");
    }

    public static boolean isRecordable(String url) {
        if (url == null || !url.startsWith("http")) {
            return false;
        }
        String lower = url.toLowerCase(Locale.ROOT);
        if (lower.contains("/logout") || lower.contains("return_to=")) {
            return false;
        }
        return isGithubHost(url);
    }

    /** True for release / archive / raw links that a prefix gateway can accelerate. */
    public static boolean isAcceleratableDownload(String url) {
        if (url == null || !url.startsWith("https://")) {
            return false;
        }
        String host = hostOf(url);
        if (host.equals("raw.githubusercontent.com")
                || host.equals("gist.githubusercontent.com")
                || host.equals("codeload.github.com")) {
            return true;
        }
        if (host.equals("github.com")) {
            String path = "";
            try {
                path = Uri.parse(url).getPath();
            } catch (Exception ignored) {
            }
            if (path == null) {
                return false;
            }
            return path.contains("/releases/download/") || path.contains("/archive/");
        }
        return false;
    }

    public static String normalizeGateway(String gateway) {
        String g = gateway == null ? "" : gateway.trim();
        if (g.isEmpty()) {
            return AppPrefs.DEFAULT_GATEWAY;
        }
        if (!g.startsWith("https://") && !g.startsWith("http://")) {
            g = "https://" + g;
        }
        if (g.startsWith("http://")) {
            g = "https://" + g.substring(7);
        }
        if (!g.endsWith("/")) {
            g = g + "/";
        }
        return g;
    }

    public static String gatewayUrl(String gateway, String originalUrl) {
        String base = normalizeGateway(gateway);
        String url = normalizeUrl(originalUrl);
        if (url.startsWith(base)) {
            return url;
        }
        return base + url;
    }

    /** Compact URL for the address pill: github.com/owner/repo. */
    public static String displayUrl(String url) {
        if (url == null) {
            return "";
        }
        String s = url.trim();
        if (s.isEmpty() || s.equals("about:blank")) {
            return "新标签页";
        }
        int scheme = s.indexOf("://");
        if (scheme >= 0) {
            s = s.substring(scheme + 3);
        }
        if (s.startsWith("www.")) {
            s = s.substring(4);
        }
        while (s.endsWith("/") && s.length() > 1) {
            s = s.substring(0, s.length() - 1);
        }
        return s;
    }

    public static String fallbackTitle(String url) {
        String s = url == null ? "" : url.trim();
        if (s.isEmpty() || s.equals("about:blank")) {
            return "新标签页";
        }
        int scheme = s.indexOf("://");
        if (scheme >= 0) {
            s = s.substring(scheme + 3);
        }
        int hash = s.indexOf('#');
        if (hash >= 0) {
            s = s.substring(0, hash);
        }
        while (s.endsWith("/") && s.length() > 1) {
            s = s.substring(0, s.length() - 1);
        }
        if (s.startsWith("www.")) {
            s = s.substring(4);
        }
        return s.isEmpty() ? "GitHub" : s;
    }

    public static String cleanTitle(String title, String url) {
        if (title == null) {
            return fallbackTitle(url);
        }
        String t = title.replace('\n', ' ').replace('\r', ' ').replaceAll("\\s+", " ").trim();
        if (t.isEmpty() || t.startsWith("http://") || t.startsWith("https://")) {
            return fallbackTitle(url);
        }
        return t;
    }

    public static String siteInitial(String url) {
        String host = hostOf(url);
        if (host.startsWith("www.")) {
            host = host.substring(4);
        }
        if (host.startsWith("m.")) {
            host = host.substring(2);
        }
        if (host.isEmpty()) {
            return "G";
        }
        return host.substring(0, 1).toUpperCase(Locale.ROOT);
    }

    public static String encodePath(String value) {
        return TextUtils.isEmpty(value) ? "" : Uri.encode(value);
    }
}
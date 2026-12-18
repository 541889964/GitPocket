package com.gitpocket.app.vpn;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Builds the ordered list of WARP WireGuard entry points. From mainland China UDP 2408 is
 * frequently throttled while 1701 / 4500 / 500 still reach the same anycast edge, so those
 * ports are tried first. The last working endpoint is always probed first on the next connect.
 */
public final class WarpEndpoints {
    public static final String PROBE_URL = "https://1.1.1.1/cdn-cgi/trace";
    private static final String DEFAULT_HOST = "162.159.192.10";
    private static final String[] PORTS = {"1701", "4500", "500", "2408"};
    private static final String[] FALLBACK_HOSTS = {"162.159.192.1", "162.159.195.10"};
    private static final int MAX_CANDIDATES = 7;

    private WarpEndpoints() {
    }

    public static List<String> candidates(WarpProfile profile) {
        Set<String> out = new LinkedHashSet<>();
        if (profile != null) {
            addIfValid(out, profile.lastEndpoint);
            String host = normalizeHost(profile.endpointHost);
            if (!host.isEmpty()) {
                for (String port : PORTS) {
                    out.add(host + ":" + port);
                    if (out.size() >= MAX_CANDIDATES) {
                        return new ArrayList<>(out);
                    }
                }
            }
        }
        for (String host : FALLBACK_HOSTS) {
            for (int i = 0; i < 2; i++) {
                out.add(host + ":" + PORTS[i]);
                if (out.size() >= MAX_CANDIDATES) {
                    return new ArrayList<>(out);
                }
            }
        }
        return new ArrayList<>(out);
    }

    public static String hostFromV4Endpoint(String endpoint) {
        String host = normalizeHost(endpoint);
        return host.isEmpty() ? DEFAULT_HOST : host;
    }

    private static String normalizeHost(String value) {
        if (value == null) {
            return "";
        }
        String s = value.trim();
        if (s.startsWith("[")) {
            int end = s.indexOf(']');
            return end > 0 ? s.substring(1, end) : "";
        }
        int colon = s.indexOf(':');
        if (colon >= 0) {
            s = s.substring(0, colon);
        }
        // Only IP literals are accepted here: WARP endpoints must not depend on system DNS.
        if (s.isEmpty() || !s.matches("[0-9a-fA-F:.]+")) {
            return "";
        }
        return s;
    }

    private static void addIfValid(Set<String> out, String endpoint) {
        if (endpoint == null) {
            return;
        }
        String s = endpoint.trim();
        int idx = s.lastIndexOf(':');
        if (idx <= 0 || idx == s.length() - 1) {
            return;
        }
        String host = normalizeHost(s.substring(0, idx));
        String port = s.substring(idx + 1);
        if (!host.isEmpty() && port.matches("\\d{1,5}")) {
            out.add(host + ":" + port);
        }
    }

    /** A real WARP egress reports warp=on in Cloudflare's trace endpoint. */
    public static boolean isWarpTrace(String body) {
        if (body == null) {
            return false;
        }
        for (String line : body.split("\\r?\\n")) {
            if ("warp=on".equals(line.trim()) || "warp=plus".equals(line.trim())) {
                return true;
            }
        }
        return false;
    }
}
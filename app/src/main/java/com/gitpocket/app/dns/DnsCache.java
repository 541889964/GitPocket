package com.gitpocket.app.dns;

import java.util.LinkedHashMap;
import java.util.Map;

/** TTL-aware LRU cache for DoH responses with a short stale-while-revalidate window. */
public final class DnsCache {
    private static final int MAX_ENTRIES = 1024;
    private static final int NEGATIVE_TTL_SECONDS = 20;
    private static final long MAX_STALE_MS = 6L * 60L * 60L * 1000L;

    private static final class Entry {
        final byte[] response;
        final long expiresAt;

        Entry(byte[] response, long expiresAt) {
            this.response = response;
            this.expiresAt = expiresAt;
        }
    }

    /** Result of a lookup; stale entries are returned immediately and refreshed in background. */
    public static final class Hit {
        public final byte[] response;
        public final boolean stale;

        Hit(byte[] response, boolean stale) {
            this.response = response;
            this.stale = stale;
        }
    }

    private final LinkedHashMap<String, Entry> entries = new LinkedHashMap<>(128, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, DnsCache.Entry> eldest) {
            return size() > MAX_ENTRIES;
        }
    };

    /** Fresh entry only; kept for compatibility. */
    public synchronized byte[] get(String key, int transactionId) {
        Hit hit = getHit(key, transactionId);
        return hit != null && !hit.stale ? hit.response : null;
    }

    /** Fresh or recently expired (up to 6 hours) entry, with the caller's transaction id applied. */
    public synchronized Hit getHit(String key, int transactionId) {
        if (key == null) {
            return null;
        }
        Entry entry = entries.get(key);
        if (entry == null) {
            return null;
        }
        long now = System.currentTimeMillis();
        if (now >= entry.expiresAt + MAX_STALE_MS) {
            entries.remove(key);
            return null;
        }
        return new Hit(DnsWire.withId(entry.response, transactionId), now >= entry.expiresAt);
    }

    public synchronized void put(String key, byte[] response) {
        if (key == null || response == null || response.length < 12
                || !DnsWire.isResponse(response, response.length)) {
            return;
        }
        int rcode = DnsWire.rcode(response, response.length);
        if (rcode != 0 && rcode != 3) {
            // Never cache transient failures (SERVFAIL / REFUSED) for a whole minute.
            return;
        }
        int ttl = DnsWire.minTtl(response, response.length);
        if (rcode != 0) {
            ttl = Math.min(ttl, NEGATIVE_TTL_SECONDS);
        }
        long expiresAt = System.currentTimeMillis() + ttl * 1000L;
        entries.put(key, new Entry(DnsWire.withId(response, 0), expiresAt));
    }

    /** Test hook: insert an entry with a chosen expiry timestamp. */
    void putForTest(String key, byte[] response, long expiresAt) {
        entries.put(key, new Entry(DnsWire.withId(response, 0), expiresAt));
    }

    public synchronized int size() {
        return entries.size();
    }

    public synchronized void clear() {
        entries.clear();
    }
}
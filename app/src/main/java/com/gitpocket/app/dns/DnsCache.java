package com.gitpocket.app.dns;

import java.util.LinkedHashMap;
import java.util.Map;

/** Tiny TTL-aware LRU cache for DoH responses. */
public final class DnsCache {
    private static final int MAX_ENTRIES = 256;
    private static final int NEGATIVE_TTL_SECONDS = 20;

    private static final class Entry {
        final byte[] response;
        final long expiresAt;

        Entry(byte[] response, long expiresAt) {
            this.response = response;
            this.expiresAt = expiresAt;
        }
    }

    private final LinkedHashMap<String, Entry> entries = new LinkedHashMap<>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, DnsCache.Entry> eldest) {
            return size() > MAX_ENTRIES;
        }
    };

    public synchronized byte[] get(String key, int transactionId) {
        if (key == null) {
            return null;
        }
        Entry entry = entries.get(key);
        if (entry == null) {
            return null;
        }
        if (System.currentTimeMillis() >= entry.expiresAt) {
            entries.remove(key);
            return null;
        }
        return DnsWire.withId(entry.response, transactionId);
    }

    public synchronized void put(String key, byte[] response) {
        if (key == null || response == null || response.length < 12 || !DnsWire.isResponse(response, response.length)) {
            return;
        }
        int ttl = DnsWire.minTtl(response, response.length);
        if (DnsWire.rcode(response, response.length) != 0) {
            ttl = Math.min(ttl, NEGATIVE_TTL_SECONDS);
        }
        long expiresAt = System.currentTimeMillis() + ttl * 1000L;
        entries.put(key, new Entry(DnsWire.withId(response, 0), expiresAt));
    }

    public synchronized int size() {
        return entries.size();
    }

    public synchronized void clear() {
        entries.clear();
    }
}
package com.gitpocket.app.dns;

import java.io.IOException;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.ConnectionPool;
import okhttp3.Dispatcher;
import okhttp3.Dns;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * High-speed DoH client.
 *
 * <p>Production mode keeps a primary provider (user selection) plus Ali DNS / DNSPod backups.
 * Queries are hedged: if the first provider has not answered within ~160 ms the next provider
 * is raced in parallel and the first valid response wins. Providers that fail are cooled down
 * for 30 seconds and deprioritized. Identical concurrent queries are coalesced, responses are
 * cached with TTL and served stale-while-revalidate, and failed providers fall back fast.</p>
 *
 * <p>The single-transport constructor remains deterministic and synchronous for unit tests.</p>
 */
public final class DohClient {
    private static final MediaType DNS_MESSAGE = MediaType.get("application/dns-message");
    private static final String USER_AGENT = "GitPocket/1.0 (Android)";

    private static final long HEDGE_DELAY_MS = 160L;
    private static final long HEDGE_DELAY_NEXT_MS = 120L;
    private static final long TOTAL_TIMEOUT_MS = 4300L;
    private static final long PROVIDER_COOLDOWN_MS = 30_000L;

    private static final ExecutorService REFRESH_POOL = Executors.newFixedThreadPool(2, r -> {
        Thread t = new Thread(r, "gitpocket-doh-refresh");
        t.setDaemon(true);
        return t;
    });

    private interface Cancelable {
        void cancel();
    }

    private interface AsyncCallback {
        void onSuccess(byte[] response, long latencyNanos);

        void onFailure(Throwable error);
    }

    private interface AsyncTransport {
        Cancelable exchange(byte[] query, AsyncCallback callback);
    }

    private static final class Endpoint {
        final DohProvider provider;
        final AsyncTransport asyncTransport;
        final DohTransport syncTransport;
        final OkHttpClient httpClient;
        volatile long cooldownUntil;
        volatile long latencyMs = 180L;

        Endpoint(DohProvider provider, AsyncTransport asyncTransport,
                 DohTransport syncTransport, OkHttpClient httpClient) {
            this.provider = provider;
            this.asyncTransport = asyncTransport;
            this.syncTransport = syncTransport;
            this.httpClient = httpClient;
        }

        boolean isCooling(long nowMs) {
            return nowMs < cooldownUntil;
        }

        void recordSuccess(long elapsedMs) {
            long clamped = Math.max(1L, elapsedMs);
            latencyMs = (latencyMs * 3L + clamped) / 4L;
            cooldownUntil = 0L;
        }

        void recordFailure() {
            cooldownUntil = System.currentTimeMillis() + PROVIDER_COOLDOWN_MS;
        }
    }

    private static final class Outcome {
        final int endpointIndex;
        final byte[] response;
        final Throwable error;
        final long latencyNanos;

        Outcome(int endpointIndex, byte[] response, Throwable error, long latencyNanos) {
            this.endpointIndex = endpointIndex;
            this.response = response;
            this.error = error;
            this.latencyNanos = latencyNanos;
        }
    }

    private final DohProvider provider;
    private final DohTransport singleTransport;
    private final List<Endpoint> endpoints;
    private final DnsCache cache = new DnsCache();
    private final ConcurrentHashMap<String, CompletableFuture<byte[]>> inflight = new ConcurrentHashMap<>();

    /** Production constructor: selected provider with automatic Ali/DNSPod hedging. */
    public DohClient(DohProvider provider) {
        DohProvider selected = provider == null ? DohProvider.ALI : provider;
        this.provider = selected;
        this.singleTransport = null;
        Set<DohProvider> ordered = new LinkedHashSet<>();
        ordered.add(selected);
        // Domestic low-latency backups; keep the user's selection first while healthy.
        ordered.add(DohProvider.ALI);
        ordered.add(DohProvider.DNSPOD);
        List<Endpoint> list = new ArrayList<>();
        for (DohProvider p : ordered) {
            OkHttpClient http = buildHttpClient(p);
            list.add(new Endpoint(p, okHttpAsync(http, p.url), null, http));
        }
        this.endpoints = Collections.unmodifiableList(list);
    }

    /** Deterministic single-transport constructor for cache / validation tests. */
    public DohClient(DohProvider provider, DohTransport transport) {
        this.provider = provider == null ? DohProvider.ALI : provider;
        this.singleTransport = transport;
        this.endpoints = Collections.singletonList(
                new Endpoint(this.provider, null, transport, null));
    }

    /** Multi-provider constructor for race/failover tests using synchronous fake transports. */
    DohClient(List<DohProvider> providers, List<DohTransport> transports) {
        if (providers == null || transports == null || providers.size() != transports.size()
                || providers.isEmpty()) {
            throw new IllegalArgumentException("providers and transports must match");
        }
        this.provider = providers.get(0);
        this.singleTransport = providers.size() == 1 ? transports.get(0) : null;
        List<Endpoint> list = new ArrayList<>();
        for (int i = 0; i < providers.size(); i++) {
            DohTransport t = transports.get(i);
            AsyncTransport async = singleTransport != null ? null : syncAsync(t);
            list.add(new Endpoint(providers.get(i), async, singleTransport != null ? t : null, null));
        }
        this.endpoints = Collections.unmodifiableList(list);
    }

    public static OkHttpClient.Builder baseBuilder(DohProvider provider) {
        Dns bootstrapDns = hostname -> {
            if (provider.bootstrapHost.equalsIgnoreCase(hostname)) {
                List<InetAddress> addresses = new ArrayList<>();
                for (String ip : provider.bootstrapIps) {
                    addresses.add(InetAddress.getByName(ip));
                }
                return addresses;
            }
            return Dns.SYSTEM.lookup(hostname);
        };
        Dispatcher dispatcher = new Dispatcher();
        dispatcher.setMaxRequests(64);
        dispatcher.setMaxRequestsPerHost(32);
        return new OkHttpClient.Builder()
                .dns(bootstrapDns)
                .dispatcher(dispatcher)
                .connectionPool(new ConnectionPool(10, 5, TimeUnit.MINUTES))
                .connectTimeout(1600, TimeUnit.MILLISECONDS)
                .readTimeout(2800, TimeUnit.MILLISECONDS)
                .writeTimeout(2800, TimeUnit.MILLISECONDS)
                .callTimeout(3200, TimeUnit.MILLISECONDS)
                .retryOnConnectionFailure(true)
                .followRedirects(false)
                .followSslRedirects(false);
    }

    public static OkHttpClient buildHttpClient(DohProvider provider) {
        return baseBuilder(provider).build();
    }

    public DohProvider provider() {
        return provider;
    }

    /** Resolves raw DNS wire query via DoH. Returned response has the query's transaction id. */
    public byte[] resolve(byte[] query) throws IOException {
        if (query == null || query.length < 12) {
            throw new IOException("Empty DNS query");
        }
        String key = DnsWire.cacheKey(query, query.length);
        int txId = ((query[0] & 0xFF) << 8) | (query[1] & 0xFF);
        if (key != null) {
            DnsCache.Hit hit = cache.getHit(key, txId);
            if (hit != null) {
                if (hit.stale) {
                    refreshAsync(key, query);
                }
                return hit.response;
            }
            CompletableFuture<byte[]> mine = new CompletableFuture<>();
            CompletableFuture<byte[]> existing = inflight.putIfAbsent(key, mine);
            if (existing != null) {
                try {
                    byte[] shared = existing.get(6, TimeUnit.SECONDS);
                    return DnsWire.withId(shared, txId);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IOException("Interrupted waiting for DNS", e);
                } catch (Exception e) {
                    Throwable cause = e.getCause() == null ? e : e.getCause();
                    if (cause instanceof IOException) {
                        throw (IOException) cause;
                    }
                    throw new IOException("DNS lookup failed", cause);
                }
            }
            try {
                byte[] response = DnsWire.withId(resolveNetwork(query), txId);
                cache.put(key, response);
                mine.complete(response);
                return response;
            } catch (Throwable t) {
                mine.completeExceptionally(t);
                if (t instanceof IOException) {
                    throw (IOException) t;
                }
                throw new IOException("DNS lookup failed", t);
            } finally {
                inflight.remove(key, mine);
            }
        }
        byte[] response = resolveNetwork(query);
        return DnsWire.withId(response, txId);
    }

    /** Test hook: seed the cache with an entry that expires at the given epoch millisecond. */
    void seedCacheForTest(byte[] query, byte[] response, long expiresAt) {
        String key = DnsWire.cacheKey(query, query.length);
        if (key != null) {
            cache.putForTest(key, response, expiresAt);
        }
    }

    private void refreshAsync(String key, byte[] query) {
        if (key == null || inflight.containsKey(key)) {
            return;
        }
        CompletableFuture<byte[]> future = new CompletableFuture<>();
        if (inflight.putIfAbsent(key, future) != null) {
            return;
        }
        final byte[] copy = query.clone();
        try {
            REFRESH_POOL.execute(() -> {
                try {
                    byte[] response = resolveNetwork(copy);
                    cache.put(key, response);
                    future.complete(response);
                } catch (Throwable t) {
                    future.completeExceptionally(t);
                } finally {
                    inflight.remove(key, future);
                }
            });
        } catch (Throwable t) {
            future.completeExceptionally(t);
            inflight.remove(key, future);
        }
    }

    private byte[] resolveNetwork(byte[] query) throws IOException {
        if (singleTransport != null) {
            return validateResponse(singleTransport.exchange(query));
        }
        if (endpoints.size() == 1) {
            Endpoint only = endpoints.get(0);
            if (only.syncTransport != null) {
                return validateResponse(only.syncTransport.exchange(query));
            }
            return raceAsync(query);
        }
        return raceAsync(query);
    }

    private byte[] raceAsync(byte[] query) throws IOException {
        List<Endpoint> ordered = orderedEndpoints();
        int count = ordered.size();
        BlockingQueue<Outcome> queue = new LinkedBlockingQueue<>();
        List<Cancelable> active = Collections.synchronizedList(new ArrayList<>());
        int launched = 0;
        int failures = 0;
        Throwable lastError = null;
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(TOTAL_TIMEOUT_MS);
        long nextHedgeAt = System.nanoTime();

        try {
            while (true) {
                long now = System.nanoTime();
                if (launched < count && now >= nextHedgeAt) {
                    final int idx = launched++;
                    final Endpoint ep = ordered.get(idx);
                    final long startNanos = System.nanoTime();
                    Cancelable cancelable;
                    try {
                        cancelable = ep.asyncTransport.exchange(query, new AsyncCallback() {
                            @Override
                            public void onSuccess(byte[] response, long latencyNanos) {
                                queue.offer(new Outcome(idx, response, null, latencyNanos));
                            }

                            @Override
                            public void onFailure(Throwable error) {
                                queue.offer(new Outcome(idx, null, error, 0L));
                            }
                        });
                    } catch (Throwable t) {
                        queue.offer(new Outcome(idx, null, t, 0L));
                        cancelable = null;
                    }
                    if (cancelable != null) {
                        active.add(cancelable);
                    }
                    long delay = launched == 1 ? HEDGE_DELAY_MS : HEDGE_DELAY_NEXT_MS;
                    nextHedgeAt = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(delay);
                    continue;
                }

                long remaining = deadline - now;
                if (remaining <= 0) {
                    break;
                }
                long wait = remaining;
                if (launched < count) {
                    wait = Math.min(remaining, Math.max(0L, nextHedgeAt - now));
                }
                Outcome out = wait == 0
                        ? queue.poll()
                        : queue.poll(wait, TimeUnit.NANOSECONDS);
                if (out == null) {
                    continue;
                }
                Endpoint ep = ordered.get(out.endpointIndex);
                if (out.error == null) {
                    try {
                        byte[] response = validateResponse(out.response);
                        ep.recordSuccess(out.latencyNanos / 1_000_000L);
                        return response;
                    } catch (IOException invalid) {
                        out = new Outcome(out.endpointIndex, null, invalid, 0L);
                    }
                }
                lastError = out.error == null ? lastError : out.error;
                ep.recordFailure();
                failures++;
                if (launched < count) {
                    nextHedgeAt = System.nanoTime();
                } else if (failures >= count) {
                    break;
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted DNS race", e);
        } finally {
            synchronized (active) {
                for (Cancelable c : active) {
                    try {
                        c.cancel();
                    } catch (Throwable ignored) {
                    }
                }
            }
        }
        String detail = lastError == null || lastError.getMessage() == null
                ? "" : "：" + lastError.getMessage();
        throw new IOException("DoH 服务暂时不可用" + detail, lastError);
    }

    private List<Endpoint> orderedEndpoints() {
        if (endpoints.size() <= 1) {
            return endpoints;
        }
        long now = System.currentTimeMillis();
        Endpoint primary = endpoints.get(0);
        List<Endpoint> backups = new ArrayList<>(endpoints.subList(1, endpoints.size()));
        Collections.sort(backups, (a, b) -> {
            boolean ac = a.isCooling(now);
            boolean bc = b.isCooling(now);
            if (ac != bc) {
                return ac ? 1 : -1;
            }
            return Long.compare(a.latencyMs, b.latencyMs);
        });
        List<Endpoint> ordered = new ArrayList<>(endpoints.size());
        if (primary.isCooling(now)) {
            ordered.addAll(backups);
            ordered.add(primary);
        } else {
            ordered.add(primary);
            ordered.addAll(backups);
        }
        return ordered;
    }

    private static AsyncTransport syncAsync(DohTransport transport) {
        return (query, callback) -> {
            CompletableFuture<Void> future = CompletableFuture.runAsync(() -> {
                long start = System.nanoTime();
                try {
                    byte[] response = transport.exchange(query);
                    callback.onSuccess(response, System.nanoTime() - start);
                } catch (Throwable t) {
                    callback.onFailure(t);
                }
            });
            return () -> future.cancel(true);
        };
    }

    private static AsyncTransport okHttpAsync(final OkHttpClient client, final String url) {
        return (query, callback) -> {
            final long start = System.nanoTime();
            final Request request = buildRequest(url, query);
            final Call call = client.newCall(request);
            call.enqueue(new Callback() {
                @Override
                public void onFailure(Call call, IOException e) {
                    callback.onFailure(e);
                }

                @Override
                public void onResponse(Call call, Response response) {
                    try (Response r = response) {
                        if (!r.isSuccessful()) {
                            throw new IOException("DoH HTTP " + r.code());
                        }
                        ResponseBody body = r.body();
                        if (body == null) {
                            throw new IOException("Empty DoH response");
                        }
                        byte[] bytes = body.bytes();
                        if (bytes.length < 12 || !DnsWire.isResponse(bytes, bytes.length)) {
                            throw new IOException("Malformed DoH response");
                        }
                        callback.onSuccess(bytes, System.nanoTime() - start);
                    } catch (Throwable t) {
                        callback.onFailure(t);
                    }
                }
            });
            return call::cancel;
        };
    }

    private static Request buildRequest(String url, byte[] query) {
        return new Request.Builder()
                .url(url)
                .header("User-Agent", USER_AGENT)
                .header("Accept", "application/dns-message")
                .post(RequestBody.create(query, DNS_MESSAGE))
                .build();
    }

    private static byte[] validateResponse(byte[] response) throws IOException {
        if (response == null || response.length < 12
                || !DnsWire.isResponse(response, response.length)) {
            throw new IOException("Invalid DNS response");
        }
        return response;
    }

    public List<String> resolveIPv4(String hostname) throws IOException {
        byte[] query = DnsWire.buildQuery(hostname, DnsWire.TYPE_A);
        byte[] response = resolve(query);
        List<String> ips = DnsWire.extractIPv4(response, response.length);
        if (ips.isEmpty()) {
            int rc = DnsWire.rcode(response, response.length);
            if (rc != 0) {
                throw new IOException("DNS error rcode=" + rc);
            }
            throw new UnknownHostException("No IPv4 address for " + hostname);
        }
        return ips;
    }

    /** Dns implementation backed by DoH; can be plugged into OkHttp for IP-literal-free HTTPS checks. */
    public List<InetAddress> lookup(String hostname) throws UnknownHostException {
        try {
            List<String> ips = resolveIPv4(hostname);
            List<InetAddress> result = new ArrayList<>(ips.size());
            for (String ip : ips) {
                result.add(InetAddress.getByName(ip));
            }
            return result;
        } catch (UnknownHostException e) {
            throw e;
        } catch (IOException e) {
            UnknownHostException uhe = new UnknownHostException(hostname + ": " + e.getMessage());
            uhe.initCause(e);
            throw uhe;
        }
    }

    public static byte[] exchangeHttp(OkHttpClient client, String url, byte[] query) throws IOException {
        Request request = buildRequest(url, query);
        try (Response response = client.newCall(request).execute()) {
            if (!response.isSuccessful()) {
                throw new IOException("DoH HTTP " + response.code());
            }
            ResponseBody body = response.body();
            if (body == null) {
                throw new IOException("Empty DoH response");
            }
            byte[] bytes = body.bytes();
            if (bytes.length < 12 || !DnsWire.isResponse(bytes, bytes.length)) {
                throw new IOException("Malformed DoH response");
            }
            return bytes;
        }
    }

    public void close() {
        cache.clear();
        for (Endpoint ep : endpoints) {
            if (ep.httpClient != null) {
                try {
                    ep.httpClient.dispatcher().executorService().shutdown();
                    ep.httpClient.connectionPool().evictAll();
                } catch (Throwable ignored) {
                }
            }
        }
    }
}
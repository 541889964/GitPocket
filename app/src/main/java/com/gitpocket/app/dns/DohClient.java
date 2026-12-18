package com.gitpocket.app.dns;

import java.io.IOException;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import okhttp3.Dns;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * DoH client with fixed bootstrap IPs, TTL cache and no dependency on system DNS
 * for the DoH endpoint itself.
 */
public final class DohClient {
    private static final MediaType DNS_MESSAGE = MediaType.get("application/dns-message");
    private static final String USER_AGENT = "GitPocket/1.0 (Android)";

    private final DohProvider provider;
    private final DohTransport transport;
    private final DnsCache cache = new DnsCache();
    private final OkHttpClient httpClient;

    public DohClient(DohProvider provider) {
        this.provider = provider;
        this.httpClient = buildHttpClient(provider);
        this.transport = query -> exchangeHttp(httpClient, provider.url, query);
    }

    public DohClient(DohProvider provider, DohTransport transport) {
        this.provider = provider;
        this.transport = transport;
        this.httpClient = null;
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
        return new OkHttpClient.Builder()
                .dns(bootstrapDns)
                .connectTimeout(3500, TimeUnit.MILLISECONDS)
                .readTimeout(4000, TimeUnit.MILLISECONDS)
                .writeTimeout(4000, TimeUnit.MILLISECONDS)
                .callTimeout(5000, TimeUnit.MILLISECONDS)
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
            byte[] cached = cache.get(key, txId);
            if (cached != null) {
                return cached;
            }
        }
        byte[] response = transport.exchange(query);
        if (response == null || !DnsWire.isResponse(response, response.length)) {
            throw new IOException("Invalid DNS response");
        }
        response = DnsWire.withId(response, txId);
        if (key != null) {
            cache.put(key, response);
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
        Request request = new Request.Builder()
                .url(url)
                .header("User-Agent", USER_AGENT)
                .header("Accept", "application/dns-message")
                .post(RequestBody.create(query, DNS_MESSAGE))
                .build();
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
        DnsCache ignored = cache;
        ignored.clear();
        if (httpClient != null) {
            try {
                httpClient.dispatcher().executorService().shutdown();
                httpClient.connectionPool().evictAll();
            } catch (Exception ignoredEx) {
            }
        }
    }
}
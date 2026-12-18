package com.gitpocket.app.vpn;

import com.gitpocket.app.dns.DohClient;
import com.gitpocket.app.dns.DohProvider;
import com.wireguard.crypto.KeyPair;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.net.InetAddress;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

import okhttp3.Dns;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/** Registers a free Cloudflare WARP device over HTTPS and returns its WireGuard profile. */
public final class WarpClient {
    static final String REGISTER_URL = "https://api.cloudflareclient.com/v0a2158/reg";
    static final String CF_CLIENT_VERSION = "a-6.11-2223";
    private static final MediaType JSON = MediaType.get("application/json");

    private WarpClient() {
    }

    /** Performs a real registration. Blocking network call: run on a worker thread. */
    public static WarpProfile register() throws IOException {
        KeyPair keyPair = new KeyPair();
        String privateKey = keyPair.getPrivateKey().toBase64();
        String publicKey = keyPair.getPublicKey().toBase64();
        String body;
        try {
            body = buildRequestBody(publicKey);
        } catch (JSONException e) {
            throw new IOException("无法生成 WARP 注册请求", e);
        }

        DohClient doh = new DohClient(DohProvider.ALI);
        Dns resilientDns = hostname -> {
            try {
                List<InetAddress> resolved = doh.lookup(hostname);
                if (resolved != null && !resolved.isEmpty()) {
                    return resolved;
                }
            } catch (IOException ignored) {
            }
            return Dns.SYSTEM.lookup(hostname);
        };
        OkHttpClient http = DohClient.baseBuilder(DohProvider.ALI)
                .dns(resilientDns)
                .connectTimeout(5, java.util.concurrent.TimeUnit.SECONDS)
                .readTimeout(7, java.util.concurrent.TimeUnit.SECONDS)
                .writeTimeout(7, java.util.concurrent.TimeUnit.SECONDS)
                .callTimeout(11, java.util.concurrent.TimeUnit.SECONDS)
                .build();
        try {
            IOException last = null;
            for (int attempt = 0; attempt < 2; attempt++) {
                try {
                    return executeRegistration(http, body, privateKey);
                } catch (IOException e) {
                    last = e;
                    if (attempt == 0) {
                        try {
                            Thread.sleep(350);
                        } catch (InterruptedException ie) {
                            Thread.currentThread().interrupt();
                            throw e;
                        }
                    }
                }
            }
            throw last == null ? new IOException("WARP 注册失败") : last;
        } finally {
            try {
                http.dispatcher().executorService().shutdown();
                http.connectionPool().evictAll();
            } catch (Throwable ignored) {
            }
            doh.close();
        }
    }


    private static WarpProfile executeRegistration(OkHttpClient http, String body, String privateKey)
            throws IOException {
        Request request = new Request.Builder()
                .url(REGISTER_URL)
                .header("User-Agent", "okhttp/3.12.1")
                .header("CF-Client-Version", CF_CLIENT_VERSION)
                .header("Accept", "application/json")
                .post(RequestBody.create(body, JSON))
                .build();
        try (Response response = http.newCall(request).execute()) {
            if (!response.isSuccessful()) {
                throw new IOException("WARP 注册失败 HTTP " + response.code());
            }
            if (response.body() == null) {
                throw new IOException("WARP 注册响应为空");
            }
            return parseRegistration(response.body().string(), privateKey);
        }
    }

    static String buildRequestBody(String publicKey) throws JSONException {
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US);
        fmt.setTimeZone(TimeZone.getTimeZone("UTC"));
        JSONObject o = new JSONObject();
        o.put("key", publicKey);
        o.put("install_id", "");
        o.put("fcm_token", "");
        o.put("tos", fmt.format(new Date()));
        o.put("model", "PC");
        o.put("serial_number", "");
        o.put("locale", "en_US");
        return o.toString();
    }

    public static WarpProfile parseRegistration(String json, String privateKey) throws IOException {
        try {
            JSONObject root = new JSONObject(json);
            JSONObject config = root.optJSONObject("config");
            if (config == null) {
                throw new IOException("WARP 注册响应缺少 config");
            }
            JSONArray peers = config.optJSONArray("peers");
            if (peers == null || peers.length() == 0) {
                throw new IOException("WARP 注册响应缺少 peer");
            }
            JSONObject peer = peers.optJSONObject(0);
            JSONObject iface = config.optJSONObject("interface");
            JSONObject addresses = iface == null ? null : iface.optJSONObject("addresses");
            JSONObject endpoint = peer == null ? null : peer.optJSONObject("endpoint");
            if (peer == null || addresses == null) {
                throw new IOException("WARP 注册响应不完整");
            }
            WarpProfile p = new WarpProfile();
            p.deviceId = root.optString("id", "");
            p.token = root.optString("token", "");
            p.privateKey = privateKey == null ? "" : privateKey;
            p.peerPublicKey = peer.optString("public_key", "");
            p.addressV4 = addresses.optString("v4", "");
            p.addressV6 = addresses.optString("v6", "");
            p.endpointHost = WarpEndpoints.hostFromV4Endpoint(
                    endpoint == null ? "" : endpoint.optString("v4", ""));
            if (!p.isValid()) {
                throw new IOException("WARP 注册响应不完整");
            }
            return p;
        } catch (JSONException e) {
            throw new IOException("WARP 注册响应解析失败", e);
        }
    }
}
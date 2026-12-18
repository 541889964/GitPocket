package com.gitpocket.app.dns;

import android.os.Handler;
import android.os.Looper;

import java.io.IOException;
import java.net.ConnectException;
import java.net.InetAddress;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import javax.net.ssl.SSLException;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/** Runs four independent connectivity checks in parallel and explains what is wrong. */
public final class NetworkDiagnostics {
    private static final String RAW_TEST_URL =
            "https://raw.githubusercontent.com/github/gitignore/main/Android.gitignore";
    private static final String UA = "GitPocket/1.0 (Android)";

    public static final class CheckResult {
        public final boolean ok;
        public final long ms;
        public final String detail;

        public CheckResult(boolean ok, long ms, String detail) {
            this.ok = ok;
            this.ms = ms;
            this.detail = detail == null ? "" : detail;
        }
    }

    public static final class Report {
        public final CheckResult systemDns;
        public final CheckResult doh;
        public final CheckResult httpsGithub;
        public final CheckResult httpsRaw;
        public final String headline;
        public final String advice;

        Report(CheckResult systemDns, CheckResult doh, CheckResult httpsGithub, CheckResult httpsRaw) {
            this.systemDns = systemDns;
            this.doh = doh;
            this.httpsGithub = httpsGithub;
            this.httpsRaw = httpsRaw;
            boolean reachable = httpsGithub.ok && httpsRaw.ok;
            if (reachable) {
                if (!systemDns.ok && doh.ok) {
                    headline = "开启全局加速可恢复访问";
                    advice = "系统 DNS 解析异常，但 GitHub 连接正常。建议开启全局加速，通过 WARP 加密隧道稳定访问。";
                } else {
                    headline = "GitHub 直连正常";
                    advice = "当前网络可以正常访问 GitHub 与 Raw 文件服务。无需额外操作；若之后出现打不开或加载慢，可一键开启全局加速。";
                }
            } else if (doh.ok) {
                headline = "当前网络无法直连 GitHub";
                advice = "DNS 解析正常，但 HTTPS 连接 GitHub 失败。开启全局加速后全部流量将经 WARP 加密隧道转发，可解决 IP 封锁与链路限速问题。";
            } else {
                headline = "网络连接受限";
                advice = "当前网络对 GitHub 与加密 DNS 均受限。仍可尝试开启全局加速：先连接 Cloudflare WARP，再经隧道访问 GitHub。";
            }
        }
    }

    public interface Callback {
        void onComplete(Report report);
    }

    private NetworkDiagnostics() {
    }

    public static void run(DohProvider provider, Callback callback) {
        ExecutorService pool = Executors.newFixedThreadPool(4, r -> {
            Thread t = new Thread(r, "gitpocket-diag");
            t.setDaemon(true);
            return t;
        });
        Handler main = new Handler(Looper.getMainLooper());
        DohClient doh = new DohClient(provider);
        OkHttpClient https = DohClient.baseBuilder(provider)
                .dns(doh::lookup)
                .connectTimeout(4, TimeUnit.SECONDS)
                .readTimeout(4, TimeUnit.SECONDS)
                .callTimeout(5500, TimeUnit.MILLISECONDS)
                .followRedirects(true)
                .followSslRedirects(true)
                .build();

        Future<CheckResult> systemFuture = pool.submit((Callable<CheckResult>) NetworkDiagnostics::checkSystemDns);
        Future<CheckResult> dohFuture = pool.submit((Callable<CheckResult>) () -> checkDoh(doh));
        Future<CheckResult> githubFuture = pool.submit((Callable<CheckResult>) () -> checkHttps(https, "https://github.com/"));
        Future<CheckResult> rawFuture = pool.submit((Callable<CheckResult>) () -> checkHttps(https, RAW_TEST_URL));

        Thread coordinator = new Thread(() -> {
            CheckResult sys = await(systemFuture);
            CheckResult dohResult = await(dohFuture);
            CheckResult github = await(githubFuture);
            CheckResult raw = await(rawFuture);
            Report report = new Report(sys, dohResult, github, raw);
            pool.shutdownNow();
            try {
                https.dispatcher().executorService().shutdown();
                https.connectionPool().evictAll();
            } catch (Exception ignored) {
            }
            doh.close();
            main.post(() -> callback.onComplete(report));
        }, "gitpocket-diag-wait");
        coordinator.setDaemon(true);
        coordinator.start();
    }

    private static CheckResult await(Future<CheckResult> future) {
        try {
            return future.get(6500, TimeUnit.MILLISECONDS);
        } catch (Exception e) {
            future.cancel(true);
            return new CheckResult(false, 0, "检测超时");
        }
    }

    static CheckResult checkSystemDns() {
        long start = System.nanoTime();
        try {
            InetAddress[] addresses = InetAddress.getAllByName("github.com");
            long ms = elapsedMs(start);
            List<String> v4 = new ArrayList<>();
            for (InetAddress address : addresses) {
                String host = address.getHostAddress();
                if (host != null && !host.contains(":") && !v4.contains(host)) {
                    v4.add(host);
                }
            }
            if (v4.isEmpty()) {
                return new CheckResult(false, ms, "未返回 IPv4 地址");
            }
            String display = v4.size() > 1 ? v4.get(0) + " 等 " + v4.size() + " 个" : v4.get(0);
            return new CheckResult(true, ms, "github.com → " + display + " · " + ms + " ms");
        } catch (Exception e) {
            return new CheckResult(false, elapsedMs(start), "解析失败 · " + shortError(e));
        }
    }

    static CheckResult checkDoh(DohProvider provider) {
        DohClient client = new DohClient(provider);
        try {
            return checkDoh(client);
        } finally {
            client.close();
        }
    }

    static CheckResult checkDoh(DohClient client) {
        long start = System.nanoTime();
        try {
            List<String> ips = client.resolveIPv4("github.com");
            long ms = elapsedMs(start);
            return new CheckResult(true, ms, "github.com → " + ips.get(0) + " · " + ms + " ms");
        } catch (Exception e) {
            return new CheckResult(false, elapsedMs(start), "不可用 · " + shortError(e));
        }
    }

    static CheckResult checkHttps(OkHttpClient client, String url) {
        long start = System.nanoTime();
        Request request = new Request.Builder()
                .url(url)
                .header("User-Agent", UA)
                .header("Accept", "*/*")
                .build();
        try (Response response = client.newCall(request).execute()) {
            long ms = elapsedMs(start);
            int code = response.code();
            ResponseBody body = response.body();
            if (body != null) {
                try {
                    body.close();
                } catch (Exception ignored) {
                }
            }
            boolean ok = code >= 200 && code < 500;
            return new CheckResult(ok, ms, (ok ? "HTTP " : "HTTP ") + code + " · " + ms + " ms");
        } catch (Exception e) {
            return new CheckResult(false, elapsedMs(start), "连接失败 · " + shortError(e));
        }
    }

    private static long elapsedMs(long startNanos) {
        return Math.max(1L, (System.nanoTime() - startNanos) / 1_000_000L);
    }

    static String shortError(Throwable error) {
        if (error instanceof SocketTimeoutException) {
            return "连接超时";
        }
        if (error instanceof UnknownHostException) {
            return "域名解析失败";
        }
        if (error instanceof ConnectException) {
            return "无法连接服务器";
        }
        if (error instanceof SSLException) {
            return "TLS 握手失败";
        }
        String msg = error.getMessage();
        if (msg == null || msg.trim().isEmpty()) {
            return error.getClass().getSimpleName();
        }
        msg = msg.replace('\n', ' ').trim();
        return msg.length() > 48 ? msg.substring(0, 48) + "…" : msg;
    }
}
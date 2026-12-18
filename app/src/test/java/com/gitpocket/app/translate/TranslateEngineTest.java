package com.gitpocket.app.translate;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Looper;

import androidx.test.core.app.ApplicationProvider;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import okhttp3.OkHttpClient;

/** Offline tests for the translation engine using a localhost fake provider server. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class TranslateEngineTest {
    private TestServer server;
    private String baseUrl;
    private Context app;
    private SharedPreferences prefs;
    private OkHttpClient client;

    private volatile int edgeStatus = 200;
    private volatile int myMemoryStatus = 500;
    private volatile int googleStatus = 500;
    private final List<String> edgeBodies = Collections.synchronizedList(new ArrayList<>());
    private final List<String> myMemoryQueries = Collections.synchronizedList(new ArrayList<>());
    private final List<String> googleQueries = Collections.synchronizedList(new ArrayList<>());

    @Before
    public void setUp() throws Exception {
        app = ApplicationProvider.getApplicationContext();
        prefs = app.getSharedPreferences("translate_test_cache", Context.MODE_PRIVATE);
        prefs.edit().clear().commit();
        client = new OkHttpClient.Builder()
                .connectTimeout(2, TimeUnit.SECONDS)
                .readTimeout(3, TimeUnit.SECONDS)
                .writeTimeout(3, TimeUnit.SECONDS)
                .callTimeout(4, TimeUnit.SECONDS)
                .retryOnConnectionFailure(false)
                .build();
        server = new TestServer(this::handle);
        server.start();
        baseUrl = "http://127.0.0.1:" + server.port();
    }

    @After
    public void tearDown() {
        if (server != null) {
            server.close();
            server = null;
        }
        prefs.edit().clear().commit();
    }

    private TranslateEngine engine() {
        return new TranslateEngine(client, client,
                baseUrl + "/edge?from=en&to=zh-Hans&isEnterpriseClient=false",
                baseUrl + "/mymemory",
                baseUrl + "/google",
                prefs);
    }

    private Resp handle(String method, String path, String query, String requestBody) {
        try {
            if ("/edge".equals(path)) {
                edgeBodies.add(requestBody);
                if (edgeStatus != 200) {
                    return new Resp(edgeStatus, "{}");
                }
                JSONArray sources = new JSONArray(requestBody);
                JSONArray response = new JSONArray();
                for (int i = 0; i < sources.length(); i++) {
                    JSONObject translation = new JSONObject();
                    translation.put("text", "译文:" + sources.optString(i));
                    JSONArray translations = new JSONArray().put(translation);
                    response.put(new JSONObject().put("translations", translations));
                }
                return new Resp(200, response.toString());
            } else if ("/mymemory".equals(path)) {
                myMemoryQueries.add(query == null ? "" : query);
                if (myMemoryStatus != 200) {
                    return new Resp(myMemoryStatus, "{}");
                }
                JSONObject body = new JSONObject();
                body.put("responseStatus", 200);
                body.put("responseData", new JSONObject().put("translatedText", "备用译文 &amp; 测试"));
                return new Resp(200, body.toString());
            } else if ("/google".equals(path)) {
                googleQueries.add(query == null ? "" : query);
                if (googleStatus != 200) {
                    return new Resp(googleStatus, "{}");
                }
                return new Resp(200, "[[[\"谷歌译文\"]]]");
            }
            return new Resp(404, "{}");
        } catch (Exception e) {
            return new Resp(500, "{}");
        }
    }

    private static final class Resp {
        final int status;
        final String body;

        Resp(int status, String body) {
            this.status = status;
            this.body = body;
        }
    }

    /** Minimal HTTP/1.1 server built on java.net.ServerSocket (android.jar test classpath has no HttpServer). */
    private static final class TestServer {
        interface Handler {
            Resp handle(String method, String path, String query, String body);
        }

        private final ServerSocket socket;
        private final Thread thread;
        private final Handler handler;
        private volatile boolean running = true;

        TestServer(Handler handler) throws IOException {
            this.handler = handler;
            this.socket = new ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"));
            this.thread = new Thread(this::loop, "fake-translate-server");
            this.thread.setDaemon(true);
        }

        void start() {
            thread.start();
        }

        int port() {
            return socket.getLocalPort();
        }

        private void loop() {
            while (running) {
                try (Socket client = socket.accept()) {
                    client.setSoTimeout(3000);
                    InputStream in = new BufferedInputStream(client.getInputStream());
                    String requestLine = readLine(in);
                    if (requestLine == null || requestLine.isEmpty()) {
                        continue;
                    }
                    String[] parts = requestLine.split(" ");
                    String method = parts.length > 0 ? parts[0] : "GET";
                    String target = parts.length > 1 ? parts[1] : "/";
                    int contentLength = 0;
                    String line;
                    while ((line = readLine(in)) != null && !line.isEmpty()) {
                        String lower = line.toLowerCase(Locale.ROOT);
                        if (lower.startsWith("content-length:")) {
                            try {
                                contentLength = Integer.parseInt(line.substring("content-length:".length()).trim());
                            } catch (NumberFormatException ignored) {
                                contentLength = 0;
                            }
                        }
                    }
                    byte[] body = new byte[Math.max(0, contentLength)];
                    int read = 0;
                    while (read < body.length) {
                        int n = in.read(body, read, body.length - read);
                        if (n < 0) {
                            break;
                        }
                        read += n;
                    }
                    String path = target;
                    String query = "";
                    int qi = target.indexOf('?');
                    if (qi >= 0) {
                        path = target.substring(0, qi);
                        query = target.substring(qi + 1);
                    }
                    Resp resp = handler.handle(method, path, query, new String(body, 0, read, StandardCharsets.UTF_8));
                    byte[] bytes = resp.body.getBytes(StandardCharsets.UTF_8);
                    String head = "HTTP/1.1 " + resp.status + (resp.status == 200 ? " OK" : " Error")
                            + "\r\nContent-Type: application/json; charset=utf-8"
                            + "\r\nContent-Length: " + bytes.length
                            + "\r\nConnection: close\r\n\r\n";
                    OutputStream out = client.getOutputStream();
                    out.write(head.getBytes(StandardCharsets.US_ASCII));
                    out.write(bytes);
                    out.flush();
                } catch (Exception ignored) {
                    if (!running) {
                        return;
                    }
                }
            }
        }

        private static String readLine(InputStream in) throws IOException {
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            int c;
            boolean any = false;
            while ((c = in.read()) != -1) {
                any = true;
                if (c == '\n') {
                    break;
                }
                if (c != '\r') {
                    buf.write(c);
                }
            }
            return any ? buf.toString("UTF-8") : null;
        }

        void close() {
            running = false;
            try {
                socket.close();
            } catch (IOException ignored) {
            }
        }
    }

    @Test
    public void glossaryAndPostProcess_useGitHubWording() {
        assertEquals("设置", TranslateEngine.lookupGlossary("Settings"));
        assertEquals("拉取请求", TranslateEngine.lookupGlossary("Pull Requests"));
        assertEquals("仓库", TranslateEngine.lookupGlossary("repositories"));
        assertEquals("操作", TranslateEngine.lookupGlossary("Actions"));
        assertEquals("GitHub 仓库", TranslateEngine.postProcess("GitHub 存储库"));
        assertEquals("设置", TranslateEngine.postProcess("设定"));
        assertTrue(TranslateEngine.needsTranslation("Hello world"));
        assertTrue(!TranslateEngine.needsTranslation("已经是中文"));
        assertTrue(!TranslateEngine.needsTranslation("12345"));
    }

    @Test
    public void edgeBatch_dedupesGlossaryPreservesWhitespaceAndCaches() throws Exception {
        edgeStatus = 200;
        TranslateEngine engine = engine();
        List<String> input = Arrays.asList(
                "  Settings  ",
                "Hello world",
                "Hello world",
                "  Hello world  ",
                "已经是中文",
                "   ");
        List<String> out = engine.translateNow(input, null);
        assertEquals("  设置  ", out.get(0));
        assertEquals("译文:Hello world", out.get(1));
        assertEquals("译文:Hello world", out.get(2));
        assertEquals("  译文:Hello world  ", out.get(3));
        assertEquals("已经是中文", out.get(4));
        assertEquals("   ", out.get(5));

        // Glossary + duplicate dedupe: only "Hello world" is sent once.
        assertEquals(1, edgeBodies.size());
        JSONArray sent = new JSONArray(edgeBodies.get(0));
        assertEquals(1, sent.length());
        assertEquals("Hello world", sent.getString(0));
        assertTrue(engine.memoryCacheSize() >= 1);
        assertEquals("译文:Hello world", prefs.getString("Hello world", null));

        // A fresh engine reads the persisted cache and performs no network call.
        TranslateEngine second = engine();
        List<String> cached = second.translateNow(Collections.singletonList("Hello world"), null);
        assertEquals("译文:Hello world", cached.get(0));
        assertEquals(1, edgeBodies.size());
    }

    @Test
    public void edgeFailure_fallsBackToMyMemory_htmlUnescapedAndCooldownHonored() throws Exception {
        edgeStatus = 500;
        myMemoryStatus = 200;
        TranslateEngine engine = engine();
        List<String> out = engine.translateNow(Arrays.asList("First sentence", "Second sentence"), null);
        assertEquals("备用译文 & 测试", out.get(0));
        assertEquals("备用译文 & 测试", out.get(1));
        assertEquals(1, edgeBodies.size());
        assertEquals(2, myMemoryQueries.size());
        assertTrue(myMemoryQueries.get(0).contains("langpair=en%7Czh-CN"));

        // Edge is in cooldown: another chunk goes straight to MyMemory.
        List<String> more = engine.translateNow(Collections.singletonList("Third sentence"), null);
        assertEquals("备用译文 & 测试", more.get(0));
        assertEquals(1, edgeBodies.size());
        assertEquals(3, myMemoryQueries.size());
    }

    @Test
    public void fallbackToGoogle_whenEdgeAndMyMemoryFail() throws Exception {
        edgeStatus = 500;
        myMemoryStatus = 503;
        googleStatus = 200;
        TranslateEngine engine = engine();
        List<String> out = engine.translateNow(Collections.singletonList("Hello world"), null);
        assertEquals("谷歌译文", out.get(0));
        assertEquals(1, edgeBodies.size());
        assertEquals(1, myMemoryQueries.size());
        assertEquals(1, googleQueries.size());
    }

    @Test
    public void allProvidersFail_reportsFriendlyChineseError() {
        edgeStatus = 500;
        myMemoryStatus = 500;
        googleStatus = 500;
        TranslateEngine engine = engine();
        try {
            engine.translateNow(Collections.singletonList("Hello world"), null);
            fail("expected TranslateException");
        } catch (TranslateException e) {
            assertEquals("翻译服务暂时不可用，请检查网络后重试", e.getMessage());
        }
    }

    @Test
    public void chunking_respectsItemAndCharLimitsAndReportsProgress() throws Exception {
        edgeStatus = 200;
        TranslateEngine engine = engine();
        StringBuilder longSentence = new StringBuilder();
        for (int i = 0; i < 14; i++) {
            longSentence.append("Repository documentation sentence number ").append(i).append(". ");
        }
        List<String> input = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            input.add("Item " + i + " " + longSentence);
        }
        List<String> progress = new ArrayList<>();
        List<String> out = engine.translateNow(input, (done, total) -> progress.add(done + "/" + total));
        assertEquals(30, out.size());
        for (int i = 0; i < 30; i++) {
            assertTrue(out.get(i).startsWith("译文:Item " + i + " "));
        }
        assertTrue("expected multiple requests, got " + edgeBodies.size(), edgeBodies.size() >= 2);
        for (String body : edgeBodies) {
            JSONArray sent = new JSONArray(body);
            assertTrue("chunk too large: " + sent.length(), sent.length() <= 24);
            int chars = 0;
            for (int i = 0; i < sent.length(); i++) {
                chars += sent.getString(i).length();
            }
            assertTrue("chunk chars too large: " + chars, sent.length() == 1 || chars <= 2600);
        }
        assertTrue(progress.size() >= 2);
        assertEquals("30/30", progress.get(progress.size() - 1));
    }

    @Test
    public void asyncTranslation_deliversCallbacksOnMainThread() throws Exception {
        edgeStatus = 200;
        TranslateEngine engine = engine();
        final CountDownLatch latch = new CountDownLatch(1);
        final AtomicReference<List<String>> result = new AtomicReference<>();
        final AtomicBoolean mainThread = new AtomicBoolean(false);
        final AtomicBoolean sawProgress = new AtomicBoolean(false);
        engine.translateAsync(Arrays.asList("Hello", "World"), new TranslateEngine.Listener() {
            @Override
            public void onProgress(int done, int total) {
                sawProgress.set(true);
            }

            @Override
            public void onSuccess(List<String> translations, String provider) {
                mainThread.set(Looper.myLooper() == Looper.getMainLooper());
                result.set(translations);
                latch.countDown();
            }

            @Override
            public void onError(TranslateException error) {
                latch.countDown();
            }
        });
        long deadline = System.currentTimeMillis() + 5000;
        while (latch.getCount() > 0 && System.currentTimeMillis() < deadline) {
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            Thread.sleep(15);
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertEquals("async callback should arrive", 0, latch.getCount());
        assertNotNull(result.get());
        assertEquals(Arrays.asList("译文:Hello", "译文:World"), result.get());
        assertTrue("callback must be on main thread", mainThread.get());
        assertTrue("progress callback expected", sawProgress.get());
    }

    @Test
    public void scriptAsset_isPackagedWithExpectedEntryPoints() throws Exception {
        try (InputStream in = app.getAssets().open("translate.js")) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
            String js = out.toString("UTF-8");
            assertTrue(js.contains("window.__gpTranslator"));
            assertTrue(js.contains("collect: collect"));
            assertTrue(js.contains("apply: apply"));
            assertTrue(js.contains("restore: restore"));
            assertTrue(js.contains("SKIP_SELECTOR"));
            assertTrue(js.contains("a[href*=\"/blob/\"]"));
        }
    }
}
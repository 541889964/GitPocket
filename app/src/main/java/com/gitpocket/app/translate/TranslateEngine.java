package com.gitpocket.app.translate;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.text.Html;

import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * English → Simplified Chinese translation engine.
 *
 * <p>Primary provider is Microsoft Edge's translator endpoint (batch, no key). If it is unreachable
 * the engine automatically falls back to MyMemory and then Google's public endpoint. Results are
 * deduplicated per request, checked against a GitHub glossary and cached (memory + disk) so that
 * re-visiting a page is nearly instant and repeated text is never sent twice.</p>
 */
public final class TranslateEngine {
    public interface ProgressSink {
        void onProgress(int done, int total);
    }

    /** Callbacks are always delivered on the main thread. */
    public interface Listener {
        void onProgress(int done, int total);

        void onSuccess(List<String> translations, String provider);

        void onError(TranslateException error);
    }

    public static final String PROVIDER_EDGE = "Microsoft";
    public static final String PROVIDER_MYMEMORY = "MyMemory";
    public static final String PROVIDER_GOOGLE = "Google";

    private static final String PREF_FILE = "gitpocket_translate_cache";
    private static final String USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) "
                    + "Chrome/126.0.0.0 Mobile Safari/537.36 EdgA/126.0.0.0";
    private static final MediaType JSON = MediaType.get("application/json; charset=utf-8");

    private static final String DEFAULT_EDGE_URL =
            "https://edge.microsoft.com/translate/translatetext?from=en&to=zh-Hans&isEnterpriseClient=false";
    private static final String DEFAULT_MYMEMORY_URL = "https://api.mymemory.translated.net/get";
    private static final String DEFAULT_GOOGLE_URL = "https://translate.googleapis.com/translate_a/single";

    private static final int MAX_CHUNK_ITEMS = 24;
    private static final int MAX_CHUNK_CHARS = 2600;
    private static final int MAX_CACHE_KEY_CHARS = 600;
    private static final int MAX_MEMORY_CACHE = 900;
    private static final int PERSIST_TRIM_TO = 500;
    private static final long PROVIDER_COOLDOWN_MS = 45_000L;

    private static volatile TranslateEngine instance;

    private final OkHttpClient httpPrimary;
    private final OkHttpClient httpFallback;
    private final String edgeUrl;
    private final String myMemoryUrl;
    private final String googleUrl;
    private final SharedPreferences cachePrefs;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "gitpocket-translate");
        t.setDaemon(true);
        return t;
    });

    private final Object cacheLock = new Object();
    private final LinkedHashMap<String, String> memoryCache = new LinkedHashMap<>(128, 0.75f, true);
    private boolean cacheLoaded;
    private boolean cacheDirty;

    // Only touched from the worker thread (or from tests invoking translateNow synchronously).
    private long edgeCooldownUntil;
    private long myMemoryCooldownUntil;
    private long googleCooldownUntil;

    public static TranslateEngine get(Context context) {
        TranslateEngine local = instance;
        if (local != null) {
            return local;
        }
        synchronized (TranslateEngine.class) {
            if (instance == null) {
                Context app = context.getApplicationContext();
                OkHttpClient primary = new OkHttpClient.Builder()
                        .connectTimeout(4, TimeUnit.SECONDS)
                        .readTimeout(8, TimeUnit.SECONDS)
                        .writeTimeout(8, TimeUnit.SECONDS)
                        .callTimeout(12, TimeUnit.SECONDS)
                        .retryOnConnectionFailure(false)
                        .build();
                OkHttpClient fallback = new OkHttpClient.Builder()
                        .connectTimeout(3, TimeUnit.SECONDS)
                        .readTimeout(5, TimeUnit.SECONDS)
                        .writeTimeout(5, TimeUnit.SECONDS)
                        .callTimeout(7, TimeUnit.SECONDS)
                        .retryOnConnectionFailure(false)
                        .build();
                SharedPreferences prefs = app.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE);
                instance = new TranslateEngine(primary, fallback, DEFAULT_EDGE_URL,
                        DEFAULT_MYMEMORY_URL, DEFAULT_GOOGLE_URL, prefs);
            }
            return instance;
        }
    }

    TranslateEngine(OkHttpClient httpPrimary, OkHttpClient httpFallback, String edgeUrl,
                    String myMemoryUrl, String googleUrl, SharedPreferences cachePrefs) {
        this.httpPrimary = httpPrimary;
        this.httpFallback = httpFallback;
        this.edgeUrl = edgeUrl;
        this.myMemoryUrl = myMemoryUrl;
        this.googleUrl = googleUrl;
        this.cachePrefs = cachePrefs;
    }

    /** Asynchronous batch translation. Callbacks are posted to the main thread. */
    public void translateAsync(List<String> texts, Listener listener) {
        if (texts == null || listener == null) {
            return;
        }
        final List<String> copy = new ArrayList<>(texts);
        executor.execute(() -> {
            try {
                BatchResult result = translateBatch(copy, (done, total) ->
                        postToMain(() -> listener.onProgress(done, total)));
                postToMain(() -> listener.onSuccess(result.translations, result.providerLabel));
            } catch (TranslateException e) {
                postToMain(() -> listener.onError(e));
            } catch (Throwable t) {
                postToMain(() -> listener.onError(new TranslateException("翻译失败，请稍后重试")));
            }
        });
    }

    /** Blocking batch translation, used by tests and the async worker. */
    List<String> translateNow(List<String> texts, ProgressSink sink) throws TranslateException {
        return translateBatch(texts, sink).translations;
    }

    private void postToMain(Runnable action) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            action.run();
        } else {
            main.post(action);
        }
    }

    private static final class BatchResult {
        final List<String> translations;
        final String providerLabel;

        BatchResult(List<String> translations, String providerLabel) {
            this.translations = translations;
            this.providerLabel = providerLabel;
        }
    }

    private static final class Outer {
        final String prefix;
        final String core;
        final String suffix;

        Outer(String prefix, String core, String suffix) {
            this.prefix = prefix;
            this.core = core;
            this.suffix = suffix;
        }

        String wrap(String translated) {
            return prefix + translated + suffix;
        }
    }

    private static Outer splitOuter(String raw) {
        if (raw == null) {
            return new Outer("", "", "");
        }
        int start = 0;
        int end = raw.length();
        while (start < end && Character.isWhitespace(raw.charAt(start))) {
            start++;
        }
        while (end > start && Character.isWhitespace(raw.charAt(end - 1))) {
            end--;
        }
        return new Outer(raw.substring(0, start), raw.substring(start, end), raw.substring(end));
    }

    private BatchResult translateBatch(List<String> texts, ProgressSink sink) throws TranslateException {
        int total = texts == null ? 0 : texts.size();
        List<String> output = new ArrayList<>(Collections.nCopies(total, ""));
        if (total == 0) {
            return new BatchResult(output, "");
        }

        // Deduplicate identical strings in this batch so repeated labels are only sent once.
        LinkedHashMap<String, List<Integer>> pending = new LinkedHashMap<>();
        int completed = 0;
        for (int i = 0; i < total; i++) {
            String raw = texts.get(i) == null ? "" : texts.get(i);
            Outer outer = splitOuter(raw);
            if (outer.core.isEmpty()) {
                output.set(i, raw);
                continue;
            }
            if (!needsTranslation(outer.core)) {
                output.set(i, raw);
                continue;
            }
            String glossary = lookupGlossary(outer.core);
            if (glossary != null) {
                output.set(i, outer.wrap(glossary));
                completed++;
                continue;
            }
            String cached = cacheGet(outer.core);
            if (cached != null) {
                output.set(i, outer.wrap(cached));
                completed++;
                continue;
            }
            List<Integer> indexes = pending.get(outer.core);
            if (indexes == null) {
                indexes = new ArrayList<>();
                pending.put(outer.core, indexes);
            }
            indexes.add(i);
        }

        if (sink != null && completed > 0) {
            sink.onProgress(completed, total);
        }
        if (pending.isEmpty()) {
            return new BatchResult(output, "");
        }

        List<String> keys = new ArrayList<>(pending.keySet());
        Set<String> providers = new LinkedHashSet<>();
        int cursor = 0;
        try {
            while (cursor < keys.size()) {
                List<String> chunk = new ArrayList<>();
                int chunkChars = 0;
                while (cursor + chunk.size() < keys.size()) {
                    String candidate = keys.get(cursor + chunk.size());
                    boolean full = !chunk.isEmpty()
                            && (chunk.size() >= MAX_CHUNK_ITEMS || chunkChars + candidate.length() > MAX_CHUNK_CHARS);
                    if (full) {
                        break;
                    }
                    chunk.add(candidate);
                    chunkChars += candidate.length();
                }
                cursor += chunk.size();

                ProviderResult result = translateChunkWithFallback(chunk);
                providers.add(result.provider);
                for (int j = 0; j < chunk.size(); j++) {
                    String source = chunk.get(j);
                    String translated = postProcess(result.texts.get(j));
                    if (translated.isEmpty()) {
                        translated = source;
                    }
                    String wrapped = lookupGlossary(source);
                    if (wrapped == null) {
                        cachePut(source, translated);
                    }
                    List<Integer> indexes = pending.get(source);
                    if (indexes != null) {
                        for (int idx : indexes) {
                            Outer outer = splitOuter(texts.get(idx));
                            output.set(idx, outer.wrap(wrapped == null ? translated : wrapped));
                        }
                        completed += indexes.size();
                    }
                }
                if (sink != null) {
                    sink.onProgress(completed, total);
                }
            }
        } finally {
            flushCache();
        }
        String providerLabel = providers.size() == 1 ? providers.iterator().next()
                : providers.isEmpty() ? "" : "自动回退";
        return new BatchResult(output, providerLabel);
    }

    private static final class ProviderResult {
        final List<String> texts;
        final String provider;

        ProviderResult(List<String> texts, String provider) {
            this.texts = texts;
            this.provider = provider;
        }
    }

    private ProviderResult translateChunkWithFallback(List<String> chunk) throws TranslateException {
        long now = System.currentTimeMillis();
        if (now >= edgeCooldownUntil) {
            try {
                return new ProviderResult(callEdge(chunk), PROVIDER_EDGE);
            } catch (TranslateException e) {
                edgeCooldownUntil = System.currentTimeMillis() + PROVIDER_COOLDOWN_MS;
            } catch (Throwable t) {
                edgeCooldownUntil = System.currentTimeMillis() + PROVIDER_COOLDOWN_MS;
            }
        }
        if (System.currentTimeMillis() >= myMemoryCooldownUntil && maxLength(chunk) <= 480) {
            try {
                return new ProviderResult(callMyMemory(chunk), PROVIDER_MYMEMORY);
            } catch (TranslateException e) {
                myMemoryCooldownUntil = System.currentTimeMillis() + PROVIDER_COOLDOWN_MS;
            } catch (Throwable t) {
                myMemoryCooldownUntil = System.currentTimeMillis() + PROVIDER_COOLDOWN_MS;
            }
        }
        if (System.currentTimeMillis() >= googleCooldownUntil && maxLength(chunk) <= 1800) {
            try {
                return new ProviderResult(callGoogle(chunk), PROVIDER_GOOGLE);
            } catch (TranslateException e) {
                googleCooldownUntil = System.currentTimeMillis() + PROVIDER_COOLDOWN_MS;
            } catch (Throwable t) {
                googleCooldownUntil = System.currentTimeMillis() + PROVIDER_COOLDOWN_MS;
            }
        }
        throw new TranslateException("翻译服务暂时不可用，请检查网络后重试");
    }

    private static int maxLength(List<String> texts) {
        int max = 0;
        for (String s : texts) {
            if (s != null && s.length() > max) {
                max = s.length();
            }
        }
        return max;
    }

    // ---------------------------------------------------------------------------------------------
    // Providers
    // ---------------------------------------------------------------------------------------------

    private List<String> callEdge(List<String> chunk) throws TranslateException {
        try {
            JSONArray payload = new JSONArray();
            for (String text : chunk) {
                payload.put(text);
            }
            Request request = new Request.Builder()
                    .url(edgeUrl)
                    .header("User-Agent", USER_AGENT)
                    .header("Accept", "*/*")
                    .header("Origin", "https://edge.microsoft.com")
                    .header("Referer", "https://edge.microsoft.com/")
                    .post(RequestBody.create(payload.toString(), JSON))
                    .build();
            try (Response response = httpPrimary.newCall(request).execute()) {
                String raw = readBody(response);
                if (!response.isSuccessful()) {
                    throw new TranslateException("Microsoft 翻译返回 HTTP " + response.code());
                }
                JSONArray array = new JSONArray(raw);
                if (array.length() != chunk.size()) {
                    throw new TranslateException("Microsoft 翻译返回数量不匹配");
                }
                List<String> out = new ArrayList<>(chunk.size());
                for (int i = 0; i < array.length(); i++) {
                    JSONObject item = array.optJSONObject(i);
                    JSONArray translations = item == null ? null : item.optJSONArray("translations");
                    JSONObject first = translations == null ? null : translations.optJSONObject(0);
                    String text = first == null ? null : first.optString("text", null);
                    if (text == null) {
                        throw new TranslateException("Microsoft 翻译返回格式异常");
                    }
                    out.add(text);
                }
                return out;
            }
        } catch (TranslateException e) {
            throw e;
        } catch (Throwable t) {
            throw new TranslateException("Microsoft 翻译连接失败");
        }
    }

    private List<String> callMyMemory(List<String> chunk) throws TranslateException {
        HttpUrl base = HttpUrl.parse(myMemoryUrl);
        if (base == null) {
            throw new TranslateException("MyMemory 地址无效");
        }
        List<String> out = new ArrayList<>(chunk.size());
        for (String text : chunk) {
            if (text.length() > 480) {
                throw new TranslateException("MyMemory 文本过长");
            }
            try {
                HttpUrl url = base.newBuilder()
                        .addQueryParameter("q", text)
                        .addQueryParameter("langpair", "en|zh-CN")
                        .build();
                Request request = new Request.Builder()
                        .url(url)
                        .header("User-Agent", USER_AGENT)
                        .get()
                        .build();
                try (Response response = httpFallback.newCall(request).execute()) {
                    String raw = readBody(response);
                    if (!response.isSuccessful()) {
                        throw new TranslateException("MyMemory 返回 HTTP " + response.code());
                    }
                    JSONObject json = new JSONObject(raw);
                    Object status = json.opt("responseStatus");
                    if (status != null && !"200".equals(String.valueOf(status))) {
                        throw new TranslateException("MyMemory 响应状态异常");
                    }
                    if (json.optBoolean("quotaFinished", false)) {
                        throw new TranslateException("MyMemory 今日免费额度已用完");
                    }
                    JSONObject data = json.optJSONObject("responseData");
                    String translated = data == null ? null : data.optString("translatedText", null);
                    if (translated == null || translated.trim().isEmpty()) {
                        throw new TranslateException("MyMemory 返回为空");
                    }
                    String upper = translated.toUpperCase(Locale.ROOT);
                    if (upper.contains("MYMEMORY WARNING") || upper.contains("USAGE LIMIT")) {
                        throw new TranslateException("MyMemory 今日免费额度已用完");
                    }
                    out.add(Html.fromHtml(translated, Html.FROM_HTML_MODE_LEGACY).toString());
                }
            } catch (TranslateException e) {
                throw e;
            } catch (Throwable t) {
                throw new TranslateException("MyMemory 连接失败");
            }
        }
        return out;
    }

    private List<String> callGoogle(List<String> chunk) throws TranslateException {
        HttpUrl base = HttpUrl.parse(googleUrl);
        if (base == null) {
            throw new TranslateException("Google 翻译地址无效");
        }
        List<String> out = new ArrayList<>(chunk.size());
        for (String text : chunk) {
            if (text.length() > 1800) {
                throw new TranslateException("Google 文本过长");
            }
            try {
                HttpUrl url = base.newBuilder()
                        .addQueryParameter("client", "gtx")
                        .addQueryParameter("sl", "en")
                        .addQueryParameter("tl", "zh-CN")
                        .addQueryParameter("dt", "t")
                        .addQueryParameter("q", text)
                        .build();
                Request request = new Request.Builder()
                        .url(url)
                        .header("User-Agent", USER_AGENT)
                        .get()
                        .build();
                try (Response response = httpFallback.newCall(request).execute()) {
                    String raw = readBody(response);
                    if (!response.isSuccessful()) {
                        throw new TranslateException("Google 翻译返回 HTTP " + response.code());
                    }
                    Object parsed = new JSONTokener(raw).nextValue();
                    if (!(parsed instanceof JSONArray)) {
                        throw new TranslateException("Google 翻译返回格式异常");
                    }
                    JSONArray sentences = ((JSONArray) parsed).optJSONArray(0);
                    if (sentences == null) {
                        throw new TranslateException("Google 翻译返回为空");
                    }
                    StringBuilder sb = new StringBuilder();
                    for (int i = 0; i < sentences.length(); i++) {
                        JSONArray segment = sentences.optJSONArray(i);
                        if (segment != null && !segment.isNull(0)) {
                            sb.append(segment.optString(0, ""));
                        }
                    }
                    if (sb.length() == 0) {
                        throw new TranslateException("Google 翻译返回为空");
                    }
                    out.add(sb.toString());
                }
            } catch (TranslateException e) {
                throw e;
            } catch (Throwable t) {
                throw new TranslateException("Google 翻译连接失败");
            }
        }
        return out;
    }

    private static String readBody(Response response) throws Exception {
        ResponseBody body = response.body();
        return body == null ? "" : body.string();
    }

    // ---------------------------------------------------------------------------------------------
    // Filtering, glossary & post-processing
    // ---------------------------------------------------------------------------------------------

    static boolean needsTranslation(String core) {
        if (core == null || core.isEmpty()) {
            return false;
        }
        boolean latin = false;
        for (int i = 0; i < core.length(); i++) {
            char ch = core.charAt(i);
            if ((ch >= 'A' && ch <= 'Z') || (ch >= 'a' && ch <= 'z')) {
                latin = true;
            }
            // Already contains CJK (Chinese / Japanese / Korean): leave it untouched.
            if ((ch >= '\u3400' && ch <= '\u9fff') || (ch >= '\u3040' && ch <= '\u30ff')
                    || (ch >= '\uac00' && ch <= '\ud7af')) {
                return false;
            }
        }
        return latin;
    }

    static String lookupGlossary(String core) {
        if (core == null) {
            return null;
        }
        return GLOSSARY.get(core.trim().toLowerCase(Locale.ROOT));
    }

    static String postProcess(String raw) {
        if (raw == null) {
            return "";
        }
        String s = raw.trim();
        if ("设定".equals(s)) {
            return "设置";
        }
        return s.replace("存储库", "仓库");
    }

    private static final Map<String, String> GLOSSARY = buildGlossary();

    private static Map<String, String> buildGlossary() {
        Map<String, String> m = new HashMap<>();
        // GitHub navigation and common actions — aligned with GitHub's own Chinese wording.
        String[][] pairs = {
                {"code", "代码"}, {"issues", "议题"}, {"issue", "议题"},
                {"pull requests", "拉取请求"}, {"pull request", "拉取请求"},
                {"actions", "操作"}, {"projects", "项目"},
                {"wiki", "Wiki"}, {"security", "安全"}, {"insights", "洞察"},
                {"settings", "设置"}, {"repositories", "仓库"}, {"repository", "仓库"},
                {"explore", "探索"}, {"trending", "趋势"}, {"marketplace", "应用市场"},
                {"notifications", "通知"}, {"sign in", "登录"}, {"sign up", "注册"},
                {"sign out", "退出登录"}, {"log in", "登录"}, {"log out", "退出登录"},
                {"watch", "关注"}, {"unwatch", "取消关注"}, {"watching", "关注中"},
                {"star", "星标"}, {"starred", "已加星标"}, {"unstar", "取消星标"},
                {"stars", "星标"}, {"fork", "派生"}, {"forks", "派生"},
                {"sponsor", "赞助"}, {"sponsors", "赞助者"},
                {"follow", "关注"}, {"unfollow", "取消关注"}, {"following", "关注中"},
                {"followers", "关注者"}, {"watchers", "关注者"},
                {"new", "新建"}, {"new repository", "新建仓库"}, {"create repository", "创建仓库"},
                {"public", "公开"}, {"private", "私有"}, {"archive", "归档"},
                {"archived", "已归档"}, {"template", "模板"}, {"templates", "模板"},
                {"branches", "分支"}, {"branch", "分支"}, {"tags", "标签"}, {"tag", "标签"},
                {"releases", "发行版"}, {"release", "发行版"},
                {"packages", "软件包"}, {"package", "软件包"},
                {"contributors", "贡献者"}, {"contributor", "贡献者"},
                {"commits", "提交"}, {"commit", "提交"}, {"latest commit", "最新提交"},
                {"history", "历史记录"}, {"go to file", "转到文件"}, {"add file", "添加文件"},
                {"create new file", "新建文件"}, {"upload files", "上传文件"},
                {"upload file", "上传文件"}, {"find file", "查找文件"},
                {"download zip", "下载 ZIP"}, {"clone", "克隆"},
                {"codespaces", "Codespaces"}, {"codespace", "Codespaces"},
                {"dependabot", "Dependabot"}, {"copilot", "Copilot"},
                {"discussions", "讨论"}, {"discussion", "讨论"}, {"gist", "Gist"}, {"gists", "Gist"},
                {"search", "搜索"}, {"overview", "概览"}, {"activity", "动态"},
                {"about", "关于"}, {"readme", "说明"}, {"license", "许可证"},
                {"mit license", "MIT 许可证"}, {"pinned", "置顶"},
                {"contribution activity", "贡献动态"}, {"open", "开启"}, {"closed", "已关闭"},
                {"merged", "已合并"}, {"draft", "草稿"}, {"labels", "标签"},
                {"milestones", "里程碑"}, {"assignees", "负责人"}, {"reviewers", "审核者"},
                {"review", "审核"}, {"comment", "评论"}, {"write", "编写"}, {"preview", "预览"},
                {"cancel", "取消"}, {"save", "保存"}, {"delete", "删除"}, {"edit", "编辑"},
                {"copy", "复制"}, {"download", "下载"}, {"more", "更多"},
                {"loading", "加载中"}, {"load more", "加载更多"}, {"show more", "显示更多"},
                {"next", "下一步"}, {"previous", "上一步"}, {"back", "返回"},
                {"submit", "提交"}, {"create", "创建"}, {"update", "更新"},
                {"remove", "移除"}, {"rename", "重命名"}, {"close", "关闭"},
                {"reopen", "重新打开"}, {"new issue", "新建议题"}, {"create issue", "创建议题"},
                {"compare", "比较"}, {"merge", "合并"},
                {"squash and merge", "压缩并合并"}, {"rebase and merge", "变基并合并"},
                {"create pull request", "创建拉取请求"}, {"files changed", "文件变更"},
                {"conversation", "对话"}, {"checks", "检查"},
                {"no description provided", "未提供描述"},
                {"no releases published", "暂无已发布的版本"},
                {"no packages published", "暂无已发布的软件包"},
                {"no contributors", "暂无贡献者"}, {"languages", "语言"},
                {"deployments", "部署"}, {"environments", "环境"}, {"network", "网络"},
                {"community", "社区"}, {"support", "支持"}, {"docs", "文档"},
                {"documentation", "文档"}, {"pricing", "定价"}, {"features", "功能"},
                {"enterprise", "企业"}, {"blog", "博客"}, {"feedback", "反馈"},
                {"terms", "条款"}, {"privacy", "隐私"}, {"contact github support", "联系 GitHub 支持"},
                {"open in github", "在 GitHub 打开"}, {"view on github", "在 GitHub 查看"}
        };
        for (String[] pair : pairs) {
            m.put(pair[0], pair[1]);
        }
        return Collections.unmodifiableMap(m);
    }

    // ---------------------------------------------------------------------------------------------
    // Cache (LRU in memory + trimmed SharedPreferences snapshot)
    // ---------------------------------------------------------------------------------------------

    private static boolean cacheable(String key) {
        return key != null && !key.isEmpty() && key.length() <= MAX_CACHE_KEY_CHARS
                && key.indexOf('\n') < 0 && key.indexOf('\r') < 0;
    }

    private void ensureCacheLoadedLocked() {
        if (cacheLoaded) {
            return;
        }
        cacheLoaded = true;
        if (cachePrefs == null) {
            return;
        }
        try {
            Map<String, ?> all = cachePrefs.getAll();
            if (all == null) {
                return;
            }
            for (Map.Entry<String, ?> entry : all.entrySet()) {
                Object value = entry.getValue();
                if (entry.getKey() != null && value instanceof String && cacheable(entry.getKey())) {
                    memoryCache.put(entry.getKey(), (String) value);
                }
            }
            while (memoryCache.size() > MAX_MEMORY_CACHE) {
                Iterator<Map.Entry<String, String>> it = memoryCache.entrySet().iterator();
                if (!it.hasNext()) {
                    break;
                }
                it.next();
                it.remove();
            }
        } catch (Throwable ignored) {
        }
    }

    private String cacheGet(String key) {
        if (!cacheable(key)) {
            return null;
        }
        synchronized (cacheLock) {
            ensureCacheLoadedLocked();
            return memoryCache.get(key);
        }
    }

    private void cachePut(String key, String value) {
        if (!cacheable(key) || value == null || value.isEmpty()) {
            return;
        }
        synchronized (cacheLock) {
            ensureCacheLoadedLocked();
            memoryCache.put(key, value);
            cacheDirty = true;
            while (memoryCache.size() > MAX_MEMORY_CACHE) {
                Iterator<Map.Entry<String, String>> it = memoryCache.entrySet().iterator();
                if (!it.hasNext()) {
                    break;
                }
                it.next();
                it.remove();
            }
        }
    }

    private void flushCache() {
        if (cachePrefs == null) {
            return;
        }
        synchronized (cacheLock) {
            ensureCacheLoadedLocked();
            if (!cacheDirty) {
                return;
            }
            cacheDirty = false;
            try {
                // Trim to a compact snapshot so SharedPreferences stays small on disk.
                if (memoryCache.size() > 650) {
                    Iterator<Map.Entry<String, String>> it = memoryCache.entrySet().iterator();
                    while (it.hasNext() && memoryCache.size() > PERSIST_TRIM_TO) {
                        it.next();
                        it.remove();
                    }
                }
                SharedPreferences.Editor editor = cachePrefs.edit().clear();
                int written = 0;
                int limit = memoryCache.size();
                for (Map.Entry<String, String> entry : memoryCache.entrySet()) {
                    if (written >= limit || written >= 650) {
                        break;
                    }
                    if (cacheable(entry.getKey()) && entry.getValue() != null) {
                        editor.putString(entry.getKey(), entry.getValue());
                        written++;
                    }
                }
                editor.apply();
            } catch (Throwable ignored) {
            }
        }
    }

    /** Visible for diagnostics/tests: number of cached translations currently held in memory. */
    int memoryCacheSize() {
        synchronized (cacheLock) {
            ensureCacheLoadedLocked();
            return memoryCache.size();
        }
    }
}
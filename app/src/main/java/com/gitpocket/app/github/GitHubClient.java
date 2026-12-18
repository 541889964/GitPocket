package com.gitpocket.app.github;

import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/**
 * Minimal GitHub REST API client for account login and repository management.
 * Uses Personal Access Tokens (classic or fine-grained) and never persists anything itself.
 */
public final class GitHubClient {
    public static final String CREATE_TOKEN_URL =
            "https://github.com/settings/tokens/new?scopes=repo,read:user,delete_repo&description=GitPocket";
    public static final String FINE_GRAINED_TOKEN_URL =
            "https://github.com/settings/personal-access-tokens/new";
    private static final String API_BASE = "https://api.github.com";
    private static final MediaType JSON = MediaType.get("application/json; charset=utf-8");
    private static final MediaType EMPTY = MediaType.get("application/json; charset=utf-8");
    private static final OkHttpClient HTTP = new OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .callTimeout(75, TimeUnit.SECONDS)
            .followSslRedirects(false)
            .retryOnConnectionFailure(true)
            .build();

    public static final class User {
        public String login = "";
        public String name = "";
        public String avatarUrl = "";

        public String displayName() {
            return name == null || name.trim().isEmpty() ? login : name.trim();
        }
    }

    public static final class Repo {
        public long id;
        public String name = "";
        public String fullName = "";
        public String ownerLogin = "";
        public String description = "";
        public String defaultBranch = "main";
        public String language = "";
        public String htmlUrl = "";
        public String updatedAt = "";
        public boolean privateRepo = false;
        public int stars = 0;
        public int forks = 0;
        public int openIssues = 0;

        public String owner() {
            if (ownerLogin != null && !ownerLogin.isEmpty()) {
                return ownerLogin;
            }
            int slash = fullName == null ? -1 : fullName.indexOf('/');
            if (slash > 0) {
                return fullName.substring(0, slash);
            }
            return "";
        }

        public String repoName() {
            if (name != null && !name.isEmpty()) {
                return name;
            }
            int slash = fullName == null ? -1 : fullName.indexOf('/');
            return slash >= 0 ? fullName.substring(slash + 1) : fullName;
        }
    }

    public static final class RepoContent {
        public String name = "";
        public String path = "";
        public String sha = "";
        public String type = "file";
        public long size = 0;

        public boolean isDir() {
            return "dir".equals(type);
        }
    }

    public static final class GitHubException extends IOException {
        public final int status;
        public final String apiMessage;

        public GitHubException(int status, String message, String apiMessage) {
            super(message);
            this.status = status;
            this.apiMessage = apiMessage == null ? "" : apiMessage;
        }

        public boolean isUnauthorized() {
            return status == 401;
        }
    }

    private static final class ApiResponse {
        final int code;
        final String body;

        ApiResponse(int code, String body) {
            this.code = code;
            this.body = body;
        }
    }

    private final String token;

    public GitHubClient(String token) {
        this.token = token == null ? "" : token.trim();
    }

    public static OkHttpClient httpClient() {
        return HTTP;
    }

    public User getUser() throws IOException {
        ApiResponse resp = request("GET", url("/user"), null);
        return parseUser(resp.body);
    }

    public List<Repo> listOwnedRepos() throws IOException {
        Map<String, Repo> merged = new LinkedHashMap<>();
        for (int page = 1; page <= 3; page++) {
            HttpUrl u = HttpUrl.parse(API_BASE + "/user/repos").newBuilder()
                    .addQueryParameter("affiliation", "owner")
                    .addQueryParameter("visibility", "all")
                    .addQueryParameter("sort", "updated")
                    .addQueryParameter("per_page", "100")
                    .addQueryParameter("page", String.valueOf(page))
                    .build();
            ApiResponse resp = request("GET", u, null);
            List<Repo> batch = parseRepos(resp.body);
            for (Repo repo : batch) {
                merged.put(repo.fullName, repo);
            }
            if (batch.size() < 100) {
                break;
            }
        }
        return new ArrayList<>(merged.values());
    }

    public Repo createRepo(String name, String description, boolean privateRepo) throws IOException {
        try {
            JSONObject body = new JSONObject();
            body.put("name", name);
            body.put("description", description == null ? "" : description);
            body.put("private", privateRepo);
            body.put("auto_init", true);
            ApiResponse resp = request("POST", url("/user/repos"), body.toString());
            return parseRepo(resp.body);
        } catch (GitHubException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException("创建仓库失败：" + e.getMessage(), e);
        }
    }

    public Repo getRepo(String owner, String repo) throws IOException {
        ApiResponse resp = request("GET", repoUrl(owner, repo), null);
        return parseRepo(resp.body);
    }

    public List<RepoContent> listContents(String owner, String repo, String path, String branch) throws IOException {
        HttpUrl.Builder builder = contentsUrl(owner, repo, path).newBuilder();
        if (branch != null && !branch.isEmpty()) {
            builder.addQueryParameter("ref", branch);
        }
        try {
            ApiResponse resp = request("GET", builder.build(), null);
            return parseContents(resp.body);
        } catch (GitHubException e) {
            if (e.status == 404 && e.apiMessage.toLowerCase(Locale.ROOT).contains("empty")) {
                return new ArrayList<>();
            }
            throw e;
        }
    }

    public void uploadFile(String owner, String repo, String path, byte[] bytes, String message,
                           String branch, String shaOrNull) throws IOException {
        if (path == null || path.trim().isEmpty()) {
            throw new IOException("文件路径不能为空");
        }
        if (bytes == null) {
            throw new IOException("文件内容为空");
        }
        try {
            JSONObject body = new JSONObject();
            body.put("message", message == null || message.isEmpty() ? "Upload " + path + " via GitPocket" : message);
            body.put("content", Base64.encodeToString(bytes, Base64.NO_WRAP));
            if (branch != null && !branch.isEmpty()) {
                body.put("branch", branch);
            }
            if (shaOrNull != null && !shaOrNull.isEmpty()) {
                body.put("sha", shaOrNull);
            }
            requestWithLockRetry("PUT", contentsUrl(owner, repo, path), body.toString());
        } catch (GitHubException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException("保存文件失败：" + e.getMessage(), e);
        }
    }

    public void deleteFile(String owner, String repo, String path, String sha, String branch, String message)
            throws IOException {
        try {
            JSONObject body = new JSONObject();
            body.put("message", message == null || message.isEmpty()
                    ? "Delete " + path + " via GitPocket" : message);
            body.put("sha", sha == null ? "" : sha);
            if (branch != null && !branch.isEmpty()) {
                body.put("branch", branch);
            }
            requestWithLockRetry("DELETE", contentsUrl(owner, repo, path), body.toString());
        } catch (GitHubException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException("删除文件失败：" + e.getMessage(), e);
        }
    }

    public Repo updateRepoPrivacy(String owner, String repo, boolean privateRepo) throws IOException {
        // GitHub applies visibility changes asynchronously; a quick second toggle can return
        // 422 "A previous visibility change is still in progress". Retry briefly instead of
        // surfacing that transient state to the user.
        for (int attempt = 0; attempt < 3; attempt++) {
            try {
                JSONObject body = new JSONObject();
                body.put("private", privateRepo);
                ApiResponse resp = requestWithLockRetry("PATCH", repoUrl(owner, repo), body.toString());
                Repo updated = parseRepo(resp.body);
                if (updated.privateRepo == privateRepo) {
                    return updated;
                }
                // The PATCH response can still echo the old visibility while GitHub applies
                // the change asynchronously; poll briefly so callers get the settled state.
                return awaitVisibility(owner, repo, privateRepo, updated);
            } catch (GitHubException e) {
                boolean inProgress = e.status == 422 && e.apiMessage != null
                        && e.apiMessage.toLowerCase(Locale.ROOT).contains("visibility change is still in progress");
                if (inProgress && attempt < 2) {
                    try {
                        Thread.sleep(2200L);
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        throw e;
                    }
                    continue;
                }
                throw e;
            } catch (Exception e) {
                throw new IOException("更新仓库失败：" + e.getMessage(), e);
            }
        }
        throw new IOException("更新仓库失败，请稍后重试");
    }

    private Repo awaitVisibility(String owner, String repo, boolean targetPrivate, Repo fallback) {
        Repo latest = fallback;
        for (int poll = 0; poll < 20; poll++) {
            try {
                Thread.sleep(500L);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return latest;
            }
            try {
                Repo fresh = getRepo(owner, repo);
                latest = fresh;
                if (fresh.privateRepo == targetPrivate) {
                    return fresh;
                }
            } catch (IOException ignored) {
                // GitHub keeps the repository locked while applying the visibility change;
                // keep polling until it settles or we run out of attempts.
            }
        }
        return latest;
    }

    public void deleteRepo(String owner, String repo) throws IOException {
        try {
            requestWithLockRetry("DELETE", repoUrl(owner, repo), null);
        } catch (GitHubException e) {
            if ((e.status == 403 || e.status == 404) && !isLockedError(e)) {
                throw new GitHubException(e.status,
                        "删除仓库需要 Token 具备 delete_repo 权限（重新创建 Token 时勾选），或前往 GitHub 网页删除",
                        e.apiMessage);
            }
            throw e;
        }
    }

    private static boolean isLockedError(GitHubException e) {
        return e != null && e.status == 403 && e.apiMessage != null
                && e.apiMessage.toLowerCase(Locale.ROOT).contains("repository has been locked");
    }

    /**
     * GitHub locks a repository for a few seconds while a visibility change is being applied.
     * Writes during that window fail with 403 "Repository has been locked."; retry briefly here
     * (we are always on a background thread) so callers do not see this transient state.
     */
    private ApiResponse requestWithLockRetry(String method, HttpUrl url, String jsonBody) throws IOException {
        for (int attempt = 0; attempt < 10; attempt++) {
            try {
                return request(method, url, jsonBody);
            } catch (GitHubException e) {
                if (isLockedError(e) && attempt < 9) {
                    try {
                        Thread.sleep(1500L);
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        throw e;
                    }
                    continue;
                }
                throw e;
            }
        }
        throw new IOException("仓库暂时被 GitHub 锁定，请稍后重试");
    }

    private HttpUrl url(String path) throws IOException {
        HttpUrl base = HttpUrl.parse(API_BASE + path);
        if (base == null) {
            throw new IOException("无效的 API 地址");
        }
        return base;
    }

    private HttpUrl repoUrl(String owner, String repo) throws IOException {
        return url("/repos/" + encodeSegment(owner) + "/" + encodeSegment(repo));
    }

    private HttpUrl contentsUrl(String owner, String repo, String path) throws IOException {
        HttpUrl.Builder b = HttpUrl.parse(API_BASE + "/repos").newBuilder()
                .addPathSegment(owner)
                .addPathSegment(repo)
                .addPathSegment("contents");
        if (path != null && !path.isEmpty()) {
            b.addPathSegments(path);
        }
        return b.build();
    }

    private static String encodeSegment(String value) {
        if (value == null) {
            return "";
        }
        return HttpUrl.parse("https://x.invalid/").newBuilder()
                .addPathSegment(value).build().encodedPath().substring(1);
    }

    private ApiResponse request(String method, HttpUrl url, String jsonBody) throws IOException {
        Request.Builder builder = new Request.Builder()
                .url(url)
                .header("Authorization", "Bearer " + token)
                .header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2022-11-28")
                .header("User-Agent", "GitPocket/1.0 (Android)");
        RequestBody requestBody = jsonBody == null ? null : RequestBody.create(jsonBody, JSON);
        if ("GET".equals(method)) {
            builder.get();
        } else if ("DELETE".equals(method) && requestBody == null) {
            builder.delete();
        } else {
            builder.method(method, requestBody == null ? RequestBody.create(new byte[0], EMPTY) : requestBody);
        }
        try (Response response = HTTP.newCall(builder.build()).execute()) {
            String text = response.body() == null ? "" : response.body().string();
            if (!response.isSuccessful()) {
                throw toError(response, text);
            }
            return new ApiResponse(response.code(), text);
        } catch (GitHubException e) {
            throw e;
        } catch (IOException e) {
            throw new IOException("网络请求失败，请检查网络后重试", e);
        } catch (RuntimeException e) {
            throw new IOException("请求异常：" + e.getMessage(), e);
        }
    }

    private static GitHubException toError(Response response, String body) {
        int code = response.code();
        String apiMessage = "";
        String detail = "";
        try {
            JSONObject obj = new JSONObject(body);
            apiMessage = obj.optString("message", "");
            JSONArray errors = obj.optJSONArray("errors");
            if (errors != null && errors.length() > 0) {
                JSONObject first = errors.optJSONObject(0);
                if (first != null) {
                    detail = first.optString("message", "");
                    if (detail.isEmpty()) {
                        detail = first.optString("field", first.optString("code", ""));
                    }
                }
            }
        } catch (Exception ignored) {
        }
        String lower = apiMessage.toLowerCase(Locale.ROOT);
        String friendly;
        if (code == 401) {
            friendly = "登录已失效或 Token 无效，请重新登录";
        } else if (code == 403) {
            String remaining = response.header("x-ratelimit-remaining");
            if ("0".equals(remaining) || lower.contains("rate limit")) {
                friendly = "GitHub API 请求次数已达上限，请稍后再试";
            } else if (lower.contains("repository has been locked")) {
                friendly = "GitHub 正在处理该仓库的可见性变更，请稍等几秒后重试";
            } else if (lower.contains("delete_repo")) {
                friendly = "Token 缺少 delete_repo 权限，请重新生成 Token 时勾选 delete_repo";
            } else {
                friendly = "权限不足：" + (apiMessage.isEmpty() ? "请确认 Token 拥有 repo 权限" : apiMessage);
            }
        } else if (code == 404) {
            if (lower.contains("empty")) {
                friendly = "仓库尚未初始化（空仓库），请先在 GitHub 网页端创建 README";
            } else {
                friendly = "未找到对应的仓库或文件" + (apiMessage.isEmpty() ? "" : "：" + apiMessage);
            }
        } else if (code == 422) {
            if (lower.contains("visibility change is still in progress")) {
                friendly = "GitHub 正在处理上一次可见性切换，请稍等几秒后重试";
            } else {
                String m = !detail.isEmpty() ? detail : apiMessage;
                friendly = "提交的内容无效：" + (m.isEmpty() ? "请检查名称或文件" : m);
            }
        } else if (code == 409) {
            friendly = "仓库状态冲突：" + (apiMessage.isEmpty() ? "请刷新后重试" : apiMessage);
        } else {
            friendly = "GitHub 请求失败（HTTP " + code + "）" + (apiMessage.isEmpty() ? "" : "：" + apiMessage);
        }
        return new GitHubException(code, friendly, apiMessage);
    }

    // ---------------------------------------------------------------------------------------------
    // JSON parsing (package-visible for unit tests)
    // ---------------------------------------------------------------------------------------------

    public static User parseUser(String json) throws IOException {
        try {
            JSONObject obj = new JSONObject(json);
            User user = new User();
            user.login = str(obj, "login");
            user.name = str(obj, "name");
            user.avatarUrl = str(obj, "avatar_url");
            if (user.login.isEmpty()) {
                throw new IOException("GitHub 返回的用户信息不完整");
            }
            return user;
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException("解析用户信息失败", e);
        }
    }

    public static Repo parseRepo(String json) throws IOException {
        try {
            return parseRepoObject(new JSONObject(json));
        } catch (Exception e) {
            throw new IOException("解析仓库信息失败", e);
        }
    }

    public static List<Repo> parseRepos(String json) throws IOException {
        List<Repo> list = new ArrayList<>();
        try {
            JSONArray array = new JSONArray(json);
            for (int i = 0; i < array.length(); i++) {
                JSONObject obj = array.optJSONObject(i);
                if (obj != null) {
                    list.add(parseRepoObject(obj));
                }
            }
        } catch (Exception e) {
            throw new IOException("解析仓库列表失败", e);
        }
        return list;
    }

    public static List<RepoContent> parseContents(String json) throws IOException {
        List<RepoContent> list = new ArrayList<>();
        String trimmed = json == null ? "" : json.trim();
        if (trimmed.isEmpty()) {
            return list;
        }
        try {
            if (trimmed.startsWith("[")) {
                JSONArray array = new JSONArray(trimmed);
                for (int i = 0; i < array.length(); i++) {
                    JSONObject obj = array.optJSONObject(i);
                    if (obj != null) {
                        list.add(parseContentObject(obj));
                    }
                }
            } else if (trimmed.startsWith("{")) {
                list.add(parseContentObject(new JSONObject(trimmed)));
            }
        } catch (Exception e) {
            throw new IOException("解析文件列表失败", e);
        }
        return list;
    }

    private static Repo parseRepoObject(JSONObject obj) {
        Repo repo = new Repo();
        repo.id = obj.optLong("id", 0);
        repo.name = str(obj, "name");
        repo.fullName = str(obj, "full_name");
        JSONObject owner = obj.optJSONObject("owner");
        repo.ownerLogin = owner != null ? str(owner, "login") : "";
        if (repo.ownerLogin.isEmpty() && repo.fullName.contains("/")) {
            repo.ownerLogin = repo.fullName.substring(0, repo.fullName.indexOf('/'));
        }
        if (repo.name.isEmpty() && repo.fullName.contains("/")) {
            repo.name = repo.fullName.substring(repo.fullName.indexOf('/') + 1);
        }
        repo.description = str(obj, "description");
        String branch = str(obj, "default_branch");
        repo.defaultBranch = branch.isEmpty() ? "main" : branch;
        repo.language = str(obj, "language");
        repo.htmlUrl = str(obj, "html_url");
        repo.updatedAt = str(obj, "updated_at");
        repo.privateRepo = obj.optBoolean("private", false);
        repo.stars = obj.optInt("stargazers_count", 0);
        repo.forks = obj.optInt("forks", obj.optInt("forks_count", 0));
        repo.openIssues = obj.optInt("open_issues_count", 0);
        return repo;
    }

    private static RepoContent parseContentObject(JSONObject obj) {
        RepoContent content = new RepoContent();
        content.name = str(obj, "name");
        content.path = str(obj, "path");
        content.sha = str(obj, "sha");
        content.type = str(obj, "type");
        if (content.type.isEmpty()) {
            content.type = "file";
        }
        content.size = obj.optLong("size", 0);
        return content;
    }

    private static String str(JSONObject obj, String key) {
        if (obj == null || obj.isNull(key)) {
            return "";
        }
        String value = obj.optString(key, "");
        return value == null ? "" : value;
    }

    // ---------------------------------------------------------------------------------------------
    // Web URLs
    // ---------------------------------------------------------------------------------------------

    public static String repoWebUrl(Repo repo) {
        if (repo == null) {
            return "https://github.com/";
        }
        if (repo.htmlUrl != null && repo.htmlUrl.startsWith("https://")) {
            return repo.htmlUrl;
        }
        HttpUrl url = HttpUrl.parse("https://github.com").newBuilder()
                .addPathSegment(repo.owner())
                .addPathSegment(repo.repoName())
                .build();
        return url.toString();
    }

    public static String fileWebUrl(Repo repo, String path, String branch) {
        if (repo == null) {
            return "https://github.com/";
        }
        String safeBranch = branch == null || branch.isEmpty() ? repo.defaultBranch : branch;
        HttpUrl.Builder builder = HttpUrl.parse("https://github.com").newBuilder()
                .addPathSegment(repo.owner())
                .addPathSegment(repo.repoName())
                .addPathSegment("blob");
        if (safeBranch != null && !safeBranch.isEmpty()) {
            builder.addPathSegments(safeBranch);
        }
        if (path != null && !path.isEmpty()) {
            builder.addPathSegments(path);
        }
        return builder.build().toString();
    }
}
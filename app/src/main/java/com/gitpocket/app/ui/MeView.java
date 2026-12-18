package com.gitpocket.app.ui;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Outline;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.OpenableColumns;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;

import com.gitpocket.app.R;
import com.gitpocket.app.core.NetworkUtils;
import com.gitpocket.app.core.ThemeColors;
import com.gitpocket.app.core.Ui;
import com.gitpocket.app.github.AuthStore;
import com.gitpocket.app.github.GitHubClient;
import com.gitpocket.app.ui.widgets.GlassCardView;
import com.gitpocket.app.ui.widgets.GradientPillButton;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import okhttp3.Request;
import okhttp3.Response;

/**
 * "仓库" tab: GitHub account login (Personal Access Token, encrypted at rest) and
 * repository management — list, create, browse files, upload/new/delete files,
 * toggle visibility and delete repositories.
 */
public class MeView extends ScrollView {
    public interface Host {
        void openUrl(String url);
        void pickRepoFiles();
    }

    private static final long REFRESH_INTERVAL_MS = 45_000L;
    private static final int MAX_UPLOAD_BYTES = 20 * 1024 * 1024;

    private final Host host;
    private final LinearLayout content;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "gitpocket-github");
        t.setDaemon(true);
        return t;
    });

    private String tokenCache;
    private GitHubClient.User user;
    private List<GitHubClient.Repo> repos = new ArrayList<>();
    private String repoQuery = "";
    private int repoLimit = 30;
    private boolean loadingRepos = false;
    private String listError = null;
    private long lastLoadedAt = 0L;
    private String loginNotice = null;
    private int listGeneration = 0;

    private GitHubClient.Repo currentRepo = null;
    private String currentPath = "";
    private List<GitHubClient.RepoContent> contents = new ArrayList<>();
    private boolean loadingContents = false;
    private String contentsError = null;
    private int contentsGeneration = 0;

    private boolean busy = false;
    private String busyStatus = null;

    private LinearLayout repoListContainer;
    private EditText repoSearchInput;
    private ImageView avatarView;
    private TextView avatarFallback;
    private String avatarUrlShown = "";

    private Bitmap avatarBitmap;
    private String avatarLoadedUrl = "";

    public MeView(Context context, Host host) {
        super(context);
        this.host = host;
        setFillViewport(true);
        setClipToPadding(false);
        setVerticalScrollBarEnabled(false);
        setOverScrollMode(OVER_SCROLL_NEVER);
        content = Ui.column(context);
        content.setClipChildren(false);
        addView(content, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        rebuild();
    }

    public void setInsets(int top, int bottom) {
        int h = Ui.dp(getContext(), 18);
        content.setPadding(h, top + Ui.dp(getContext(), 18), h, bottom + Ui.dp(getContext(), 118));
    }

    public void onShown() {
        Context c = getContext();
        if (c == null || content == null) {
            return;
        }
        if (!AuthStore.hasSession(c)) {
            if (user != null || tokenCache != null || currentRepo != null) {
                resetLocalSession();
            }
            rebuild();
            return;
        }
        if (user == null) {
            user = userFromStore(c);
        }
        if (currentRepo != null) {
            // Refresh the detail view if it has never loaded or is stale.
            if (contents.isEmpty() && !loadingContents && contentsError == null && !busy) {
                startLoadContents(true);
            } else {
                rebuild();
            }
            return;
        }
        long now = SystemClock.elapsedRealtime();
        if (!loadingRepos && (lastLoadedAt == 0L || now - lastLoadedAt > REFRESH_INTERVAL_MS)) {
            startLoadRepos(true);
        } else {
            rebuild();
        }
    }

    /** @return true if we consumed back (detail → list). */
    public boolean handleBack() {
        if (currentRepo != null) {
            closeRepo();
            return true;
        }
        return false;
    }

    public void onRepoFilesPicked(List<Uri> uris) {
        Context c = getContext();
        if (c == null || uris == null || uris.isEmpty() || currentRepo == null) {
            return;
        }
        if (busy) {
            NetworkUtils.toast(c, "正在处理上一个操作，请稍候");
            return;
        }
        if (!AuthStore.hasSession(c)) {
            handleSessionLost("请重新登录");
            return;
        }
        GitHubClient.Repo repo = currentRepo;
        String dir = currentPath;
        List<UploadItem> items = new ArrayList<>();
        final Map<String, String> overwriteShas = new java.util.HashMap<>();
        List<String> conflicts = new ArrayList<>();
        for (Uri uri : uris) {
            String name = resolveFileName(c, uri);
            GitHubClient.RepoContent existing = findEntry(name);
            if (existing != null && existing.isDir()) {
                showMessageDialog("无法上传", "当前目录已存在同名文件夹「" + name + "」，请更换文件名或进入该文件夹上传。");
                return;
            }
            if (existing != null) {
                conflicts.add(name);
                overwriteShas.put(name, existing.sha);
            }
            items.add(new UploadItem(uri, name));
        }
        if (items.isEmpty()) {
            return;
        }
        if (!conflicts.isEmpty()) {
            String list = TextUtils.join("、", conflicts);
            new MaterialAlertDialogBuilder(c)
                    .setTitle("覆盖同名文件？")
                    .setMessage("以下文件已存在，上传后会创建新的提交并覆盖原内容：\n" + list)
                    .setNegativeButton("取消", null)
                    .setPositiveButton("覆盖上传", (d, w) -> startUpload(items, repo, dir, overwriteShas))
                    .show();
        } else {
            startUpload(items, repo, dir, overwriteShas);
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Rendering
    // ---------------------------------------------------------------------------------------------

    private void rebuild() {
        Context c = getContext();
        if (c == null || content == null) {
            return;
        }
        ThemeColors tc = ThemeColors.get(c);
        repoListContainer = null;
        repoSearchInput = null;
        avatarView = null;
        avatarFallback = null;
        content.removeAllViews();

        LinearLayout header = Ui.row(c);
        LinearLayout titleCol = Ui.column(c);
        TextView title = Ui.bold(c, "我的仓库", 28f, tc.textPrimary);
        titleCol.addView(title);
        String subtitle;
        if (!AuthStore.hasSession(c)) {
            subtitle = "登录 GitHub，管理自己的仓库与文件";
        } else if (currentRepo != null) {
            subtitle = currentRepo.fullName + (currentRepo.privateRepo ? " · 私有" : " · 公开");
        } else {
            String login = user == null ? AuthStore.getLogin(c) : user.login;
            subtitle = "@" + login + " · 管理仓库与上传文件";
        }
        TextView sub = Ui.text(c, subtitle, 12f, tc.textSecondary, false);
        sub.setSingleLine(true);
        sub.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        subLp.topMargin = Ui.dp(c, 5);
        titleCol.addView(sub, subLp);
        header.addView(titleCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        content.addView(header, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        if (!AuthStore.hasSession(c)) {
            buildLoggedOut(c, tc);
            return;
        }
        if (user == null) {
            user = userFromStore(c);
        }
        if (currentRepo != null) {
            buildRepoDetail(c, tc);
        } else {
            buildRepoList(c, tc);
        }
    }

    private void buildLoggedOut(Context c, ThemeColors tc) {
        if (loginNotice != null && !loginNotice.isEmpty()) {
            TextView notice = Ui.text(c, loginNotice, 12f, tc.warning, true);
            notice.setPadding(Ui.dp(c, 14), Ui.dp(c, 11), Ui.dp(c, 14), Ui.dp(c, 11));
            notice.setBackground(Ui.round(tc.warningSoft, Ui.dpF(c, 16), 0, 0));
            LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            nlp.topMargin = Ui.dp(c, 16);
            content.addView(notice, nlp);
        }

        GlassCardView card = new GlassCardView(c);
        card.setStrong(true);
        card.setCornerRadiusDp(26);
        card.setPadding(Ui.dp(c, 20), Ui.dp(c, 20), Ui.dp(c, 20), Ui.dp(c, 20));
        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cardLp.topMargin = Ui.dp(c, 18);
        content.addView(card, cardLp);

        FrameLayout badge = new FrameLayout(c);
        TextView icon = Ui.text(c, "GH", 17f, tc.accent, true);
        icon.setGravity(Gravity.CENTER);
        icon.setBackground(Ui.round(tc.accentSoft, Ui.dpF(c, 16), 0, 0));
        badge.addView(icon, new FrameLayout.LayoutParams(Ui.dp(c, 52), Ui.dp(c, 52)));
        card.addView(badge);

        TextView title = Ui.bold(c, "登录 GitHub", 20f, tc.textPrimary);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.topMargin = Ui.dp(c, 14);
        card.addView(title, tlp);

        TextView desc = Ui.text(c, "登录后可直接查看并管理自己的仓库：新建仓库、上传文件、在线新建或删除文件，以及调整仓库可见性。", 12.5f, tc.textSecondary, false);
        desc.setLineSpacing(Ui.dpF(c, 3), 1.0f);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dlp.topMargin = Ui.dp(c, 8);
        card.addView(desc, dlp);

        LinearLayout bullets = Ui.column(c);
        addFeatureLine(bullets, c, tc, "新建 / 浏览自己的仓库");
        addFeatureLine(bullets, c, tc, "上传、新建、删除仓库文件");
        addFeatureLine(bullets, c, tc, "切换公开 / 私有，删除仓库");
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.topMargin = Ui.dp(c, 12);
        card.addView(bullets, blp);

        GradientPillButton loginBtn = new GradientPillButton(c);
        loginBtn.setText("使用 Token 登录");
        loginBtn.setOnClickListener(v -> showLoginSheet());
        LinearLayout.LayoutParams loginLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        loginLp.topMargin = Ui.dp(c, 16);
        card.addView(loginBtn, loginLp);

        LinearLayout links = Ui.row(c);
        links.setGravity(Gravity.CENTER_VERTICAL);
        TextView createToken = Ui.text(c, "去 GitHub 创建 Token", 12.5f, tc.accent, true);
        createToken.setPadding(Ui.dp(c, 8), Ui.dp(c, 8), Ui.dp(c, 8), Ui.dp(c, 8));
        createToken.setClickable(true);
        createToken.setOnClickListener(v -> openExternal(c, GitHubClient.CREATE_TOKEN_URL));
        links.addView(createToken);
        View dot = new View(c);
        dot.setBackgroundColor(tc.textTertiary);
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(Ui.dp(c, 3), Ui.dp(c, 3));
        dotLp.leftMargin = Ui.dp(c, 2);
        dotLp.rightMargin = Ui.dp(c, 2);
        links.addView(dot, dotLp);
        TextView fineGrained = Ui.text(c, "细粒度 Token", 12.5f, tc.textSecondary, false);
        fineGrained.setPadding(Ui.dp(c, 8), Ui.dp(c, 8), Ui.dp(c, 8), Ui.dp(c, 8));
        fineGrained.setClickable(true);
        fineGrained.setOnClickListener(v -> openExternal(c, GitHubClient.FINE_GRAINED_TOKEN_URL));
        links.addView(fineGrained);
        LinearLayout.LayoutParams linksLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        linksLp.topMargin = Ui.dp(c, 4);
        card.addView(links, linksLp);

        TextView note = Ui.text(c, "GitHub 不再支持账号密码登录 API。Token 使用 Android Keystore 加密后仅保存在本机，不会上传到任何服务器。创建 Classic Token 时请保持 repo、read:user 勾选；需要删除仓库再勾选 delete_repo。", 10.5f, tc.textTertiary, false);
        note.setLineSpacing(Ui.dpF(c, 2), 1.0f);
        LinearLayout.LayoutParams noteLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        noteLp.topMargin = Ui.dp(c, 12);
        content.addView(note, noteLp);
    }

    private void addFeatureLine(LinearLayout parent, Context c, ThemeColors tc, String text) {
        LinearLayout row = Ui.row(c);
        row.setGravity(Gravity.CENTER_VERTICAL);
        ImageView check = Ui.icon(c, R.drawable.ic_check, 15, tc.accent);
        row.addView(check);
        TextView tv = Ui.text(c, text, 12f, tc.textSecondary, false);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = Ui.dp(c, 8);
        row.addView(tv, lp);
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rowLp.topMargin = Ui.dp(c, 6);
        parent.addView(row, rowLp);
    }

    private void buildRepoList(Context c, ThemeColors tc) {
        // Account card
        GlassCardView account = new GlassCardView(c);
        account.setCornerRadiusDp(22);
        account.setOrientation(LinearLayout.HORIZONTAL);
        account.setGravity(Gravity.CENTER_VERTICAL);
        account.setPadding(Ui.dp(c, 14), Ui.dp(c, 13), Ui.dp(c, 12), Ui.dp(c, 13));
        LinearLayout.LayoutParams accLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        accLp.topMargin = Ui.dp(c, 16);
        content.addView(account, accLp);

        String login = user == null ? AuthStore.getLogin(c) : user.login;
        String display = user == null ? login : user.displayName();
        String avatarUrl = user == null ? AuthStore.getAvatarUrl(c) : user.avatarUrl;

        FrameLayout avatarBox = new FrameLayout(c);
        avatarFallback = Ui.text(c, initialOf(display), 18f, android.graphics.Color.WHITE, true);
        avatarFallback.setGravity(Gravity.CENTER);
        avatarFallback.setBackground(Ui.badgeGradient(tc, login, Ui.dpF(c, 12)));
        avatarBox.addView(avatarFallback, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        avatarView = new ImageView(c);
        avatarView.setScaleType(ImageView.ScaleType.CENTER_CROP);
        avatarView.setVisibility(View.GONE);
        avatarView.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setOval(0, 0, view.getWidth(), view.getHeight());
            }
        });
        avatarView.setClipToOutline(true);
        avatarBox.addView(avatarView, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        account.addView(avatarBox, new LinearLayout.LayoutParams(Ui.dp(c, 48), Ui.dp(c, 48)));
        avatarUrlShown = avatarUrl == null ? "" : avatarUrl;
        if (avatarBitmap != null && avatarUrlShown.equals(avatarLoadedUrl)) {
            avatarView.setImageBitmap(avatarBitmap);
            avatarView.setVisibility(View.VISIBLE);
            avatarFallback.setVisibility(View.GONE);
        }

        LinearLayout col = Ui.column(c);
        TextView tvName = Ui.bold(c, display, 15f, tc.textPrimary);
        tvName.setSingleLine(true);
        tvName.setEllipsize(TextUtils.TruncateAt.END);
        col.addView(tvName);
        TextView tvLogin = Ui.text(c, "@" + login, 11.5f, tc.textSecondary, false);
        LinearLayout.LayoutParams loginLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        loginLp.topMargin = Ui.dp(c, 2);
        col.addView(tvLogin, loginLp);
        TextView tvSafe = Ui.text(c, "Token 已加密保存在本机", 10f, tc.textTertiary, false);
        LinearLayout.LayoutParams safeLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        safeLp.topMargin = Ui.dp(c, 2);
        col.addView(tvSafe, safeLp);
        LinearLayout.LayoutParams colLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        colLp.leftMargin = Ui.dp(c, 11);
        account.addView(col, colLp);

        TextView logout = Ui.text(c, "退出", 11.5f, tc.danger, true);
        logout.setGravity(Gravity.CENTER);
        logout.setPadding(Ui.dp(c, 11), Ui.dp(c, 7), Ui.dp(c, 11), Ui.dp(c, 7));
        logout.setBackground(Ui.rippleRound(tc.dangerSoft, Ui.dpF(c, 15), 0, 0, Ui.alpha(tc.danger, 0.18f)));
        logout.setClickable(true);
        logout.setFocusable(true);
        logout.setOnClickListener(v -> confirmLogout());
        account.addView(logout);

        if (!avatarUrlShown.isEmpty() && !avatarUrlShown.equals(avatarLoadedUrl)) {
            loadAvatar(avatarUrlShown);
        }

        // Action row
        LinearLayout actions = Ui.row(c);
        GradientPillButton newRepo = new GradientPillButton(c);
        newRepo.setText("＋ 新建仓库");
        newRepo.setOnClickListener(v -> showCreateRepoDialog());
        actions.addView(newRepo, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        GradientPillButton refresh = new GradientPillButton(c);
        refresh.setPrimary(false);
        refresh.setText("刷新");
        refresh.setOnClickListener(v -> {
            if (loadingRepos) {
                NetworkUtils.toast(c, "正在刷新仓库列表");
            } else {
                startLoadRepos(true);
            }
        });
        LinearLayout.LayoutParams refreshLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        refreshLp.leftMargin = Ui.dp(c, 10);
        actions.addView(refresh, refreshLp);
        LinearLayout.LayoutParams actionsLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        actionsLp.topMargin = Ui.dp(c, 14);
        content.addView(actions, actionsLp);

        // Search
        LinearLayout searchBox = Ui.row(c);
        searchBox.setGravity(Gravity.CENTER_VERTICAL);
        searchBox.setPadding(Ui.dp(c, 13), 0, Ui.dp(c, 13), 0);
        searchBox.setBackground(Ui.round(tc.dark ? 0xCC19243A : 0xCCFFFFFF, Ui.dpF(c, 22),
                Ui.dp(c, 1), tc.glassStroke));
        LinearLayout.LayoutParams searchLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(c, 44));
        searchLp.topMargin = Ui.dp(c, 12);
        content.addView(searchBox, searchLp);
        searchBox.addView(Ui.icon(c, R.drawable.ic_search, 17, tc.textSecondary));
        repoSearchInput = new EditText(c);
        repoSearchInput.setBackground(null);
        repoSearchInput.setHint("搜索我的仓库");
        repoSearchInput.setHintTextColor(tc.textTertiary);
        repoSearchInput.setTextColor(tc.textPrimary);
        repoSearchInput.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        repoSearchInput.setSingleLine(true);
        repoSearchInput.setInputType(InputType.TYPE_CLASS_TEXT);
        repoSearchInput.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH | android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        repoSearchInput.setPadding(Ui.dp(c, 9), 0, Ui.dp(c, 6), 0);
        repoSearchInput.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        if (!repoQuery.isEmpty()) {
            repoSearchInput.setText(repoQuery);
            repoSearchInput.setSelection(repoSearchInput.getText().length());
        }
        repoSearchInput.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
                    || actionId == android.view.inputmethod.EditorInfo.IME_ACTION_DONE) {
                if (c instanceof Activity) {
                    NetworkUtils.hideKeyboard((Activity) c);
                }
                repoSearchInput.clearFocus();
                return true;
            }
            return false;
        });
        repoSearchInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                repoQuery = s == null ? "" : s.toString().trim().toLowerCase(Locale.ROOT);
                repoLimit = 30;
                renderRepoRows();
            }
        });
        searchBox.addView(repoSearchInput, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));

        repoListContainer = Ui.column(c);
        repoListContainer.setClipChildren(false);
        LinearLayout.LayoutParams listLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        listLp.topMargin = Ui.dp(c, 12);
        content.addView(repoListContainer, listLp);
        renderRepoRows();
    }

    private void renderRepoRows() {
        Context c = getContext();
        LinearLayout container = repoListContainer;
        if (c == null || container == null) {
            return;
        }
        ThemeColors tc = ThemeColors.get(c);
        container.removeAllViews();

        if (loadingRepos && repos.isEmpty()) {
            container.addView(buildStatusCard(c, tc, true, "正在加载仓库…", null));
            return;
        }
        if (listError != null && repos.isEmpty()) {
            container.addView(buildStatusCard(c, tc, false, "加载失败：" + listError, "重试"));
            return;
        }

        List<GitHubClient.Repo> filtered = filteredRepos();
        LinearLayout countRow = Ui.row(c);
        countRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView count = Ui.text(c, "共 " + filtered.size() + " 个仓库", 11.5f, tc.textSecondary, true);
        countRow.addView(count, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (loadingRepos) {
            TextView refreshing = Ui.text(c, "刷新中…", 10.5f, tc.textTertiary, false);
            countRow.addView(refreshing);
        }
        LinearLayout.LayoutParams countLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        countLp.topMargin = Ui.dp(c, 2);
        countLp.bottomMargin = Ui.dp(c, 8);
        countRow.setPadding(Ui.dp(c, 4), 0, Ui.dp(c, 4), 0);
        container.addView(countRow, countLp);

        if (listError != null) {
            TextView warn = Ui.text(c, "刷新失败，显示的是上次结果：" + listError, 10.5f, tc.warning, false);
            warn.setPadding(Ui.dp(c, 10), Ui.dp(c, 7), Ui.dp(c, 10), Ui.dp(c, 7));
            warn.setBackground(Ui.round(tc.warningSoft, Ui.dpF(c, 12), 0, 0));
            LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            wlp.bottomMargin = Ui.dp(c, 8);
            container.addView(warn, wlp);
        }

        if (filtered.isEmpty()) {
            GlassCardView empty = new GlassCardView(c);
            empty.setCornerRadiusDp(20);
            empty.setPadding(Ui.dp(c, 16), Ui.dp(c, 18), Ui.dp(c, 16), Ui.dp(c, 18));
            TextView tv = Ui.text(c, repoQuery.isEmpty() ? "还没有仓库，点击「新建仓库」开始" : "没有找到匹配的仓库", 12.5f, tc.textSecondary, false);
            tv.setGravity(Gravity.CENTER);
            empty.addView(tv);
            container.addView(empty, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            return;
        }

        int limit = Math.min(repoLimit, filtered.size());
        for (int i = 0; i < limit; i++) {
            View row = buildRepoRow(c, tc, filtered.get(i));
            LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i < limit - 1) {
                rowLp.bottomMargin = Ui.dp(c, 9);
            }
            container.addView(row, rowLp);
        }
        if (filtered.size() > limit) {
            TextView more = Ui.text(c, "显示更多（剩余 " + (filtered.size() - limit) + " 个）", 12.5f, tc.accent, true);
            more.setGravity(Gravity.CENTER);
            more.setPadding(Ui.dp(c, 12), Ui.dp(c, 12), Ui.dp(c, 12), Ui.dp(c, 12));
            more.setClickable(true);
            more.setFocusable(true);
            more.setOnClickListener(v -> {
                repoLimit += 30;
                renderRepoRows();
            });
            LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            mlp.topMargin = Ui.dp(c, 10);
            container.addView(more, mlp);
        }
    }

    private View buildStatusCard(Context c, ThemeColors tc, boolean loading, String message, String actionText) {
        GlassCardView card = new GlassCardView(c);
        card.setCornerRadiusDp(20);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(Ui.dp(c, 15), Ui.dp(c, 14), Ui.dp(c, 15), Ui.dp(c, 14));
        if (loading) {
            ProgressBar pb = new ProgressBar(c);
            pb.setIndeterminate(true);
            card.addView(pb, new LinearLayout.LayoutParams(Ui.dp(c, 22), Ui.dp(c, 22)));
        } else {
            ImageView warn = Ui.icon(c, R.drawable.ic_warning, 20, tc.warning);
            card.addView(warn);
        }
        TextView tv = Ui.text(c, message, 12.5f, tc.textSecondary, false);
        LinearLayout.LayoutParams tvLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tvLp.leftMargin = Ui.dp(c, 10);
        card.addView(tv, tvLp);
        if (actionText != null) {
            TextView action = Ui.text(c, actionText, 12f, tc.accent, true);
            action.setPadding(Ui.dp(c, 10), Ui.dp(c, 6), Ui.dp(c, 6), Ui.dp(c, 6));
            action.setClickable(true);
            action.setOnClickListener(v -> {
                if (currentRepo != null) {
                    startLoadContents(false);
                } else {
                    startLoadRepos(true);
                }
            });
            card.addView(action);
        }
        return card;
    }

    private List<GitHubClient.Repo> filteredRepos() {
        if (repoQuery.isEmpty()) {
            return new ArrayList<>(repos);
        }
        List<GitHubClient.Repo> result = new ArrayList<>();
        for (GitHubClient.Repo repo : repos) {
            String haystack = (repo.fullName + " " + repo.description + " " + repo.language).toLowerCase(Locale.ROOT);
            if (haystack.contains(repoQuery)) {
                result.add(repo);
            }
        }
        return result;
    }

    private View buildRepoRow(Context c, ThemeColors tc, GitHubClient.Repo repo) {
        GlassCardView card = new GlassCardView(c);
        card.setCornerRadiusDp(18);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setClickable(true);
        card.setFocusable(true);
        card.setForeground(Ui.rippleMask(Ui.dpF(c, 18), Ui.alpha(tc.accent, 0.08f)));
        card.setPadding(Ui.dp(c, 12), Ui.dp(c, 11), Ui.dp(c, 10), Ui.dp(c, 11));
        Ui.pressScale(card);

        TextView badge = Ui.text(c, initialOf(repo.repoName()), 16f, android.graphics.Color.WHITE, true);
        badge.setGravity(Gravity.CENTER);
        badge.setBackground(Ui.badgeGradient(tc, repo.fullName, Ui.dpF(c, 12)));
        card.addView(badge, new LinearLayout.LayoutParams(Ui.dp(c, 38), Ui.dp(c, 38)));

        LinearLayout col = Ui.column(c);
        LinearLayout top = Ui.row(c);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView name = Ui.bold(c, repo.repoName(), 14.5f, tc.textPrimary);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        top.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        top.addView(makePrivacyPill(c, tc, repo.privateRepo));
        col.addView(top);

        if (repo.description != null && !repo.description.isEmpty()) {
            TextView desc = Ui.text(c, repo.description, 11.5f, tc.textSecondary, false);
            desc.setSingleLine(true);
            desc.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            dlp.topMargin = Ui.dp(c, 3);
            col.addView(desc, dlp);
        }
        StringBuilder meta = new StringBuilder();
        if (repo.language != null && !repo.language.isEmpty()) {
            meta.append(repo.language).append(" · ");
        }
        String date = repo.updatedAt.length() >= 10 ? repo.updatedAt.substring(0, 10) : repo.updatedAt;
        if (!date.isEmpty()) {
            meta.append("更新于 ").append(date);
        }
        meta.append(" · ★ ").append(repo.stars);
        if (repo.privateRepo) {
            meta.append(" · 私有");
        }
        TextView metaTv = Ui.text(c, meta.toString(), 10.5f, tc.textTertiary, false);
        metaTv.setSingleLine(true);
        metaTv.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mlp.topMargin = Ui.dp(c, 4);
        col.addView(metaTv, mlp);
        LinearLayout.LayoutParams colLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        colLp.leftMargin = Ui.dp(c, 11);
        card.addView(col, colLp);

        ImageView chevron = Ui.icon(c, R.drawable.ic_chevron_right, 18, tc.textTertiary);
        LinearLayout.LayoutParams chLp = new LinearLayout.LayoutParams(Ui.dp(c, 18), Ui.dp(c, 18));
        chLp.leftMargin = Ui.dp(c, 4);
        card.addView(chevron, chLp);

        card.setOnClickListener(v -> openRepo(repo));
        return card;
    }

    private TextView makePrivacyPill(Context c, ThemeColors tc, boolean privateRepo) {
        TextView pill = Ui.text(c, privateRepo ? "私有" : "公开", 9.5f, privateRepo ? tc.warning : tc.success, true);
        pill.setPadding(Ui.dp(c, 7), Ui.dp(c, 2), Ui.dp(c, 7), Ui.dp(c, 2));
        pill.setBackground(Ui.round(privateRepo ? tc.warningSoft : tc.successSoft, Ui.dpF(c, 10), 0, 0));
        return pill;
    }

    // ---------------------------------------------------------------------------------------------
    // Repository detail
    // ---------------------------------------------------------------------------------------------

    private void buildRepoDetail(Context c, ThemeColors tc) {
        GitHubClient.Repo repo = currentRepo;
        if (repo == null) {
            return;
        }
        LinearLayout backRow = Ui.row(c);
        backRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView back = Ui.text(c, "‹ 返回仓库", 13f, tc.accent, true);
        back.setPadding(Ui.dp(c, 6), Ui.dp(c, 8), Ui.dp(c, 10), Ui.dp(c, 8));
        back.setClickable(true);
        back.setFocusable(true);
        back.setOnClickListener(v -> closeRepo());
        backRow.addView(back, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        ImageView refresh = Ui.iconButton(c, R.drawable.ic_refresh, 34, 18, tc.textSecondary,
                Ui.alpha(tc.accent, 0.12f), "刷新仓库");
        refresh.setOnClickListener(v -> {
            if (!busy) {
                startLoadContents(true);
            }
        });
        backRow.addView(refresh);
        LinearLayout.LayoutParams brLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        brLp.topMargin = Ui.dp(c, 8);
        content.addView(backRow, brLp);

        GlassCardView hero = new GlassCardView(c);
        hero.setStrong(true);
        hero.setCornerRadiusDp(24);
        hero.setPadding(Ui.dp(c, 16), Ui.dp(c, 16), Ui.dp(c, 16), Ui.dp(c, 16));
        LinearLayout.LayoutParams heroLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        heroLp.topMargin = Ui.dp(c, 4);
        content.addView(hero, heroLp);

        LinearLayout titleRow = Ui.row(c);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView name = Ui.bold(c, repo.fullName, 17f, tc.textPrimary);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        titleRow.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout.LayoutParams ppLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ppLp.leftMargin = Ui.dp(c, 8);
        titleRow.addView(makePrivacyPill(c, tc, repo.privateRepo), ppLp);
        hero.addView(titleRow);

        if (repo.description != null && !repo.description.isEmpty()) {
            TextView desc = Ui.text(c, repo.description, 12f, tc.textSecondary, false);
            desc.setLineSpacing(Ui.dpF(c, 2), 1.0f);
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            dlp.topMargin = Ui.dp(c, 6);
            hero.addView(desc, dlp);
        }
        String date = repo.updatedAt.length() >= 10 ? repo.updatedAt.substring(0, 10) : repo.updatedAt;
        StringBuilder meta = new StringBuilder();
        meta.append("★ ").append(repo.stars).append(" · Fork ").append(repo.forks);
        meta.append(" · 分支 ").append(repo.defaultBranch);
        if (!date.isEmpty()) {
            meta.append(" · 更新 ").append(date);
        }
        TextView metaTv = Ui.text(c, meta.toString(), 10.5f, tc.textTertiary, false);
        metaTv.setSingleLine(true);
        metaTv.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mlp.topMargin = Ui.dp(c, 9);
        hero.addView(metaTv, mlp);

        // Actions
        LinearLayout actions = Ui.row(c);
        GradientPillButton upload = new GradientPillButton(c);
        upload.setPrimary(true);
        boolean fileOpsReady = !busy && !loadingContents;
        upload.setText(busy ? "处理中…" : loadingContents ? "读取文件中…" : "上传文件");
        upload.setEnabled(fileOpsReady);
        upload.setOnClickListener(v -> {
            if (fileOpsReady && currentRepo != null) {
                host.pickRepoFiles();
            }
        });
        actions.addView(upload, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        GradientPillButton newFile = new GradientPillButton(c);
        newFile.setPrimary(false);
        newFile.setText("新建文件");
        newFile.setEnabled(fileOpsReady);
        LinearLayout.LayoutParams nfLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        nfLp.leftMargin = Ui.dp(c, 8);
        newFile.setOnClickListener(v -> {
            if (!busy) {
                showNewFileDialog();
            }
        });
        actions.addView(newFile, nfLp);

        GradientPillButton more = new GradientPillButton(c);
        more.setPrimary(false);
        more.setText("更多");
        more.setEnabled(!busy);
        LinearLayout.LayoutParams moreLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.78f);
        moreLp.leftMargin = Ui.dp(c, 8);
        more.setOnClickListener(v -> {
            if (!busy) {
                showRepoMenu();
            }
        });
        actions.addView(more, moreLp);
        LinearLayout.LayoutParams actionsLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        actionsLp.topMargin = Ui.dp(c, 12);
        content.addView(actions, actionsLp);

        if (busyStatus != null && !busyStatus.isEmpty()) {
            LinearLayout statusRow = Ui.row(c);
            statusRow.setGravity(Gravity.CENTER_VERTICAL);
            statusRow.setPadding(Ui.dp(c, 12), Ui.dp(c, 10), Ui.dp(c, 12), Ui.dp(c, 10));
            statusRow.setBackground(Ui.round(tc.accentSoft, Ui.dpF(c, 14), 0, 0));
            ProgressBar pb = new ProgressBar(c);
            pb.setIndeterminate(true);
            statusRow.addView(pb, new LinearLayout.LayoutParams(Ui.dp(c, 16), Ui.dp(c, 16)));
            TextView st = Ui.text(c, busyStatus, 12f, tc.accent, true);
            LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            stLp.leftMargin = Ui.dp(c, 9);
            statusRow.addView(st, stLp);
            LinearLayout.LayoutParams srLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            srLp.topMargin = Ui.dp(c, 10);
            content.addView(statusRow, srLp);
        }

        // File section header + path
        LinearLayout section = Ui.row(c);
        section.setGravity(Gravity.CENTER_VERTICAL);
        TextView sectionTitle = Ui.bold(c, "文件", 16f, tc.textPrimary);
        section.addView(sectionTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (!currentPath.isEmpty()) {
            TextView up = Ui.text(c, "← 返回上级", 12f, tc.accent, true);
            up.setPadding(Ui.dp(c, 10), Ui.dp(c, 6), Ui.dp(c, 6), Ui.dp(c, 6));
            up.setClickable(true);
            up.setFocusable(true);
            up.setOnClickListener(v -> goUpDirectory());
            section.addView(up);
        }
        LinearLayout.LayoutParams secLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        secLp.topMargin = Ui.dp(c, 18);
        content.addView(section, secLp);

        TextView pathTv = Ui.text(c, currentPath.isEmpty() ? "根目录" : "/" + currentPath, 11.5f, tc.textTertiary, false);
        pathTv.setSingleLine(true);
        pathTv.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        LinearLayout.LayoutParams pathLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pathLp.topMargin = Ui.dp(c, 4);
        pathLp.bottomMargin = Ui.dp(c, 10);
        content.addView(pathTv, pathLp);

        if (loadingContents && contents.isEmpty()) {
            content.addView(buildStatusCard(c, tc, true, "正在读取文件…", null));
            return;
        }
        if (contentsError != null) {
            content.addView(buildStatusCard(c, tc, false, "读取失败：" + contentsError, "重试"));
            return;
        }
        if (contents.isEmpty()) {
            GlassCardView empty = new GlassCardView(c);
            empty.setCornerRadiusDp(20);
            empty.setPadding(Ui.dp(c, 16), Ui.dp(c, 18), Ui.dp(c, 16), Ui.dp(c, 18));
            TextView tv = Ui.text(c, "这个目录还没有文件，点击上方「上传文件」或「新建文件」添加。", 12.5f, tc.textSecondary, false);
            tv.setGravity(Gravity.CENTER);
            tv.setLineSpacing(Ui.dpF(c, 2), 1.0f);
            empty.addView(tv);
            TextView hint = Ui.text(c, "提示：如果是网页端创建的空白仓库，请先在 GitHub 网页创建 README 后再上传。", 10.5f, tc.textTertiary, false);
            hint.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            hlp.topMargin = Ui.dp(c, 8);
            empty.addView(hint, hlp);
            content.addView(empty, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            return;
        }

        List<GitHubClient.RepoContent> sorted = new ArrayList<>(contents);
        Collections.sort(sorted, new Comparator<GitHubClient.RepoContent>() {
            @Override
            public int compare(GitHubClient.RepoContent a, GitHubClient.RepoContent b) {
                if (a.isDir() != b.isDir()) {
                    return a.isDir() ? -1 : 1;
                }
                return a.name.compareToIgnoreCase(b.name);
            }
        });

        GlassCardView listCard = new GlassCardView(c);
        listCard.setCornerRadiusDp(20);
        listCard.setPadding(Ui.dp(c, 4), Ui.dp(c, 4), Ui.dp(c, 4), Ui.dp(c, 4));
        content.addView(listCard, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        for (int i = 0; i < sorted.size(); i++) {
            final GitHubClient.RepoContent entry = sorted.get(i);
            if (i > 0) {
                View divider = new View(c);
                divider.setBackgroundColor(tc.divider);
                LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, Ui.dp(c, 1)));
                dlp.leftMargin = Ui.dp(c, 42);
                listCard.addView(divider, dlp);
            }
            listCard.addView(buildFileRow(c, tc, entry));
        }
    }

    private View buildFileRow(Context c, ThemeColors tc, GitHubClient.RepoContent entry) {
        LinearLayout row = Ui.row(c);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(Ui.dp(c, 10), Ui.dp(c, 11), Ui.dp(c, 8), Ui.dp(c, 11));
        row.setClickable(true);
        row.setFocusable(true);
        row.setForeground(Ui.rippleMask(Ui.dpF(c, 16), Ui.alpha(tc.accent, 0.08f)));
        Ui.pressScale(row);

        ImageView icon = Ui.icon(c, entry.isDir() ? R.drawable.ic_folder : R.drawable.ic_file, 21,
                entry.isDir() ? tc.accent : tc.textSecondary);
        row.addView(icon, new LinearLayout.LayoutParams(Ui.dp(c, 22), Ui.dp(c, 22)));

        TextView name = Ui.text(c, entry.name, 13.5f, tc.textPrimary, true);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        LinearLayout.LayoutParams nameLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        nameLp.leftMargin = Ui.dp(c, 10);
        row.addView(name, nameLp);

        if (entry.isDir()) {
            TextView meta = Ui.text(c, "文件夹", 10.5f, tc.textTertiary, false);
            row.addView(meta);
            ImageView chevron = Ui.icon(c, R.drawable.ic_chevron_right, 16, tc.textTertiary);
            LinearLayout.LayoutParams chLp = new LinearLayout.LayoutParams(Ui.dp(c, 16), Ui.dp(c, 16));
            chLp.leftMargin = Ui.dp(c, 4);
            row.addView(chevron, chLp);
            row.setOnClickListener(v -> enterDirectory(entry.name));
        } else {
            TextView meta = Ui.text(c, formatSize(entry.size), 10.5f, tc.textTertiary, false);
            row.addView(meta);
            ImageView del = Ui.iconButton(c, R.drawable.ic_delete, 30, 16, tc.textTertiary,
                    Ui.alpha(tc.danger, 0.14f), "删除 " + entry.name);
            LinearLayout.LayoutParams delLp = new LinearLayout.LayoutParams(Ui.dp(c, 30), Ui.dp(c, 30));
            delLp.leftMargin = Ui.dp(c, 6);
            del.setOnClickListener(v -> {
                if (busy) {
                    NetworkUtils.toast(c, "正在处理上一个操作，请稍候");
                } else {
                    confirmDeleteFile(entry);
                }
            });
            row.addView(del, delLp);
            row.setOnClickListener(v -> {
                if (currentRepo != null) {
                    host.openUrl(GitHubClient.fileWebUrl(currentRepo, entry.path, currentRepo.defaultBranch));
                }
            });
        }
        return row;
    }

    // ---------------------------------------------------------------------------------------------
    // Actions: load, login, create, upload, delete
    // ---------------------------------------------------------------------------------------------

    private void startLoadRepos(boolean announceLoading) {
        Context c = getContext();
        if (c == null || loadingRepos) {
            return;
        }
        loadingRepos = true;
        listError = null;
        final int gen = ++listGeneration;
        rebuild();
        io.execute(() -> {
            String token = ensureToken();
            if (token == null) {
                mainHandler.post(() -> {
                    if (gen == listGeneration) {
                        handleSessionLost("登录已失效，请重新登录");
                    }
                });
                return;
            }
            try {
                GitHubClient client = new GitHubClient(token);
                GitHubClient.User freshUser = client.getUser();
                List<GitHubClient.Repo> fresh = client.listOwnedRepos();
                mainHandler.post(() -> {
                    Context ctx = getContext();
                    if (gen != listGeneration || ctx == null) {
                        return;
                    }
                    user = freshUser;
                    AuthStore.updateProfile(ctx, freshUser);
                    repos = fresh;
                    loadingRepos = false;
                    listError = null;
                    lastLoadedAt = SystemClock.elapsedRealtime();
                    rebuild();
                });
            } catch (GitHubClient.GitHubException e) {
                mainHandler.post(() -> {
                    if (gen != listGeneration) {
                        return;
                    }
                    if (e.isUnauthorized()) {
                        handleSessionLost("登录已失效，请重新登录");
                        return;
                    }
                    loadingRepos = false;
                    listError = friendlyError(e);
                    rebuild();
                });
            } catch (Throwable t) {
                mainHandler.post(() -> {
                    if (gen != listGeneration) {
                        return;
                    }
                    loadingRepos = false;
                    listError = friendlyError(t);
                    rebuild();
                });
            }
        });
    }

    private void openRepo(GitHubClient.Repo repo) {
        currentRepo = repo;
        currentPath = "";
        contents = new ArrayList<>();
        contentsError = null;
        loadingContents = false;
        busy = false;
        busyStatus = null;
        rebuild();
        scrollTo(0, 0);
        startLoadContents(true);
    }

    private void closeRepo() {
        contentsGeneration++;
        currentRepo = null;
        currentPath = "";
        contents = new ArrayList<>();
        contentsError = null;
        loadingContents = false;
        busy = false;
        busyStatus = null;
        lastLoadedAt = 0L;
        rebuild();
        scrollTo(0, 0);
        startLoadRepos(false);
    }

    private void enterDirectory(String name) {
        if (busy) {
            return;
        }
        currentPath = currentPath.isEmpty() ? name : currentPath + "/" + name;
        contents = new ArrayList<>();
        contentsError = null;
        rebuild();
        scrollTo(0, 0);
        startLoadContents(false);
    }

    private void goUpDirectory() {
        if (busy) {
            return;
        }
        int idx = currentPath.lastIndexOf('/');
        currentPath = idx <= 0 ? "" : currentPath.substring(0, idx);
        contents = new ArrayList<>();
        contentsError = null;
        rebuild();
        scrollTo(0, 0);
        startLoadContents(false);
    }

    private void startLoadContents(boolean refreshRepoMeta) {
        final GitHubClient.Repo repo = currentRepo;
        if (repo == null) {
            return;
        }
        final String path = currentPath;
        final int gen = ++contentsGeneration;
        loadingContents = true;
        contentsError = null;
        rebuild();
        io.execute(() -> {
            String token = ensureToken();
            if (token == null) {
                mainHandler.post(() -> {
                    if (gen == contentsGeneration) {
                        handleSessionLost("登录已失效，请重新登录");
                    }
                });
                return;
            }
            try {
                GitHubClient client = new GitHubClient(token);
                GitHubClient.Repo fresh = refreshRepoMeta ? client.getRepo(repo.owner(), repo.repoName()) : repo;
                List<GitHubClient.RepoContent> list = client.listContents(
                        fresh.owner(), fresh.repoName(), path, fresh.defaultBranch);
                mainHandler.post(() -> {
                    if (gen != contentsGeneration || currentRepo == null) {
                        return;
                    }
                    currentRepo = fresh;
                    contents = list;
                    loadingContents = false;
                    contentsError = null;
                    lastLoadedAt = 0L;
                    rebuild();
                });
            } catch (GitHubClient.GitHubException e) {
                mainHandler.post(() -> {
                    if (gen != contentsGeneration) {
                        return;
                    }
                    if (e.isUnauthorized()) {
                        handleSessionLost("登录已失效，请重新登录");
                        return;
                    }
                    loadingContents = false;
                    contentsError = friendlyError(e);
                    rebuild();
                });
            } catch (Throwable t) {
                mainHandler.post(() -> {
                    if (gen != contentsGeneration) {
                        return;
                    }
                    loadingContents = false;
                    contentsError = friendlyError(t);
                    rebuild();
                });
            }
        });
    }

    private void showLoginSheet() {
        Context c = getContext();
        if (c == null) {
            return;
        }
        ThemeColors tc = ThemeColors.get(c);
        BottomSheetDialog dialog = new BottomSheetDialog(c);
        LinearLayout root = Ui.sheetRoot(c);
        root.setFocusableInTouchMode(true);

        TextView title = Ui.bold(c, "登录 GitHub", 19f, tc.textPrimary);
        root.addView(title);
        TextView intro = Ui.text(c, "使用 Personal Access Token 登录（无需在 GitPocket 输入账号密码）。点下方按钮去 GitHub 创建后复制回来即可。", 12f, tc.textSecondary, false);
        intro.setLineSpacing(Ui.dpF(c, 2), 1.0f);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ilp.topMargin = Ui.dp(c, 6);
        root.addView(intro, ilp);

        GradientPillButton createBtn = new GradientPillButton(c);
        createBtn.setPrimary(false);
        createBtn.setText("1. 去 GitHub 创建 Token（自动勾选权限）");
        createBtn.setOnClickListener(v -> openExternal(c, GitHubClient.CREATE_TOKEN_URL, () -> {
            try {
                dialog.dismiss();
            } catch (Throwable ignored) {
            }
        }));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.topMargin = Ui.dp(c, 12);
        root.addView(createBtn, clp);

        TextView fine = Ui.text(c, "如果你更习惯细粒度 Token，可点这里创建（需授予 Contents 读写与 Administration 权限）", 10.5f, tc.textTertiary, false);
        fine.setLineSpacing(Ui.dpF(c, 2), 1.0f);
        fine.setPadding(Ui.dp(c, 4), Ui.dp(c, 8), Ui.dp(c, 4), Ui.dp(c, 4));
        fine.setClickable(true);
        fine.setOnClickListener(v -> openExternal(c, GitHubClient.FINE_GRAINED_TOKEN_URL, () -> {
            try {
                dialog.dismiss();
            } catch (Throwable ignored) {
            }
        }));
        root.addView(fine);

        LinearLayout tokenRow = Ui.row(c);
        tokenRow.setGravity(Gravity.CENTER_VERTICAL);
        tokenRow.setPadding(Ui.dp(c, 12), 0, Ui.dp(c, 6), 0);
        tokenRow.setBackground(Ui.round(tc.dark ? 0xCC19243A : 0xCCFFFFFF, Ui.dpF(c, 16),
                Ui.dp(c, 1), tc.glassStroke));
        LinearLayout.LayoutParams trlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(c, 48));
        trlp.topMargin = Ui.dp(c, 8);
        root.addView(tokenRow, trlp);

        EditText etToken = new EditText(c);
        etToken.setBackground(null);
        etToken.setHint("2. 粘贴 Token（ghp_… 或 github_pat_…）");
        etToken.setHintTextColor(tc.textTertiary);
        etToken.setTextColor(tc.textPrimary);
        etToken.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        etToken.setSingleLine(true);
        etToken.setTypeface(android.graphics.Typeface.MONOSPACE);
        etToken.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        etToken.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        tokenRow.addView(etToken, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));

        TextView paste = Ui.text(c, "粘贴", 12f, tc.accent, true);
        paste.setPadding(Ui.dp(c, 10), Ui.dp(c, 8), Ui.dp(c, 10), Ui.dp(c, 8));
        paste.setClickable(true);
        paste.setFocusable(true);
        paste.setOnClickListener(v -> {
            try {
                ClipboardManager cm = (ClipboardManager) c.getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm != null && cm.hasPrimaryClip()) {
                    ClipData clip = cm.getPrimaryClip();
                    if (clip != null && clip.getItemCount() > 0) {
                        CharSequence seq = clip.getItemAt(0).coerceToText(c);
                        String pasted = seq == null ? "" : seq.toString().trim();
                        if (!pasted.isEmpty()) {
                            etToken.setText(pasted);
                            etToken.setSelection(pasted.length());
                        } else {
                            NetworkUtils.toast(c, "剪贴板为空");
                        }
                    }
                } else {
                    NetworkUtils.toast(c, "剪贴板为空");
                }
            } catch (Throwable t) {
                NetworkUtils.toast(c, "无法读取剪贴板，请手动粘贴");
            }
        });
        tokenRow.addView(paste);

        TextView tvError = Ui.text(c, "", 11.5f, tc.danger, false);
        tvError.setVisibility(View.GONE);
        LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        elp.topMargin = Ui.dp(c, 8);
        root.addView(tvError, elp);

        GradientPillButton submit = new GradientPillButton(c);
        submit.setText("验证并登录");
        root.addView(submit, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        // top margin for submit
        ViewGroup.MarginLayoutParams subLp = (ViewGroup.MarginLayoutParams) submit.getLayoutParams();
        if (subLp != null) {
            subLp.topMargin = Ui.dp(c, 14);
            submit.setLayoutParams(subLp);
        }

        TextView guide = Ui.text(c, "创建 Classic Token 时保持 repo、read:user 勾选；需要删除仓库再勾选 delete_repo。Token 会用 Android Keystore 加密保存在本机。", 10.5f, tc.textTertiary, false);
        guide.setLineSpacing(Ui.dpF(c, 2), 1.0f);
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        glp.topMargin = Ui.dp(c, 10);
        root.addView(guide, glp);

        submit.setOnClickListener(v -> {
            String token = etToken.getText().toString().trim();
            if (token.length() < 10) {
                tvError.setText("请粘贴有效的 GitHub Token（以 ghp_ 或 github_pat_ 开头）");
                tvError.setVisibility(View.VISIBLE);
                return;
            }
            tvError.setVisibility(View.GONE);
            submit.setEnabled(false);
            submit.setText("验证中…");
            final String useToken = token;
            io.execute(() -> {
                try {
                    GitHubClient client = new GitHubClient(useToken);
                    GitHubClient.User account = client.getUser();
                    AuthStore.saveSession(c, useToken, account);
                    mainHandler.post(() -> {
                        tokenCache = useToken;
                        user = account;
                        loginNotice = null;
                        repos = new ArrayList<>();
                        currentRepo = null;
                        lastLoadedAt = 0L;
                        try {
                            dialog.dismiss();
                        } catch (Throwable ignored) {
                        }
                        NetworkUtils.toast(c, "已登录 @" + account.login);
                        rebuild();
                        startLoadRepos(true);
                    });
                } catch (Throwable t) {
                    mainHandler.post(() -> {
                        submit.setEnabled(true);
                        submit.setText("验证并登录");
                        tvError.setText(friendlyError(t));
                        tvError.setVisibility(View.VISIBLE);
                    });
                }
            });
        });

        dialog.setContentView(root);
        dialog.show();
        Ui.styleSheet(dialog, true);
    }

    private void showCreateRepoDialog() {
        Context c = getContext();
        if (c == null) {
            return;
        }
        ThemeColors tc = ThemeColors.get(c);
        LinearLayout form = Ui.column(c);
        form.setPadding(Ui.dp(c, 22), Ui.dp(c, 8), Ui.dp(c, 22), Ui.dp(c, 4));

        EditText etName = makeInput(c, "仓库名称，如 my-notes", true);
        form.addView(etName);
        EditText etDesc = makeInput(c, "描述（可选）", true);
        LinearLayout.LayoutParams descLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        descLp.topMargin = Ui.dp(c, 10);
        form.addView(etDesc, descLp);

        LinearLayout privateRow = Ui.row(c);
        privateRow.setGravity(Gravity.CENTER_VERTICAL);
        privateRow.setPadding(Ui.dp(c, 12), Ui.dp(c, 9), Ui.dp(c, 12), Ui.dp(c, 9));
        privateRow.setBackground(Ui.round(tc.dark ? 0x9919243A : 0x99FFFFFF, Ui.dpF(c, 14), Ui.dp(c, 1), tc.glassStrokeSoft));
        TextView privateLabel = Ui.text(c, "私有仓库（仅自己可见）", 12.5f, tc.textPrimary, false);
        privateRow.addView(privateLabel, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        final boolean[] privateFlag = new boolean[]{false};
        com.gitpocket.app.ui.widgets.ToggleView toggle = new com.gitpocket.app.ui.widgets.ToggleView(c);
        toggle.setOnCheckedChanged(checked -> privateFlag[0] = checked);
        privateRow.addView(toggle);
        privateRow.setClickable(true);
        privateRow.setFocusable(true);
        privateRow.setForeground(Ui.rippleMask(Ui.dpF(c, 14), Ui.alpha(tc.accent, 0.08f)));
        privateRow.setOnClickListener(v -> toggle.setChecked(!toggle.isChecked(), true));
        LinearLayout.LayoutParams prLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        prLp.topMargin = Ui.dp(c, 10);
        form.addView(privateRow, prLp);

        TextView hint = Ui.text(c, "将自动生成 README 初始化仓库，创建后可直接上传文件。", 10.5f, tc.textTertiary, false);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hlp.topMargin = Ui.dp(c, 8);
        form.addView(hint, hlp);

        TextView tvError = Ui.text(c, "", 11.5f, tc.danger, false);
        tvError.setVisibility(View.GONE);
        LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        elp.topMargin = Ui.dp(c, 6);
        form.addView(tvError, elp);

        AlertDialog dialog = new MaterialAlertDialogBuilder(c)
                .setTitle("新建仓库")
                .setView(form)
                .setNegativeButton("取消", null)
                .setPositiveButton("创建", null)
                .create();
        dialog.setOnShowListener(d -> {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                String name = etName.getText().toString().trim();
                if (name.isEmpty()) {
                    tvError.setText("请输入仓库名称");
                    tvError.setVisibility(View.VISIBLE);
                    return;
                }
                if (!name.matches("[A-Za-z0-9._-]+")) {
                    tvError.setText("仓库名称只能包含字母、数字、点、下划线和连字符");
                    tvError.setVisibility(View.VISIBLE);
                    return;
                }
                String desc = etDesc.getText().toString().trim();
                boolean isPrivate = privateFlag[0];
                tvError.setVisibility(View.GONE);
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setText("创建中…");
                io.execute(() -> {
                    String token = ensureToken();
                    if (token == null) {
                        mainHandler.post(() -> {
                            try {
                                dialog.dismiss();
                            } catch (Throwable ignored) {
                            }
                            handleSessionLost("登录已失效，请重新登录");
                        });
                        return;
                    }
                    try {
                        GitHubClient.Repo created = new GitHubClient(token).createRepo(name, desc, isPrivate);
                        mainHandler.post(() -> {
                            try {
                                dialog.dismiss();
                            } catch (Throwable ignored) {
                            }
                            NetworkUtils.toast(c, "已创建仓库 " + created.fullName);
                            repos.add(0, created);
                            lastLoadedAt = 0L;
                            listError = null;
                            openRepo(created);
                        });
                    } catch (Throwable t) {
                        mainHandler.post(() -> {
                            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(true);
                            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setText("创建");
                            tvError.setText(friendlyError(t));
                            tvError.setVisibility(View.VISIBLE);
                        });
                    }
                });
            });
        });
        dialog.show();
    }

    private void showNewFileDialog() {
        Context c = getContext();
        if (c == null || currentRepo == null) {
            return;
        }
        ThemeColors tc = ThemeColors.get(c);
        LinearLayout form = Ui.column(c);
        form.setPadding(Ui.dp(c, 22), Ui.dp(c, 8), Ui.dp(c, 22), Ui.dp(c, 4));
        EditText etName = makeInput(c, "文件名，如 notes.md", true);
        form.addView(etName);
        EditText etContent = makeInput(c, "文件内容", false);
        etContent.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        etContent.setGravity(Gravity.TOP | Gravity.START);
        etContent.setMinLines(6);
        etContent.setMaxLines(10);
        etContent.setTypeface(android.graphics.Typeface.MONOSPACE);
        LinearLayout.LayoutParams contentLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        contentLp.topMargin = Ui.dp(c, 10);
        form.addView(etContent, contentLp);
        TextView tvError = Ui.text(c, "", 11.5f, tc.danger, false);
        tvError.setVisibility(View.GONE);
        LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        elp.topMargin = Ui.dp(c, 6);
        form.addView(tvError, elp);

        AlertDialog dialog = new MaterialAlertDialogBuilder(c)
                .setTitle("新建文件" + (currentPath.isEmpty() ? "" : " · /" + currentPath))
                .setView(form)
                .setNegativeButton("取消", null)
                .setPositiveButton("保存", null)
                .create();
        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String name = etName.getText().toString().trim();
            if (name.isEmpty() || name.contains("/") || name.contains("\\") || name.equals(".") || name.equals("..")) {
                tvError.setText("请输入合法文件名（不能包含 / 或 \\）");
                tvError.setVisibility(View.VISIBLE);
                return;
            }
            byte[] data = etContent.getText().toString().getBytes(StandardCharsets.UTF_8);
            GitHubClient.RepoContent existing = findEntry(name);
            if (existing != null && existing.isDir()) {
                tvError.setText("同名文件夹已存在");
                tvError.setVisibility(View.VISIBLE);
                return;
            }
            final String fileName = name;
            Runnable save = () -> {
                try {
                    dialog.dismiss();
                } catch (Throwable ignored) {
                }
                startCreateTextFile(fileName, data, existing == null ? null : existing.sha);
            };
            if (existing != null) {
                new MaterialAlertDialogBuilder(c)
                        .setTitle("覆盖同名文件？")
                        .setMessage("「" + fileName + "」已存在，保存后将覆盖原内容并创建新的提交。")
                        .setNegativeButton("取消", null)
                        .setPositiveButton("覆盖保存", (dd, w) -> save.run())
                        .show();
            } else {
                save.run();
            }
        }));
        dialog.show();
    }

    private void startCreateTextFile(String name, byte[] data, String existingSha) {
        final GitHubClient.Repo repo = currentRepo;
        if (repo == null) {
            return;
        }
        final String dir = currentPath;
        busy = true;
        busyStatus = "正在保存 " + name + "…";
        rebuild();
        io.execute(() -> {
            String token = ensureToken();
            if (token == null) {
                mainHandler.post(() -> handleSessionLost("登录已失效，请重新登录"));
                return;
            }
            try {
                String path = dir.isEmpty() ? name : dir + "/" + name;
                new GitHubClient(token).uploadFile(repo.owner(), repo.repoName(), path, data,
                        "Create " + name + " via GitPocket", repo.defaultBranch, existingSha);
                mainHandler.post(() -> {
                    busy = false;
                    busyStatus = null;
                    if (currentRepo != null && repo.fullName.equals(currentRepo.fullName)) {
                        NetworkUtils.toast(getContext(), "已保存 " + name);
                        startLoadContents(false);
                    }
                });
            } catch (Throwable t) {
                mainHandler.post(() -> {
                    busy = false;
                    busyStatus = null;
                    if (currentRepo != null) {
                        rebuild();
                    }
                    if (t instanceof GitHubClient.GitHubException && ((GitHubClient.GitHubException) t).isUnauthorized()) {
                        handleSessionLost("登录已失效，请重新登录");
                    } else {
                        showMessageDialog("保存失败", friendlyError(t));
                    }
                });
            }
        });
    }

    private void startUpload(List<UploadItem> items, GitHubClient.Repo repo, String dir, Map<String, String> overwriteShas) {
        Context c = getContext();
        if (c == null) {
            return;
        }
        busy = true;
        busyStatus = "正在上传 1/" + items.size() + " · " + items.get(0).name;
        rebuild();
        io.execute(() -> {
            String token = ensureToken();
            if (token == null) {
                mainHandler.post(() -> handleSessionLost("登录已失效，请重新登录"));
                return;
            }
            GitHubClient client = new GitHubClient(token);
            int done = 0;
            String failedFile = null;
            String failedMsg = null;
            boolean unauthorized = false;
            for (int i = 0; i < items.size(); i++) {
                UploadItem item = items.get(i);
                final int idx = i;
                mainHandler.post(() -> {
                    if (busy && currentRepo != null) {
                        busyStatus = "正在上传 " + (idx + 1) + "/" + items.size() + " · " + item.name;
                        rebuild();
                    }
                });
                try {
                    byte[] data = readBytes(c, item.uri, MAX_UPLOAD_BYTES);
                    String path = dir.isEmpty() ? item.name : dir + "/" + item.name;
                    String sha = overwriteShas.get(item.name);
                    client.uploadFile(repo.owner(), repo.repoName(), path, data,
                            "Upload " + item.name + " via GitPocket", repo.defaultBranch, sha);
                    done++;
                } catch (Throwable t) {
                    failedFile = item.name;
                    failedMsg = friendlyError(t);
                    if (t instanceof GitHubClient.GitHubException && ((GitHubClient.GitHubException) t).isUnauthorized()) {
                        unauthorized = true;
                        break;
                    }
                }
            }
            final int success = done;
            final String ff = failedFile;
            final String fm = failedMsg;
            final boolean sessionExpired = unauthorized;
            mainHandler.post(() -> {
                busy = false;
                busyStatus = null;
                if (sessionExpired) {
                    handleSessionLost("登录已失效，请重新登录");
                    return;
                }
                if (currentRepo != null && repo.fullName.equals(currentRepo.fullName)) {
                    if (success > 0) {
                        lastLoadedAt = 0L;
                        startLoadContents(false);
                    } else {
                        rebuild();
                    }
                }
                if (ff != null) {
                    showMessageDialog("上传未完成", "已成功上传 " + success + " 个文件。\n\n" + ff + " 上传失败：\n" + fm);
                } else if (success > 0) {
                    NetworkUtils.toast(getContext(), "已上传 " + success + " 个文件");
                }
            });
        });
    }

    private void confirmDeleteFile(GitHubClient.RepoContent entry) {
        Context c = getContext();
        GitHubClient.Repo repo = currentRepo;
        if (c == null || repo == null) {
            return;
        }
        new MaterialAlertDialogBuilder(c)
                .setTitle("删除文件")
                .setMessage("确定删除「" + entry.path + "」？\n该操作会创建一个新的提交，删除后无法通过 App 恢复。")
                .setNegativeButton("取消", null)
                .setPositiveButton("删除", (d, w) -> startDeleteFile(entry, repo))
                .show();
    }

    private void startDeleteFile(GitHubClient.RepoContent entry, GitHubClient.Repo repo) {
        busy = true;
        busyStatus = "正在删除 " + entry.name + "…";
        rebuild();
        io.execute(() -> {
            String token = ensureToken();
            if (token == null) {
                mainHandler.post(() -> handleSessionLost("登录已失效，请重新登录"));
                return;
            }
            try {
                new GitHubClient(token).deleteFile(repo.owner(), repo.repoName(), entry.path, entry.sha,
                        repo.defaultBranch, "Delete " + entry.path + " via GitPocket");
                mainHandler.post(() -> {
                    busy = false;
                    busyStatus = null;
                    if (currentRepo != null && repo.fullName.equals(currentRepo.fullName)) {
                        NetworkUtils.toast(getContext(), "已删除 " + entry.name);
                        startLoadContents(false);
                    }
                });
            } catch (Throwable t) {
                mainHandler.post(() -> {
                    busy = false;
                    busyStatus = null;
                    if (currentRepo != null) {
                        rebuild();
                    }
                    if (t instanceof GitHubClient.GitHubException && ((GitHubClient.GitHubException) t).isUnauthorized()) {
                        handleSessionLost("登录已失效，请重新登录");
                    } else {
                        showMessageDialog("删除失败", friendlyError(t));
                    }
                });
            }
        });
    }

    private void showRepoMenu() {
        Context c = getContext();
        final GitHubClient.Repo repo = currentRepo;
        if (c == null || repo == null) {
            return;
        }
        String visibility = repo.privateRepo ? "设为公开仓库" : "设为私有仓库";
        String[] options = {"在浏览器中打开", "复制仓库链接", visibility, "删除仓库"};
        new MaterialAlertDialogBuilder(c)
                .setTitle(repo.fullName)
                .setItems(options, (d, which) -> {
                    if (which == 0) {
                        host.openUrl(GitHubClient.repoWebUrl(repo));
                    } else if (which == 1) {
                        NetworkUtils.copyToClipboard(c, "仓库链接", GitHubClient.repoWebUrl(repo));
                    } else if (which == 2) {
                        startTogglePrivacy(repo);
                    } else if (which == 3) {
                        confirmDeleteRepo(repo);
                    }
                })
                .show();
    }

    private void startTogglePrivacy(GitHubClient.Repo repo) {
        final boolean targetPrivate = !repo.privateRepo;
        busy = true;
        busyStatus = targetPrivate ? "正在设为私有仓库…" : "正在设为公开仓库…";
        rebuild();
        io.execute(() -> {
            String token = ensureToken();
            if (token == null) {
                mainHandler.post(() -> handleSessionLost("登录已失效，请重新登录"));
                return;
            }
            try {
                GitHubClient.Repo updated = new GitHubClient(token).updateRepoPrivacy(
                        repo.owner(), repo.repoName(), targetPrivate);
                mainHandler.post(() -> {
                    busy = false;
                    busyStatus = null;
                    if (currentRepo != null && repo.fullName.equals(currentRepo.fullName)) {
                        currentRepo = updated;
                        if (updated.privateRepo == targetPrivate) {
                            NetworkUtils.toast(getContext(), targetPrivate ? "已设为私有仓库" : "已设为公开仓库");
                        } else {
                            NetworkUtils.toast(getContext(), "GitHub 正在切换可见性，稍后刷新查看结果");
                        }
                        lastLoadedAt = 0L;
                        rebuild();
                    }
                });
            } catch (Throwable t) {
                mainHandler.post(() -> {
                    busy = false;
                    busyStatus = null;
                    if (currentRepo != null) {
                        rebuild();
                    }
                    if (t instanceof GitHubClient.GitHubException && ((GitHubClient.GitHubException) t).isUnauthorized()) {
                        handleSessionLost("登录已失效，请重新登录");
                    } else {
                        showMessageDialog("更新失败", friendlyError(t));
                    }
                });
            }
        });
    }

    private void confirmDeleteRepo(GitHubClient.Repo repo) {
        Context c = getContext();
        if (c == null) {
            return;
        }
        new MaterialAlertDialogBuilder(c)
                .setTitle("删除仓库")
                .setMessage("将永久删除「" + repo.fullName + "」及其全部内容、Issues 和提交历史，此操作无法撤销。")
                .setNegativeButton("取消", null)
                .setPositiveButton("永久删除", (d, w) -> startDeleteRepo(repo))
                .show();
    }

    private void startDeleteRepo(GitHubClient.Repo repo) {
        busy = true;
        busyStatus = "正在删除仓库 " + repo.fullName + "…";
        rebuild();
        io.execute(() -> {
            String token = ensureToken();
            if (token == null) {
                mainHandler.post(() -> handleSessionLost("登录已失效，请重新登录"));
                return;
            }
            try {
                new GitHubClient(token).deleteRepo(repo.owner(), repo.repoName());
                mainHandler.post(() -> {
                    busy = false;
                    busyStatus = null;
                    currentRepo = null;
                    currentPath = "";
                    contents = new ArrayList<>();
                    repos.removeIf(r -> r.fullName.equals(repo.fullName));
                    lastLoadedAt = 0L;
                    NetworkUtils.toast(getContext(), "已删除仓库 " + repo.fullName);
                    rebuild();
                    startLoadRepos(false);
                });
            } catch (Throwable t) {
                mainHandler.post(() -> {
                    busy = false;
                    busyStatus = null;
                    if (currentRepo != null) {
                        rebuild();
                    }
                    if (t instanceof GitHubClient.GitHubException && ((GitHubClient.GitHubException) t).isUnauthorized()) {
                        handleSessionLost("登录已失效，请重新登录");
                    } else {
                        showMessageDialog("删除仓库失败", friendlyError(t));
                    }
                });
            }
        });
    }

    // ---------------------------------------------------------------------------------------------
    // Navigation, session, helpers
    // ---------------------------------------------------------------------------------------------

    private void confirmLogout() {
        Context c = getContext();
        if (c == null) {
            return;
        }
        new MaterialAlertDialogBuilder(c)
                .setTitle("退出登录？")
                .setMessage("本机保存的加密 Token 会被删除，你需要重新粘贴 Token 才能继续管理仓库。")
                .setNegativeButton("取消", null)
                .setPositiveButton("退出登录", (d, w) -> {
                    listGeneration++;
                    contentsGeneration++;
                    AuthStore.clear(c);
                    resetLocalSession();
                    loginNotice = null;
                    NetworkUtils.toast(c, "已退出登录");
                    rebuild();
                })
                .show();
    }

    private void resetLocalSession() {
        tokenCache = null;
        user = null;
        repos = new ArrayList<>();
        currentRepo = null;
        currentPath = "";
        contents = new ArrayList<>();
        loadingRepos = false;
        loadingContents = false;
        listError = null;
        contentsError = null;
        busy = false;
        busyStatus = null;
        lastLoadedAt = 0L;
        avatarBitmap = null;
        avatarLoadedUrl = "";
    }

    private void handleSessionLost(String notice) {
        Context c = getContext();
        if (c == null) {
            return;
        }
        listGeneration++;
        contentsGeneration++;
        AuthStore.clear(c);
        resetLocalSession();
        loginNotice = notice == null ? "登录已失效，请重新登录" : notice;
        rebuild();
    }

    private String ensureToken() {
        Context c = getContext();
        if (c == null) {
            return null;
        }
        if (tokenCache != null && !tokenCache.isEmpty()) {
            return tokenCache;
        }
        String stored = AuthStore.getToken(c);
        if (stored != null && !stored.trim().isEmpty()) {
            tokenCache = stored.trim();
            return tokenCache;
        }
        return null;
    }

    private GitHubClient.User userFromStore(Context c) {
        GitHubClient.User u = new GitHubClient.User();
        u.login = AuthStore.getLogin(c);
        u.name = AuthStore.getName(c);
        u.avatarUrl = AuthStore.getAvatarUrl(c);
        return u;
    }

    private GitHubClient.RepoContent findEntry(String name) {
        for (GitHubClient.RepoContent entry : contents) {
            if (entry.name.equals(name)) {
                return entry;
            }
        }
        return null;
    }

    private void loadAvatar(String url) {
        final String target = url;
        io.execute(() -> {
            try {
                Request request = new Request.Builder()
                        .url(target)
                        .header("User-Agent", "GitPocket/1.0 (Android)")
                        .build();
                try (Response response = GitHubClient.httpClient().newCall(request).execute()) {
                    if (!response.isSuccessful() || response.body() == null) {
                        return;
                    }
                    byte[] bytes = response.body().bytes();
                    if (bytes.length > 2 * 1024 * 1024) {
                        return;
                    }
                    Bitmap bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
                    if (bitmap == null) {
                        return;
                    }
                    mainHandler.post(() -> {
                        avatarBitmap = bitmap;
                        avatarLoadedUrl = target;
                        if (avatarView != null && target.equals(avatarUrlShown)) {
                            avatarView.setImageBitmap(bitmap);
                            avatarView.setVisibility(View.VISIBLE);
                            if (avatarFallback != null) {
                                avatarFallback.setVisibility(View.GONE);
                            }
                        }
                    });
                }
            } catch (Throwable ignored) {
            }
        });
    }

    private void showMessageDialog(String title, String message) {
        Context c = getContext();
        if (c == null) {
            return;
        }
        try {
            new MaterialAlertDialogBuilder(c)
                    .setTitle(title)
                    .setMessage(message == null ? "未知错误" : message)
                    .setPositiveButton("知道了", null)
                    .show();
        } catch (Throwable ignored) {
        }
    }

    private void openExternal(Context c, String url) {
        openExternal(c, url, null);
    }

    /**
     * Opens a GitHub page. Prefers a real external browser (explicitly excluding GitPocket's own
     * github.com link handler so we do not bounce back into this Activity behind a live sheet);
     * if no other browser exists, falls back to the in-app browser.
     */
    private void openExternal(Context c, String url, Runnable beforeInAppFallback) {
        try {
            android.content.Intent view = new android.content.Intent(android.content.Intent.ACTION_VIEW, Uri.parse(url));
            view.addCategory(android.content.Intent.CATEGORY_BROWSABLE);
            java.util.List<android.content.pm.ResolveInfo> handlers = c.getPackageManager()
                    .queryIntentActivities(view, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY);
            String self = c.getPackageName();
            for (android.content.pm.ResolveInfo info : handlers) {
                if (info.activityInfo != null && !self.equals(info.activityInfo.packageName)) {
                    android.content.Intent external = new android.content.Intent(view)
                            .setPackage(info.activityInfo.packageName);
                    external.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
                    c.startActivity(external);
                    return;
                }
            }
        } catch (Throwable ignored) {
            // Fall through to the in-app browser.
        }
        if (beforeInAppFallback != null) {
            try {
                beforeInAppFallback.run();
            } catch (Throwable ignored) {
            }
        }
        host.openUrl(url);
    }

    private EditText makeInput(Context c, String hint, boolean singleLine) {
        ThemeColors tc = ThemeColors.get(c);
        EditText et = new EditText(c);
        et.setHint(hint);
        et.setHintTextColor(tc.textTertiary);
        et.setTextColor(tc.textPrimary);
        et.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        et.setSingleLine(singleLine);
        et.setBackground(Ui.round(tc.dark ? 0xCC19243A : 0xCCFFFFFF, Ui.dpF(c, 14),
                Ui.dp(c, 1), tc.glassStroke));
        et.setPadding(Ui.dp(c, 12), Ui.dp(c, 11), Ui.dp(c, 12), Ui.dp(c, 11));
        et.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        return et;
    }

    private String resolveFileName(Context c, Uri uri) {
        String name = null;
        try (Cursor cursor = c.getContentResolver().query(uri,
                new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) {
                    name = cursor.getString(idx);
                }
            }
        } catch (Throwable ignored) {
        }
        if (name == null || name.trim().isEmpty()) {
            String last = uri.getLastPathSegment();
            if (last != null) {
                int slash = last.lastIndexOf('/');
                name = slash >= 0 ? last.substring(slash + 1) : last;
            }
        }
        if (name == null || name.trim().isEmpty()) {
            name = "file";
        }
        name = name.replace('/', '_').replace('\\', '_').trim();
        return name.isEmpty() ? "file" : name;
    }

    private byte[] readBytes(Context c, Uri uri, int maxBytes) throws IOException {
        InputStream in;
        try {
            in = c.getContentResolver().openInputStream(uri);
        } catch (Throwable t) {
            throw new IOException("无法读取所选文件");
        }
        if (in == null) {
            throw new IOException("无法读取所选文件");
        }
        try (InputStream stream = in) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int total = 0;
            int n;
            while ((n = stream.read(buf)) > 0) {
                total += n;
                if (total > maxBytes) {
                    throw new IOException("文件超过 " + (maxBytes / 1024 / 1024) + " MB 上限");
                }
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        } catch (IOException e) {
            throw e;
        } catch (Throwable t) {
            throw new IOException("读取文件失败：" + t.getMessage());
        }
    }

    private String friendlyError(Throwable t) {
        if (t == null) {
            return "未知错误";
        }
        String msg = t.getMessage();
        if (msg == null || msg.trim().isEmpty()) {
            msg = t.getClass().getSimpleName();
        }
        return msg;
    }

    private static String initialOf(String value) {
        if (value == null) {
            return "G";
        }
        String v = value.trim();
        if (v.isEmpty()) {
            return "G";
        }
        return v.substring(0, 1).toUpperCase(Locale.ROOT);
    }

    private static String formatSize(long bytes) {
        if (bytes < 0) {
            return "";
        }
        if (bytes < 1024) {
            return bytes + " B";
        }
        if (bytes < 1024 * 1024) {
            return String.format(Locale.US, "%.1f KB", bytes / 1024.0);
        }
        return String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0));
    }

    private static final class UploadItem {
        final Uri uri;
        final String name;

        UploadItem(Uri uri, String name) {
            this.uri = uri;
            this.name = name;
        }
    }
}
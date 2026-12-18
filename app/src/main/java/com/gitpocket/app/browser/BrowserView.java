package com.gitpocket.app.browser;

import android.app.Activity;
import android.app.DownloadManager;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.net.http.SslError;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.text.InputType;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.webkit.CookieManager;
import android.webkit.DownloadListener;
import android.webkit.SslErrorHandler;
import android.webkit.URLUtil;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.webkit.WebSettingsCompat;
import androidx.webkit.WebViewFeature;

import com.gitpocket.app.R;
import com.gitpocket.app.core.AppPrefs;
import com.gitpocket.app.core.DownloadRecord;
import com.gitpocket.app.core.DownloadStore;
import com.gitpocket.app.core.GitHubLinks;
import com.gitpocket.app.core.NetworkUtils;
import com.gitpocket.app.core.RecordStore;
import com.gitpocket.app.core.ThemeColors;
import com.gitpocket.app.core.Ui;
import com.gitpocket.app.ui.DiagnosticsSheet;
import com.gitpocket.app.ui.TextTranslatorSheet;
import com.gitpocket.app.ui.widgets.GradientPillButton;
import com.gitpocket.app.vpn.VpnState;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import com.gitpocket.app.translate.TranslateEngine;
import com.gitpocket.app.translate.TranslateException;

import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * Full-screen browser: single WebView host with a real multi-tab session model, address sheet,
 * page menu, bookmarks/history sync, gateway-aware downloads and a friendly offline/error state.
 */
public class BrowserView extends LinearLayout implements VpnState.Listener {
    public interface Host {
        void requestAcceleration(boolean enable, Runnable onEnabled);

        void pickFile(WebChromeClient.FileChooserParams params, FilePickCallback callback);

        void ensureLegacyStoragePermission(Runnable onGranted);

        void closeBrowser();
    }

    public interface FilePickCallback {
        void onPicked(Uri[] uris);
    }

    private static final int MAX_TABS = 8;
    private static final String DESKTOP_UA =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36";
    private static final String HOME = GitHubLinks.HOME;

    private final Host host;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final RecordStore bookmarks;
    private final RecordStore history;
    private final DownloadStore downloads;
    private final TranslateEngine translateEngine;
    private final List<Tab> tabs = new ArrayList<>();
    private long activeId = -1;
    private long nextId = 1;
    private String defaultUa;
    private boolean desktopMode;
    private boolean shown;
    private int bottomInset;
    private boolean destroyed;
    private ValueCallback<Uri[]> pendingFileCallback;
    private BottomSheetDialog activeSheet;

    private LinearLayout topWrap;
    private ImageView btnBack;
    private ImageView btnTabs;
    private ImageView btnMore;
    private TextView tvTabBadge;
    private TextView tvAddress;
    private TextView btnTranslate;
    private ProgressBar progressBar;
    private FrameLayout body;
    private FrameLayout webContainer;
    private LinearLayout translateBanner;
    private ProgressBar translateSpinner;
    private TextView tvTranslateStatus;
    private TextView tvTranslateAction;
    private String pageScript;
    private LinearLayout loadingOverlay;
    private ScrollView errorScroll;
    private TextView tvErrorTitle;
    private TextView tvErrorMsg;
    private TextView tvErrorCode;
    private GradientPillButton btnRetry;
    private GradientPillButton btnErrorAccel;

    public BrowserView(Context context, Host host) {
        super(context);
        this.host = host;
        setOrientation(VERTICAL);
        setBackgroundColor(ThemeColors.get(context).webBg);
        setClickable(true);
        desktopMode = AppPrefs.isDesktopMode(context);
        bookmarks = new RecordStore(context, "bookmarks", 200);
        history = new RecordStore(context, "history", 300);
        downloads = new DownloadStore(context);
        translateEngine = TranslateEngine.get(context);
        buildTopBar(context);
        buildBody(context);
        restoreTabs();
    }

    // ---------------------------------------------------------------------------------------------
    // Construction
    // ---------------------------------------------------------------------------------------------

    private void buildTopBar(Context c) {
        ThemeColors tc = ThemeColors.get(c);
        topWrap = new LinearLayout(c);
        topWrap.setOrientation(VERTICAL);
        topWrap.setBackgroundColor(tc.topBar);
        topWrap.setElevation(Ui.dpF(c, 6));

        LinearLayout row = Ui.row(c);
        row.setPadding(Ui.dp(c, 2), 0, Ui.dp(c, 2), 0);

        btnBack = Ui.iconButton(c, R.drawable.ic_arrow_back, 42, 21, tc.textPrimary,
                Ui.alpha(tc.textPrimary, 0.08f), "返回");
        btnBack.setOnClickListener(v -> {
            if (!handleBack()) {
                host.closeBrowser();
            }
        });
        btnBack.setOnLongClickListener(v -> {
            Tab t = getActive();
            if (t != null && t.webView != null && t.webView.canGoForward()) {
                t.webView.goForward();
                updateChrome();
                return true;
            }
            return false;
        });
        row.addView(btnBack);

        LinearLayout pill = Ui.row(c);
        pill.setMinimumHeight(Ui.dp(c, 40));
        pill.setPadding(Ui.dp(c, 12), 0, Ui.dp(c, 6), 0);
        pill.setClickable(true);
        pill.setFocusable(true);
        pill.setBackground(Ui.rippleRound(tc.inputFill, Ui.dpF(c, 20), Math.max(1, Ui.dp(c, 1)),
                tc.glassStrokeSoft, Ui.alpha(tc.accent, 0.12f)));
        ImageView lock = Ui.icon(c, R.drawable.ic_lock, 13, tc.textTertiary);
        pill.addView(lock);
        tvAddress = Ui.text(c, "github.com", 13f, tc.textPrimary, true);
        tvAddress.setSingleLine(true);
        tvAddress.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams addrLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        addrLp.leftMargin = Ui.dp(c, 7);
        pill.addView(tvAddress, addrLp);
        btnTranslate = Ui.text(c, "译", 12.5f, tc.accent, true);
        btnTranslate.setGravity(Gravity.CENTER);
        btnTranslate.setSingleLine(true);
        btnTranslate.setContentDescription("翻译为中文");
        btnTranslate.setClickable(true);
        btnTranslate.setFocusable(true);
        btnTranslate.setBackground(Ui.rippleRound(tc.accentSoft, Ui.dpF(c, 14), Math.max(1, Ui.dp(c, 1)),
                Ui.alpha(tc.accent, 0.28f), Ui.alpha(tc.accent, 0.20f)));
        LinearLayout.LayoutParams trLp = new LinearLayout.LayoutParams(Ui.dp(c, 30), Ui.dp(c, 28));
        trLp.leftMargin = Ui.dp(c, 6);
        pill.addView(btnTranslate, trLp);
        btnTranslate.setOnClickListener(v -> onTranslateButtonClick());
        pill.setOnClickListener(v -> showAddressSheet());
        LinearLayout.LayoutParams pillLp = new LinearLayout.LayoutParams(0, Ui.dp(c, 40), 1f);
        pillLp.leftMargin = Ui.dp(c, 2);
        pillLp.rightMargin = Ui.dp(c, 2);
        row.addView(pill, pillLp);

        FrameLayout tabBox = new FrameLayout(c);
        btnTabs = Ui.iconButton(c, R.drawable.ic_tabs, 42, 22, tc.textPrimary,
                Ui.alpha(tc.textPrimary, 0.08f), "标签页");
        btnTabs.setOnClickListener(v -> showTabsSheet());
        tabBox.addView(btnTabs, new FrameLayout.LayoutParams(Ui.dp(c, 42), Ui.dp(c, 42)));
        tvTabBadge = Ui.text(c, "2", 9f, Color.WHITE, true);
        tvTabBadge.setGravity(Gravity.CENTER);
        tvTabBadge.setMinWidth(Ui.dp(c, 16));
        tvTabBadge.setPadding(Ui.dp(c, 4), 0, Ui.dp(c, 4), 0);
        tvTabBadge.setBackground(Ui.round(tc.accent, Ui.dpF(c, 8), 0, 0));
        tvTabBadge.setVisibility(GONE);
        FrameLayout.LayoutParams badgeLp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(c, 16));
        badgeLp.gravity = Gravity.TOP | Gravity.END;
        badgeLp.topMargin = Ui.dp(c, 5);
        badgeLp.rightMargin = Ui.dp(c, 3);
        tabBox.addView(tvTabBadge, badgeLp);
        row.addView(tabBox);

        btnMore = Ui.iconButton(c, R.drawable.ic_more, 42, 22, tc.textPrimary,
                Ui.alpha(tc.textPrimary, 0.08f), "页面菜单");
        btnMore.setOnClickListener(v -> showMenuSheet());
        row.addView(btnMore);

        topWrap.addView(row, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(c, 54)));

        progressBar = new ProgressBar(c, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setMax(100);
        progressBar.setProgressTintList(android.content.res.ColorStateList.valueOf(tc.accent));
        progressBar.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(Color.TRANSPARENT));
        progressBar.setIndeterminate(false);
        progressBar.setVisibility(INVISIBLE);
        topWrap.addView(progressBar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(c, 2)));

        View divider = new View(c);
        divider.setBackgroundColor(tc.divider);
        topWrap.addView(divider, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, Ui.dp(c, 1))));

        addView(topWrap, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private void buildBody(Context c) {
        ThemeColors tc = ThemeColors.get(c);
        body = new FrameLayout(c);
        addView(body, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        webContainer = new FrameLayout(c);
        webContainer.setBackgroundColor(tc.webBg);
        body.addView(webContainer, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        loadingOverlay = new LinearLayout(c);
        loadingOverlay.setOrientation(LinearLayout.VERTICAL);
        loadingOverlay.setGravity(Gravity.CENTER);
        loadingOverlay.setBackgroundColor(tc.webBg);
        loadingOverlay.setVisibility(GONE);
        ProgressBar spinner = new ProgressBar(c);
        spinner.setIndeterminate(true);
        spinner.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(tc.accent));
        loadingOverlay.addView(spinner, new LinearLayout.LayoutParams(Ui.dp(c, 30), Ui.dp(c, 30)));
        TextView loadingText = Ui.text(c, "正在连接 GitHub…", 12.5f, tc.textSecondary, false);
        LinearLayout.LayoutParams ltLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ltLp.topMargin = Ui.dp(c, 12);
        loadingOverlay.addView(loadingText, ltLp);
        body.addView(loadingOverlay, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        errorScroll = new ScrollView(c);
        errorScroll.setFillViewport(true);
        errorScroll.setBackgroundColor(tc.webBg);
        errorScroll.setVisibility(GONE);
        errorScroll.setVerticalScrollBarEnabled(false);
        LinearLayout errorContent = Ui.column(c);
        errorContent.setGravity(Gravity.CENTER_HORIZONTAL);
        errorContent.setPadding(Ui.dp(c, 26), Ui.dp(c, 28), Ui.dp(c, 26), Ui.dp(c, 28));

        FrameLayout iconBadge = new FrameLayout(c);
        iconBadge.setBackground(Ui.round(tc.warningSoft, Ui.dpF(c, 26), Math.max(1, Ui.dp(c, 1)), Ui.alpha(tc.warning, 0.20f)));
        ImageView warn = Ui.icon(c, R.drawable.ic_warning, 34, tc.warning);
        FrameLayout.LayoutParams warnLp = new FrameLayout.LayoutParams(Ui.dp(c, 34), Ui.dp(c, 34));
        warnLp.gravity = Gravity.CENTER;
        iconBadge.addView(warn, warnLp);
        errorContent.addView(iconBadge, new LinearLayout.LayoutParams(Ui.dp(c, 76), Ui.dp(c, 76)));

        tvErrorTitle = Ui.bold(c, "页面加载失败", 19f, tc.textPrimary);
        tvErrorTitle.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams etLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        etLp.topMargin = Ui.dp(c, 18);
        errorContent.addView(tvErrorTitle, etLp);

        tvErrorMsg = Ui.text(c, "", 13f, tc.textSecondary, false);
        tvErrorMsg.setGravity(Gravity.CENTER);
        tvErrorMsg.setLineSpacing(Ui.dpF(c, 3.5f), 1.0f);
        LinearLayout.LayoutParams emLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        emLp.topMargin = Ui.dp(c, 10);
        errorContent.addView(tvErrorMsg, emLp);

        tvErrorCode = Ui.text(c, "", 11f, tc.textTertiary, false);
        tvErrorCode.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams ecLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ecLp.topMargin = Ui.dp(c, 9);
        errorContent.addView(tvErrorCode, ecLp);

        btnRetry = new GradientPillButton(c);
        btnRetry.setPrimary(true);
        btnRetry.setText("重新加载");
        btnRetry.setOnClickListener(v -> reloadActive());
        LinearLayout.LayoutParams brLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(c, 50));
        brLp.topMargin = Ui.dp(c, 22);
        errorContent.addView(btnRetry, brLp);

        LinearLayout secondaryRow = Ui.row(c);
        GradientPillButton diag = new GradientPillButton(c);
        diag.setPrimary(false);
        diag.setText("网络体检");
        diag.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        diag.setMinHeight(Ui.dp(c, 46));
        diag.setOnClickListener(v -> DiagnosticsSheet.show((Activity) getContext(), (enable, onEnabled) ->
                host.requestAcceleration(enable, onEnabled)));
        secondaryRow.addView(diag, new LinearLayout.LayoutParams(0, Ui.dp(c, 46), 1f));

        btnErrorAccel = new GradientPillButton(c);
        btnErrorAccel.setPrimary(false);
        btnErrorAccel.setText("开启直连加速");
        btnErrorAccel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        btnErrorAccel.setMinHeight(Ui.dp(c, 46));
        btnErrorAccel.setOnClickListener(v -> host.requestAcceleration(true, () -> {
            if (!destroyed) {
                Tab t = getActive();
                if (t != null) {
                    updateErrorOverlay(t);
                }
            }
        }));
        LinearLayout.LayoutParams ea = new LinearLayout.LayoutParams(0, Ui.dp(c, 46), 1f);
        ea.leftMargin = Ui.dp(c, 10);
        secondaryRow.addView(btnErrorAccel, ea);

        LinearLayout.LayoutParams srLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        srLp.topMargin = Ui.dp(c, 10);
        errorContent.addView(secondaryRow, srLp);

        errorScroll.addView(errorContent, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        body.addView(errorScroll, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Floating progress pill shown while a page translation is running.
        translateBanner = Ui.row(c);
        translateBanner.setPadding(Ui.dp(c, 12), Ui.dp(c, 7), Ui.dp(c, 6), Ui.dp(c, 7));
        translateBanner.setBackground(Ui.round(tc.dark ? 0xF2192436 : 0xF7FFFFFF, Ui.dpF(c, 24),
                Math.max(1, Ui.dp(c, 1)), tc.glassStroke));
        translateBanner.setElevation(Ui.dp(c, 8));
        translateBanner.setVisibility(GONE);
        translateSpinner = new ProgressBar(c);
        translateSpinner.setIndeterminate(true);
        translateSpinner.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(tc.accent));
        translateBanner.addView(translateSpinner, new LinearLayout.LayoutParams(Ui.dp(c, 15), Ui.dp(c, 15)));
        tvTranslateStatus = Ui.text(c, "正在翻译…", 12.5f, tc.textPrimary, true);
        LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        stLp.leftMargin = Ui.dp(c, 8);
        translateBanner.addView(tvTranslateStatus, stLp);
        tvTranslateAction = Ui.text(c, "取消", 12.5f, tc.accent, true);
        tvTranslateAction.setPadding(Ui.dp(c, 10), Ui.dp(c, 6), Ui.dp(c, 10), Ui.dp(c, 6));
        tvTranslateAction.setBackground(Ui.rippleRound(tc.accentSoft, Ui.dpF(c, 14), 0, 0, Ui.alpha(tc.accent, 0.2f)));
        tvTranslateAction.setClickable(true);
        tvTranslateAction.setFocusable(true);
        LinearLayout.LayoutParams acLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        acLp.leftMargin = Ui.dp(c, 4);
        translateBanner.addView(tvTranslateAction, acLp);
        tvTranslateAction.setOnClickListener(v -> cancelPageTranslation());
        FrameLayout.LayoutParams bannerLp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bannerLp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        bannerLp.bottomMargin = Ui.dp(c, 18) + bottomInset;
        bannerLp.leftMargin = Ui.dp(c, 16);
        bannerLp.rightMargin = Ui.dp(c, 16);
        body.addView(translateBanner, bannerLp);
    }

    private void restoreTabs() {
        List<Tab> saved = TabStore.load(getContext());
        tabs.clear();
        tabs.addAll(saved);
        nextId = 1;
        for (Tab t : tabs) {
            if (t.id >= nextId) {
                nextId = t.id + 1;
            }
        }
        if (!tabs.isEmpty()) {
            int idx = Math.max(0, Math.min(TabStore.loadActiveIndex(getContext()), tabs.size() - 1));
            activeId = tabs.get(idx).id;
        } else {
            activeId = -1;
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Public lifecycle / host API
    // ---------------------------------------------------------------------------------------------

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        VpnState.addListener(this);
    }

    @Override
    protected void onDetachedFromWindow() {
        VpnState.removeListener(this);
        super.onDetachedFromWindow();
    }

    @Override
    public void onVpnStateChanged() {
        if (!shown || destroyed) {
            return;
        }
        Tab t = getActive();
        if (t != null && t.hasError()) {
            updateErrorOverlay(t);
        }
    }

    public void setInsets(int topInset, int bottomInset) {
        this.bottomInset = bottomInset;
        topWrap.setPadding(0, topInset, 0, 0);
        webContainer.setPadding(0, 0, 0, bottomInset);
        loadingOverlay.setPadding(0, 0, 0, bottomInset);
        errorScroll.setPadding(0, 0, 0, bottomInset);
        if (translateBanner != null && translateBanner.getLayoutParams() instanceof FrameLayout.LayoutParams) {
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) translateBanner.getLayoutParams();
            lp.bottomMargin = Ui.dp(getContext(), 18) + bottomInset;
            translateBanner.setLayoutParams(lp);
        }
    }

    public void onShown() {
        shown = true;
        desktopMode = AppPrefs.isDesktopMode(getContext());
        if (tabs.isEmpty()) {
            addTab(HOME, true);
        } else {
            Tab t = getActive();
            if (t == null) {
                t = tabs.get(0);
                activeId = t.id;
            }
            if (t.webView == null) {
                ensureWebView(t, t.url.isEmpty() ? HOME : t.url);
            }
            attachWebView(t);
            if (t.webView != null) {
                t.webView.onResume();
                t.webView.resumeTimers();
            }
            updateChrome();
            updateOverlayForTab(t);
        }
        saveSession();
    }

    public void onHidden() {
        shown = false;
        Tab t = getActive();
        if (t != null && t.webView != null) {
            t.webView.onPause();
            t.webView.pauseTimers();
        }
        dismissActiveSheet();
        saveSession();
    }

    public void onDestroy() {
        destroyed = true;
        dismissActiveSheet();
        if (pendingFileCallback != null) {
            try {
                pendingFileCallback.onReceiveValue(null);
            } catch (Exception ignored) {
            }
            pendingFileCallback = null;
        }
        for (Tab t : tabs) {
            destroyTabWebView(t);
        }
        tabs.clear();
        webContainer.removeAllViews();
        activeId = -1;
        mainHandler.removeCallbacksAndMessages(null);
    }

    /** Opens a URL in the current tab, or in a brand new tab when requested. */
    public void openUrl(String rawUrl, boolean newTab) {
        if (destroyed) {
            return;
        }
        String target = GitHubLinks.normalizeUrl(rawUrl);
        if (tabs.isEmpty()) {
            addTab(target, true);
            return;
        }
        if (newTab) {
            addTab(target, true);
            return;
        }
        Tab t = getActive();
        if (t == null) {
            t = tabs.get(0);
            activeId = t.id;
        }
        loadUrlInTab(t, target, true);
    }

    /** @return true if the browser consumed the back press. */
    public boolean handleBack() {
        Tab t = getActive();
        if (t == null || t.webView == null || t.hasError()) {
            return false;
        }
        if (t.webView.canGoBack()) {
            t.webView.goBack();
            updateChrome();
            return true;
        }
        return false;
    }

    public void clearWebData() {
        for (Tab t : tabs) {
            if (t.webView != null) {
                try {
                    t.webView.clearCache(true);
                    t.webView.clearHistory();
                    t.webView.clearFormData();
                } catch (Exception ignored) {
                }
            }
            resetTranslationState(t);
            destroyTabWebView(t);
            t.webView = null;
            if (!t.url.isEmpty()) {
                t.clearError();
                t.loading = true;
                t.initialLoading = true;
                t.progress = 0;
            }
        }
        webContainer.removeAllViews();
        Tab t = getActive();
        if (shown && t != null) {
            ensureWebView(t, t.url.isEmpty() ? HOME : t.url);
            attachWebView(t);
            updateChrome();
            updateOverlayForTab(t);
        }
    }

    /** Applies the desktop/mobile UA preference from Settings without forcing a page reload. */
    public void applyDesktopPreference(boolean enabled) {
        desktopMode = enabled;
        for (Tab t : tabs) {
            if (t.webView != null) {
                try {
                    WebSettings s = t.webView.getSettings();
                    s.setUserAgentString(desktopMode ? DESKTOP_UA
                            : (defaultUa == null ? s.getUserAgentString() : defaultUa));
                } catch (Exception ignored) {
                }
            }
        }
    }

    /** Reloads persisted bookmarks/history after another screen cleared them. */
    public void reloadRecords() {
        bookmarks.reload();
        history.reload();
    }

    /** Called by the host when a downloaded file should be retried from the notification or record. */
    public void refreshAfterReturn() {
        if (shown && !destroyed) {
            Tab t = getActive();
            if (t != null && t.webView != null) {
                t.webView.onResume();
            }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Tab management
    // ---------------------------------------------------------------------------------------------

    private Tab getActive() {
        for (Tab t : tabs) {
            if (t.id == activeId) {
                return t;
            }
        }
        return null;
    }

    private Tab findTab(long id) {
        for (Tab t : tabs) {
            if (t.id == id) {
                return t;
            }
        }
        return null;
    }

    private int indexOfActive() {
        for (int i = 0; i < tabs.size(); i++) {
            if (tabs.get(i).id == activeId) {
                return i;
            }
        }
        return -1;
    }

    private void saveSession() {
        if (destroyed) {
            return;
        }
        TabStore.save(getContext(), tabs, Math.max(0, indexOfActive()));
    }

    private void addTab(String url, boolean load) {
        if (tabs.size() >= MAX_TABS) {
            closeOldestNonActive();
        }
        Tab tab = new Tab(nextId++);
        tab.url = url == null ? "" : url;
        tab.title = GitHubLinks.fallbackTitle(tab.url);
        tabs.add(tab);
        activeId = tab.id;
        if (load && !tab.url.isEmpty()) {
            ensureWebView(tab, tab.url);
            attachWebView(tab);
            tab.clearError();
            tab.loading = true;
            tab.initialLoading = true;
            tab.progress = 0;
        }
        updateChrome();
        updateOverlayForTab(tab);
        saveSession();
    }

    private void closeOldestNonActive() {
        Tab victim = null;
        for (Tab t : tabs) {
            if (t.id != activeId) {
                victim = t;
                break;
            }
        }
        if (victim != null) {
            removeTabInternal(victim);
        }
    }

    private void removeTabInternal(Tab t) {
        if (t == null) {
            return;
        }
        tabs.remove(t);
        destroyTabWebView(t);
    }

    private void destroyTabWebView(Tab t) {
        if (t == null) {
            return;
        }
        resetTranslationState(t);
        if (t.webView == null) {
            return;
        }
        WebView wv = t.webView;
        t.webView = null;
        try {
            ViewGroup parent = (ViewGroup) wv.getParent();
            if (parent != null) {
                parent.removeView(wv);
            }
        } catch (Exception ignored) {
        }
        try {
            wv.stopLoading();
            wv.setWebViewClient(new WebViewClient());
            wv.removeAllViews();
            wv.destroy();
        } catch (Exception ignored) {
        }
    }

    private void switchTab(long id, boolean save) {
        Tab target = findTab(id);
        if (target == null || destroyed) {
            return;
        }
        Tab old = getActive();
        if (old != null && old.id != target.id && old.webView != null) {
            old.webView.onPause();
        }
        activeId = target.id;
        if (target.webView == null) {
            ensureWebView(target, target.url.isEmpty() ? HOME : target.url);
        }
        attachWebView(target);
        if (shown && target.webView != null) {
            target.webView.onResume();
            target.webView.resumeTimers();
        }
        updateChrome();
        updateOverlayForTab(target);
        if (save) {
            saveSession();
        }
    }

    private void attachWebView(Tab tab) {
        if (webContainer == null || tab == null || tab.webView == null) {
            return;
        }
        if (tab.webView.getParent() == webContainer) {
            return;
        }
        try {
            ViewGroup parent = (ViewGroup) tab.webView.getParent();
            if (parent != null) {
                parent.removeView(tab.webView);
            }
        } catch (Exception ignored) {
        }
        webContainer.removeAllViews();
        webContainer.addView(tab.webView, 0,
                new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private void loadUrlInTab(Tab tab, String url, boolean makeActive) {
        String target = GitHubLinks.normalizeUrl(url);
        if (makeActive) {
            activeId = tab.id;
        }
        tab.url = target;
        tab.title = GitHubLinks.fallbackTitle(target);
        tab.clearError();
        tab.loading = true;
        tab.initialLoading = true;
        tab.progress = 0;
        resetTranslationState(tab);
        if (tab.webView == null) {
            ensureWebView(tab, target);
        } else {
            tab.webView.loadUrl(target);
        }
        attachWebView(tab);
        updateChrome();
        updateOverlayForTab(tab);
        saveSession();
    }

    private void closeCurrentTab() {
        Tab t = getActive();
        if (t == null) {
            host.closeBrowser();
            return;
        }
        int idx = tabs.indexOf(t);
        boolean wasActive = t.id == activeId;
        removeTabInternal(t);
        if (tabs.isEmpty()) {
            activeId = -1;
            saveSession();
            host.closeBrowser();
            return;
        }
        if (wasActive) {
            Tab next = tabs.get(Math.max(0, Math.min(idx, tabs.size() - 1)));
            activeId = -1;
            switchTab(next.id, true);
        } else {
            saveSession();
            updateChrome();
        }
    }

    private void reloadActive() {
        Tab t = getActive();
        if (t == null) {
            return;
        }
        if (t.webView == null) {
            String target = t.url.isEmpty() ? HOME : t.url;
            t.url = target;
            t.clearError();
            t.loading = true;
            t.initialLoading = true;
            t.progress = 0;
            ensureWebView(t, target);
            attachWebView(t);
            updateChrome();
            updateOverlayForTab(t);
            return;
        }
        String target = t.url.isEmpty() ? HOME : t.url;
        if (!GitHubLinks.isGithubHost(target) && !target.startsWith("http")) {
            target = HOME;
        }
        t.url = target;
        t.clearError();
        t.loading = true;
        t.initialLoading = true;
        t.progress = 0;
        resetTranslationState(t);
        t.webView.loadUrl(target);
        updateChrome();
        updateOverlayForTab(t);
        saveSession();
    }

    // ---------------------------------------------------------------------------------------------
    // WebView creation and chrome updates
    // ---------------------------------------------------------------------------------------------

    private void ensureWebView(Tab tab, String urlToLoad) {
        if (tab.webView != null) {
            return;
        }
        Context c = getContext();
        GitWebView wv = new GitWebView(c);
        wv.setSelectionListener(this::showSelectionTranslationSheet);
        wv.setLayoutParams(new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        wv.setBackgroundColor(ThemeColors.get(c).webBg);
        wv.setOverScrollMode(OVER_SCROLL_NEVER);
        WebSettings s = wv.getSettings();
        if (defaultUa == null) {
            defaultUa = s.getUserAgentString();
        }
        configureSettings(s);
        try {
            // Keep the visible tab's renderer at high priority so scrolling and first paint stay smooth;
            // allow it to be waived when the app goes to background so memory can be reclaimed.
            wv.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, true);
            // Pre-raster tabs that are still attached but temporarily hidden behind the active tab.
            s.setOffscreenPreRaster(true);
        } catch (Throwable ignored) {
        }
        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);
        cm.setAcceptThirdPartyCookies(wv, true);
        wv.setWebViewClient(new GitClient(tab));
        wv.setWebChromeClient(new GitChrome(tab));
        wv.setDownloadListener(new GitDownloadListener(tab));
        tab.webView = wv;
        if (urlToLoad != null && !urlToLoad.isEmpty()) {
            tab.url = urlToLoad;
            tab.title = GitHubLinks.fallbackTitle(urlToLoad);
            wv.loadUrl(urlToLoad);
        }
    }

    private void configureSettings(WebSettings s) {
        Context c = getContext();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setLoadsImagesAutomatically(true);
        s.setJavaScriptCanOpenWindowsAutomatically(true);
        s.setSupportMultipleWindows(true);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        s.setSupportZoom(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(true);
        s.setGeolocationEnabled(false);
        s.setMediaPlaybackRequiresUserGesture(true);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        s.setUserAgentString(desktopMode ? DESKTOP_UA : (defaultUa == null ? s.getUserAgentString() : defaultUa));
        try {
            s.setSafeBrowsingEnabled(true);
        } catch (Throwable ignored) {
        }
        try {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
                WebSettingsCompat.setAlgorithmicDarkeningAllowed(s, true);
            }
        } catch (Throwable ignored) {
        }
    }

    private void updateChrome() {
        if (destroyed || tvAddress == null) {
            return;
        }
        Context c = getContext();
        ThemeColors tc = ThemeColors.get(c);
        Tab t = getActive();
        if (t == null) {
            tvAddress.setText("github.com");
            btnBack.setAlpha(0.55f);
            tvTabBadge.setVisibility(GONE);
            progressBar.setVisibility(INVISIBLE);
            updateTranslateButton(null);
            refreshTranslateBanner();
            return;
        }
        String display = t.url == null || t.url.isEmpty() ? HOME : t.url;
        tvAddress.setText(GitHubLinks.displayUrl(display));
        boolean canBack = t.webView != null && t.webView.canGoBack();
        btnBack.setAlpha(canBack ? 1f : 0.55f);
        btnBack.setImageTintList(android.content.res.ColorStateList.valueOf(tc.textPrimary));

        int count = tabs.size();
        if (count > 1) {
            tvTabBadge.setVisibility(VISIBLE);
            tvTabBadge.setText(count > 9 ? "9+" : String.valueOf(count));
        } else {
            tvTabBadge.setVisibility(GONE);
        }
        boolean showProgress = t.loading && !t.hasError() && t.progress < 100;
        progressBar.setVisibility(showProgress ? VISIBLE : INVISIBLE);
        if (showProgress) {
            progressBar.setProgress(Math.max(0, Math.min(100, t.progress)));
        }
        updateTranslateButton(t);
        refreshTranslateBanner();
    }

    private void updateOverlayForTab(Tab t) {
        if (t == null || t.id != activeId || destroyed) {
            return;
        }
        boolean showError = t.hasError();
        errorScroll.setVisibility(showError ? VISIBLE : GONE);
        boolean showLoading = !showError && t.initialLoading;
        loadingOverlay.setVisibility(showLoading ? VISIBLE : GONE);
        ThemeColors tc = ThemeColors.get(getContext());
        errorScroll.setBackgroundColor(tc.webBg);
        loadingOverlay.setBackgroundColor(tc.webBg);
        webContainer.setBackgroundColor(tc.webBg);
        if (showError) {
            updateErrorOverlay(t);
        }
    }

    private void updateErrorOverlay(Tab t) {
        if (t == null) {
            return;
        }
        ThemeColors tc = ThemeColors.get(getContext());
        tvErrorTitle.setText(errorTitleFor(t.errorCode));
        tvErrorMsg.setText(errorMessageFor(t));
        String host = GitHubLinks.hostOf(t.failedUrl.isEmpty() ? t.url : t.failedUrl);
        tvErrorCode.setText("错误码 " + t.errorCode + (host.isEmpty() ? "" : " · " + host));
        boolean running = VpnState.isRunning();
        btnErrorAccel.setEnabled(!running);
        btnErrorAccel.setText(running ? "直连加速已开启" : "开启直连加速");
        btnErrorAccel.setTextColor(running ? tc.textTertiary : tc.textPrimary);
    }

    private String errorTitleFor(int code) {
        switch (code) {
            case -2:
                return "无法解析域名";
            case -6:
                return "无法连接服务器";
            case -7:
            case -8:
                return "连接超时";
            case -11:
                return "安全连接失败";
            case 502:
            case 503:
            case 504:
                return "GitHub 暂时不可用";
            default:
                return "页面加载失败";
        }
    }

    private String errorMessageFor(Tab tab) {
        int code = tab.errorCode;
        boolean running = VpnState.isRunning();
        String accelHint = running
                ? "直连加速已开启；若仍失败，可切换 DNS 解析服务或更换网络后重试。"
                : "可尝试开启「直连加速」，通过 HTTPS 加密解析绕过 DNS 污染。";
        switch (code) {
            case -2:
                return "当前网络无法解析该域名，可能是 DNS 被污染或网络受限。" + accelHint;
            case -6:
                return "目标服务器拒绝了连接，或当前网络限制了访问。" + accelHint;
            case -7:
            case -8:
                return "网络响应超时，GitHub 当前可能无法稳定访问。" + accelHint;
            case -11:
                return "TLS 安全连接失败。请检查系统时间是否正确，或更换网络后重试。";
            case 502:
            case 503:
            case 504:
                return "GitHub 服务器暂时返回错误（HTTP " + code + "），通常稍后重试即可恢复。";
            default:
                String desc = tab.errorDesc == null || tab.errorDesc.trim().isEmpty()
                        ? "未知错误" : tab.errorDesc.trim();
                return "加载页面时遇到问题（" + desc + "）。" + (running ? "可尝试重新加载或切换网络。" : "可尝试重新加载，或开启直连加速。");
        }
    }

    private boolean isActive(Tab tab) {
        return tab != null && tab.id == activeId;
    }

    private void handleMainFrameError(Tab tab, String url, int code, String desc) {
        if (tab == null || destroyed) {
            return;
        }
        tab.errorCode = code == 0 ? -1 : code;
        tab.errorDesc = desc == null ? "" : desc;
        tab.failedUrl = url == null ? tab.url : url;
        tab.loading = false;
        tab.initialLoading = false;
        tab.progress = 0;
        if (isActive(tab)) {
            updateChrome();
            updateOverlayForTab(tab);
            saveSession();
        }
    }

    private void handleRenderGone(Tab tab) {
        if (tab == null) {
            return;
        }
        resetTranslationState(tab);
        if (tab.webView != null) {
            try {
                ViewGroup parent = (ViewGroup) tab.webView.getParent();
                if (parent != null) {
                    parent.removeView(tab.webView);
                }
            } catch (Exception ignored) {
            }
            try {
                tab.webView.destroy();
            } catch (Exception ignored) {
            }
            tab.webView = null;
        }
        NetworkUtils.toast(getContext(), "页面渲染进程异常，已自动恢复");
        if (tab.id == activeId && !destroyed) {
            String target = tab.url.isEmpty() ? HOME : tab.url;
            tab.clearError();
            tab.initialLoading = true;
            tab.loading = true;
            tab.progress = 0;
            ensureWebView(tab, target);
            attachWebView(tab);
            updateChrome();
            updateOverlayForTab(tab);
        }
    }

    private boolean routeUrl(WebView view, Tab tab, String url) {
        if (url == null || url.isEmpty()) {
            return false;
        }
        String lower = url.toLowerCase(java.util.Locale.ROOT);
        if (lower.startsWith("http://")) {
            view.loadUrl("https://" + url.substring(7));
            return true;
        }
        if (lower.startsWith("https://") || lower.startsWith("about:blank")) {
            return false;
        }
        if (lower.startsWith("javascript:") || lower.startsWith("blob:") || lower.startsWith("data:")) {
            return false;
        }
        NetworkUtils.openExternal(getContext(), url);
        return true;
    }

    private String currentUrl() {
        Tab t = getActive();
        if (t == null) {
            return HOME;
        }
        return t.url == null || t.url.isEmpty() ? HOME : t.url;
    }

    // ---------------------------------------------------------------------------------------------
    // WebView clients
    // ---------------------------------------------------------------------------------------------

    private final class GitClient extends WebViewClient {
        private final Tab tab;

        GitClient(Tab tab) {
            this.tab = tab;
        }

        @Override
        public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
            String url = request.getUrl() == null ? null : request.getUrl().toString();
            return routeUrl(view, tab, url);
        }

        @Override
        public void onPageStarted(WebView view, String url, android.graphics.Bitmap favicon) {
            if (destroyed) {
                return;
            }
            if (tab.id != activeId && findTab(tab.id) != null) {
                switchTab(tab.id, true);
            }
            if (url != null && !url.equals("about:blank") && !url.isEmpty()) {
                tab.url = url;
                tab.title = GitHubLinks.fallbackTitle(url);
            }
            tab.clearError();
            tab.loading = true;
            tab.initialLoading = true;
            tab.progress = 0;
            tab.hasLoadedOnce = true;
            resetTranslationState(tab);
            if (isActive(tab)) {
                updateChrome();
                updateOverlayForTab(tab);
            }
        }

        @Override
        public void onPageFinished(WebView view, String url) {
            if (destroyed) {
                return;
            }
            tab.loading = false;
            tab.initialLoading = false;
            tab.progress = 100;
            String finalUrl = view.getUrl();
            if (finalUrl == null || finalUrl.isEmpty() || finalUrl.equals("about:blank")) {
                if (url != null && !url.equals("about:blank")) {
                    finalUrl = url;
                }
            }
            if (tab.url.isEmpty() && (finalUrl == null || finalUrl.equals("about:blank"))) {
                // A popup window that never navigated: give it the home page instead of a blank screen.
                loadUrlInTab(tab, HOME, tab.id == activeId);
                return;
            }
            if (finalUrl != null && finalUrl.startsWith("http")) {
                tab.url = finalUrl;
            }
            if (!tab.hasError()) {
                String title = view.getTitle();
                tab.title = GitHubLinks.cleanTitle(title, tab.url);
                if (GitHubLinks.isRecordable(tab.url)) {
                    history.add(tab.title, tab.url);
                }
            }
            if (isActive(tab)) {
                updateChrome();
                updateOverlayForTab(tab);
            }
            saveSession();
            maybeAutoTranslate(tab, view);
        }

        @Override
        public void doUpdateVisitedHistory(WebView view, String url, boolean isReload) {
            if (url != null && url.startsWith("http")) {
                tab.url = url;
                if (isActive(tab)) {
                    updateChrome();
                }
            }
        }

        @Override
        public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
            if (request == null || !request.isForMainFrame()) {
                return;
            }
            String failed = request.getUrl() == null ? tab.url : request.getUrl().toString();
            String desc = error == null || error.getDescription() == null ? "" : error.getDescription().toString();
            int code = error == null ? -1 : error.getErrorCode();
            handleMainFrameError(tab, failed, code, desc);
        }

        @Override
        public void onReceivedHttpError(WebView view, WebResourceRequest request, WebResourceResponse errorResponse) {
            if (request == null || !request.isForMainFrame() || errorResponse == null) {
                return;
            }
            int status = errorResponse.getStatusCode();
            if (status >= 500) {
                String failed = request.getUrl() == null ? tab.url : request.getUrl().toString();
                handleMainFrameError(tab, failed, status, "HTTP " + status);
            }
        }

        @Override
        public void onReceivedSslError(WebView view, SslErrorHandler handler, SslError error) {
            handler.cancel();
            if (tab.loading) {
                handleMainFrameError(tab, tab.url, -11, "SSL handshake failed");
            }
        }

        @Override
        public boolean onRenderProcessGone(WebView view, android.webkit.RenderProcessGoneDetail detail) {
            handleRenderGone(tab);
            return true;
        }
    }

    private final class GitChrome extends WebChromeClient {
        private final Tab tab;

        GitChrome(Tab tab) {
            this.tab = tab;
        }

        @Override
        public void onProgressChanged(WebView view, int newProgress) {
            tab.progress = Math.max(0, Math.min(100, newProgress));
            if (newProgress >= 100) {
                tab.loading = false;
                tab.initialLoading = false;
            } else {
                tab.loading = true;
                if (newProgress >= 55) {
                    tab.initialLoading = false;
                }
            }
            if (isActive(tab) && !destroyed) {
                boolean showProgress = tab.loading && !tab.hasError() && tab.progress < 100;
                progressBar.setVisibility(showProgress ? VISIBLE : INVISIBLE);
                if (showProgress) {
                    progressBar.setProgress(tab.progress);
                }
                if (!tab.hasError() && !tab.initialLoading) {
                    loadingOverlay.setVisibility(GONE);
                }
            }
        }

        @Override
        public void onReceivedTitle(WebView view, String title) {
            if (title != null && !title.trim().isEmpty()) {
                tab.title = GitHubLinks.cleanTitle(title, tab.url);
                if (isActive(tab)) {
                    updateChrome();
                }
            }
        }

        @Override
        public boolean onCreateWindow(WebView view, boolean isDialog, boolean isUserGesture, Message resultMsg) {
            if (resultMsg == null || !(resultMsg.obj instanceof WebView.WebViewTransport)) {
                return false;
            }
            if (tabs.size() >= MAX_TABS) {
                closeOldestNonActive();
            }
            Tab popup = new Tab(nextId++);
            popup.url = "";
            popup.title = "新标签页";
            popup.initialLoading = true;
            popup.loading = true;
            tabs.add(popup);
            ensureWebView(popup, "");
            popup.webView.setWebChromeClient(new GitChrome(popup));
            WebView.WebViewTransport transport = (WebView.WebViewTransport) resultMsg.obj;
            transport.setWebView(popup.webView);
            resultMsg.sendToTarget();
            return true;
        }

        @Override
        public boolean onShowFileChooser(WebView webView, ValueCallback<Uri[]> filePathCallback,
                                         FileChooserParams fileChooserParams) {
            if (pendingFileCallback != null) {
                try {
                    pendingFileCallback.onReceiveValue(null);
                } catch (Exception ignored) {
                }
            }
            pendingFileCallback = filePathCallback;
            final ValueCallback<Uri[]> expected = filePathCallback;
            host.pickFile(fileChooserParams, uris -> {
                if (pendingFileCallback != expected) {
                    return;
                }
                pendingFileCallback = null;
                try {
                    if (filePathCallback != null) {
                        filePathCallback.onReceiveValue(uris);
                    }
                } catch (Exception ignored) {
                }
            });
            return true;
        }

        @Override
        public void onPermissionRequest(android.webkit.PermissionRequest request) {
            if (request != null) {
                request.deny();
            }
        }
    }

    private final class GitDownloadListener implements DownloadListener {
        private final Tab tab;

        GitDownloadListener(Tab tab) {
            this.tab = tab;
        }

        @Override
        public void onDownloadStart(String url, String userAgent, String contentDisposition,
                                    String mimetype, long contentLength) {
            if (url == null || url.isEmpty()) {
                return;
            }
            String lower = url.toLowerCase(java.util.Locale.ROOT);
            if (lower.startsWith("blob:") || lower.startsWith("data:")) {
                NetworkUtils.toast(getContext(), "此下载暂不支持，可长按链接选择在系统浏览器打开");
                return;
            }
            if (!lower.startsWith("http")) {
                NetworkUtils.toast(getContext(), "不支持的下载链接");
                return;
            }
            final String target = GitHubLinks.normalizeUrl(url);
            final String ua = userAgent;
            final String disposition = contentDisposition;
            final String mime = mimetype;
            host.ensureLegacyStoragePermission(() -> startDownload(tab, target, ua, disposition, mime));
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Downloads
    // ---------------------------------------------------------------------------------------------

    private void startDownload(Tab tab, String url, String userAgent, String contentDisposition, String mimetype) {
        Context c = getContext();
        if (c == null) {
            return;
        }
        String guessed = URLUtil.guessFileName(url, contentDisposition, mimetype);
        String fileName = sanitizeFileName(guessed);
        boolean useGateway = AppPrefs.isGatewayEnabled(c) && GitHubLinks.isAcceleratableDownload(url);
        String finalUrl = useGateway ? GitHubLinks.gatewayUrl(AppPrefs.getGatewayUrl(c), url) : url;
        try {
            DownloadManager dm = (DownloadManager) c.getSystemService(Context.DOWNLOAD_SERVICE);
            if (dm == null) {
                NetworkUtils.toast(c, "系统下载服务不可用");
                return;
            }
            DownloadManager.Request req = new DownloadManager.Request(Uri.parse(finalUrl));
            if (mimetype != null && !mimetype.trim().isEmpty()) {
                req.setMimeType(mimetype);
            }
            String ua = userAgent;
            if (ua == null || ua.trim().isEmpty()) {
                ua = desktopMode ? DESKTOP_UA : (defaultUa != null ? defaultUa : "Mozilla/5.0");
            }
            req.addRequestHeader("User-Agent", ua);
            if (!useGateway) {
                try {
                    String cookie = CookieManager.getInstance().getCookie(url);
                    if (cookie != null && !cookie.isEmpty()) {
                        req.addRequestHeader("Cookie", cookie);
                    }
                } catch (Exception ignored) {
                }
                if (tab != null && tab.url != null && tab.url.startsWith("http")) {
                    req.addRequestHeader("Referer", tab.url);
                }
            }
            req.setTitle(fileName);
            req.setDescription(useGateway ? "GitPocket · 加速网关下载" : "GitPocket 下载");
            req.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            req.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName);
            req.setAllowedOverMetered(true);
            req.setAllowedOverRoaming(false);
            long id = dm.enqueue(req);
            downloads.add(new DownloadRecord(id, url, fileName, System.currentTimeMillis(), useGateway));
            NetworkUtils.toast(c, (useGateway ? "已通过加速网关开始下载：" : "已开始下载：") + fileName);
        } catch (Exception e) {
            String msg = e.getMessage() == null ? "" : e.getMessage();
            if (msg.length() > 40) {
                msg = msg.substring(0, 40) + "…";
            }
            NetworkUtils.toast(c, "下载失败" + (msg.isEmpty() ? "" : "：" + msg));
        }
    }

    private String sanitizeFileName(String name) {
        String n = name == null ? "" : name.trim();
        n = n.replaceAll("[\\\\/:*?\"<>|\\x00-\\x1F]", "_");
        while (n.startsWith(".")) {
            n = n.substring(1);
        }
        if (n.isEmpty()) {
            n = "download.bin";
        }
        if (n.length() > 120) {
            int dot = n.lastIndexOf('.');
            String ext = dot > 0 && dot > n.length() - 10 ? n.substring(dot) : "";
            n = n.substring(0, 120 - ext.length()) + ext;
        }
        return n;
    }

    private void retryDownload(DownloadRecord record) {
        if (record == null) {
            return;
        }
        startDownload(null, record.sourceUrl, null, null, null);
    }

    // ---------------------------------------------------------------------------------------------
    // English → Chinese translation
    // ---------------------------------------------------------------------------------------------

    private void resetTranslationState(Tab tab) {
        if (tab == null) {
            return;
        }
        tab.translateToken++;
        tab.translating = false;
        tab.translated = false;
        tab.translateTruncated = false;
        tab.autoTranslateHandled = false;
        tab.translateTotal = 0;
        tab.translateProgress = 0;
    }

    private String pageScript() {
        if (pageScript == null) {
            try (InputStream in = getContext().getAssets().open("translate.js")) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[4096];
                int n;
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                }
                pageScript = out.toString("UTF-8");
            } catch (Throwable t) {
                pageScript = "";
            }
        }
        return pageScript;
    }

    private void maybeAutoTranslate(final Tab tab, final WebView loadedView) {
        if (destroyed || tab == null || tab.hasError() || tab.autoTranslateHandled) {
            return;
        }
        if (!AppPrefs.isAutoTranslateEnabled(getContext())) {
            return;
        }
        if (tab.url == null || !tab.url.startsWith("http")) {
            return;
        }
        tab.autoTranslateHandled = true;
        final String pageUrl = tab.url;
        mainHandler.postDelayed(() -> {
            if (destroyed || tab.webView != loadedView) {
                return;
            }
            if (tab.loading || tab.hasError() || tab.translated || tab.translating) {
                return;
            }
            if (!pageUrl.equals(tab.url)) {
                return;
            }
            startPageTranslation(tab);
        }, 420);
    }

    private void onTranslateButtonClick() {
        if (destroyed) {
            return;
        }
        Tab t = getActive();
        if (t == null) {
            return;
        }
        if (t.translating) {
            NetworkUtils.toast(getContext(), "正在翻译，请稍候…");
            return;
        }
        if (t.translated) {
            restorePageTranslation(t);
            return;
        }
        if (t.webView == null || t.hasError()) {
            NetworkUtils.toast(getContext(), "页面尚未就绪，请稍后再试");
            return;
        }
        if (t.loading) {
            NetworkUtils.toast(getContext(), "页面加载中，请稍候再翻译");
            return;
        }
        startPageTranslation(t);
    }

    private void startPageTranslation(final Tab tab) {
        if (destroyed || tab == null) {
            return;
        }
        final WebView wv = tab.webView;
        if (wv == null || tab.hasError() || tab.translating || tab.translated) {
            return;
        }
        final String script = pageScript();
        if (script == null || script.isEmpty()) {
            showTranslationError(tab, "翻译脚本缺失，无法翻译此页面");
            return;
        }
        final int token = ++tab.translateToken;
        tab.translating = true;
        tab.translateTruncated = false;
        tab.translateTotal = 0;
        tab.translateProgress = 0;
        refreshTranslateBanner();
        updateTranslateButton(tab);
        String js = script + ";\n(function(){try{return window.__gpTranslator.collect();}"
                + "catch(e){return JSON.stringify({error:String(e)});}})()";
        try {
            wv.evaluateJavascript(js, raw -> onTranslateCollected(tab, wv, token, raw));
        } catch (Throwable e) {
            failPageTranslation(tab, token, "无法读取页面内容，请刷新后重试");
        }
    }

    private void onTranslateCollected(final Tab tab, final WebView wv, final int token, String raw) {
        if (destroyed || tab.translateToken != token || tab.webView != wv) {
            return;
        }
        String json = decodeJsString(raw);
        if (json.isEmpty()) {
            failPageTranslation(tab, token, "未能读取页面文字，请刷新后重试");
            return;
        }
        JSONObject obj;
        try {
            obj = new JSONObject(json);
        } catch (Throwable e) {
            failPageTranslation(tab, token, "解析页面文字失败，请刷新后重试");
            return;
        }
        if (obj.has("error")) {
            failPageTranslation(tab, token, "解析页面文字失败，请刷新后重试");
            return;
        }
        JSONArray segments = obj.optJSONArray("segments");
        if (segments == null || segments.length() == 0) {
            tab.translating = false;
            tab.translateTotal = 0;
            tab.translateProgress = 0;
            if (isActive(tab)) {
                refreshTranslateBanner();
                updateTranslateButton(tab);
                NetworkUtils.toast(getContext(), "当前页面没有需要翻译的英文内容");
            }
            return;
        }
        tab.translateTruncated = obj.optBoolean("truncated", false);
        final List<String> texts = new ArrayList<>();
        for (int i = 0; i < segments.length(); i++) {
            texts.add(segments.optString(i, ""));
        }
        tab.translateTotal = texts.size();
        tab.translateProgress = 0;
        if (isActive(tab)) {
            refreshTranslateBanner();
        }
        translateEngine.translateAsync(texts, new TranslateEngine.Listener() {
            @Override
            public void onProgress(int done, int total) {
                if (destroyed || tab.translateToken != token) {
                    return;
                }
                tab.translateProgress = done;
                tab.translateTotal = total;
                if (isActive(tab)) {
                    refreshTranslateBanner();
                }
            }

            @Override
            public void onSuccess(List<String> translations, String provider) {
                if (destroyed || tab.translateToken != token || tab.webView != wv) {
                    return;
                }
                applyPageTranslation(tab, wv, token, translations);
            }

            @Override
            public void onError(TranslateException error) {
                if (destroyed || tab.translateToken != token) {
                    return;
                }
                String message = error == null || TextUtils.isEmpty(error.getMessage())
                        ? "翻译失败，请检查网络后重试" : error.getMessage();
                failPageTranslation(tab, token, message);
            }
        });
    }

    private void applyPageTranslation(final Tab tab, final WebView wv, final int token,
                                      List<String> translations) {
        JSONArray arr = new JSONArray();
        if (translations != null) {
            for (String s : translations) {
                arr.put(s == null ? "" : s);
            }
        }
        String js = "(function(){try{if(!window.__gpTranslator)return 0;return window.__gpTranslator.apply("
                + JSONObject.quote(arr.toString()) + ");}catch(e){return 0;}})()";
        try {
            wv.evaluateJavascript(js, raw -> {
                if (destroyed || tab.translateToken != token || tab.webView != wv) {
                    return;
                }
                String result = decodeJsString(raw);
                tab.translating = false;
                tab.translateTotal = 0;
                tab.translateProgress = 0;
                if ("1".equals(result)) {
                    tab.translated = true;
                    if (isActive(tab)) {
                        refreshTranslateBanner();
                        updateTranslateButton(tab);
                        NetworkUtils.toast(getContext(), tab.translateTruncated
                                ? "页面文字较多，已翻译前面的内容"
                                : "已翻译为中文 · 点地址栏「译」可恢复原文");
                    }
                } else {
                    tab.translated = false;
                    if (isActive(tab)) {
                        refreshTranslateBanner();
                        updateTranslateButton(tab);
                        NetworkUtils.toast(getContext(), "页面内容已变化，请重新点击「译」");
                    }
                }
            });
        } catch (Throwable e) {
            failPageTranslation(tab, token, "应用译文失败，请重试");
        }
    }

    private void restorePageTranslation(final Tab tab) {
        if (destroyed || tab == null) {
            return;
        }
        final WebView wv = tab.webView;
        tab.translateToken++;
        tab.translating = false;
        tab.translateTotal = 0;
        tab.translateProgress = 0;
        tab.translated = false;
        if (wv != null) {
            String js = "(function(){try{if(!window.__gpTranslator)return 0;"
                    + "return window.__gpTranslator.restore();}catch(e){return 0;}})()";
            try {
                wv.evaluateJavascript(js, null);
            } catch (Throwable ignored) {
            }
        }
        if (isActive(tab)) {
            refreshTranslateBanner();
            updateTranslateButton(tab);
            NetworkUtils.toast(getContext(), "已恢复英文原文");
        }
    }

    private void cancelPageTranslation() {
        Tab t = getActive();
        if (t == null || !t.translating) {
            return;
        }
        t.translateToken++;
        t.translating = false;
        t.translateTotal = 0;
        t.translateProgress = 0;
        refreshTranslateBanner();
        updateTranslateButton(t);
        NetworkUtils.toast(getContext(), "已取消翻译");
    }

    private void failPageTranslation(Tab tab, int token, String message) {
        if (destroyed || tab == null || tab.translateToken != token) {
            return;
        }
        tab.translating = false;
        tab.translateTotal = 0;
        tab.translateProgress = 0;
        if (isActive(tab)) {
            refreshTranslateBanner();
            updateTranslateButton(tab);
            showTranslationError(tab, message);
        }
    }

    private void showTranslationError(final Tab tab, String message) {
        if (destroyed || tab == null || !isActive(tab)) {
            return;
        }
        try {
            new MaterialAlertDialogBuilder(getContext())
                    .setTitle("翻译失败")
                    .setMessage(message)
                    .setNegativeButton("关闭", null)
                    .setPositiveButton("重试", (d, w) -> {
                        if (!destroyed && !tab.translating && !tab.translated) {
                            startPageTranslation(tab);
                        }
                    })
                    .show();
        } catch (Throwable e) {
            NetworkUtils.toast(getContext(), message);
        }
    }

    private void updateTranslateButton(Tab t) {
        if (btnTranslate == null) {
            return;
        }
        Context c = getContext();
        if (c == null) {
            return;
        }
        ThemeColors tc = ThemeColors.get(c);
        boolean translated = t != null && t.translated;
        boolean busy = t != null && t.translating;
        if (translated) {
            btnTranslate.setText("译");
            btnTranslate.setTextColor(tc.dark ? 0xFF081120 : Color.WHITE);
            btnTranslate.setBackground(Ui.rippleRound(tc.accent, Ui.dpF(c, 14), 0, 0, 0x40FFFFFF));
            btnTranslate.setAlpha(1f);
            btnTranslate.setContentDescription("显示英文原文");
        } else {
            btnTranslate.setText(busy ? "…" : "译");
            btnTranslate.setTextColor(tc.accent);
            btnTranslate.setBackground(Ui.rippleRound(tc.accentSoft, Ui.dpF(c, 14),
                    Math.max(1, Ui.dp(c, 1)), Ui.alpha(tc.accent, 0.28f), Ui.alpha(tc.accent, 0.20f)));
            btnTranslate.setAlpha(busy ? 0.7f : 1f);
            btnTranslate.setContentDescription(busy ? "正在翻译" : "翻译为中文");
        }
    }

    private void refreshTranslateBanner() {
        if (translateBanner == null) {
            return;
        }
        if (destroyed) {
            translateBanner.setVisibility(GONE);
            return;
        }
        Tab t = getActive();
        if (t == null || !t.translating) {
            translateBanner.setVisibility(GONE);
            return;
        }
        translateBanner.setVisibility(VISIBLE);
        if (tvTranslateStatus != null) {
            if (t.translateTotal <= 0) {
                tvTranslateStatus.setText("正在提取英文内容…");
            } else {
                int done = Math.min(Math.max(0, t.translateProgress), t.translateTotal);
                tvTranslateStatus.setText("正在翻译 " + done + "/" + t.translateTotal + "…");
            }
        }
    }

    private void showSelectionTranslationSheet(String text) {
        if (destroyed) {
            return;
        }
        String trimmed = text == null ? "" : text.trim();
        if (trimmed.isEmpty()) {
            NetworkUtils.toast(getContext(), "未获取到选中文字，请重新长按选择");
            return;
        }
        if (trimmed.length() > 6000) {
            NetworkUtils.toast(getContext(), "选中文字较长，建议使用整页翻译");
            return;
        }
        TextTranslatorSheet.showSelection(getContext(), trimmed, bottomInset);
    }

    private static String decodeJsString(String raw) {
        if (raw == null) {
            return "";
        }
        String s = raw.trim();
        if (s.isEmpty() || "null".equals(s) || "undefined".equals(s)) {
            return "";
        }
        try {
            Object parsed = new JSONTokener(s).nextValue();
            if (parsed instanceof String) {
                return (String) parsed;
            }
            if (parsed == JSONObject.NULL) {
                return "";
            }
            return String.valueOf(parsed);
        } catch (Throwable t) {
            return "";
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Sheets: address, tabs, menu, downloads
    // ---------------------------------------------------------------------------------------------

    private void dismissActiveSheet() {
        if (activeSheet != null) {
            try {
                activeSheet.dismiss();
            } catch (Exception ignored) {
            }
            activeSheet = null;
        }
    }

    private void presentSheet(BottomSheetDialog dialog, View content, boolean expand, boolean keyboard) {
        dialog.setContentView(content);
        dialog.setOnShowListener(d -> {
            Ui.styleSheet(dialog, expand);
            if (keyboard && dialog.getWindow() != null) {
                dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                        | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
            }
        });
        dialog.setOnDismissListener(d -> {
            if (activeSheet == dialog) {
                activeSheet = null;
            }
        });
        activeSheet = dialog;
        dialog.show();
        Ui.styleSheet(dialog, expand);
    }

    private LinearLayout newSheetRoot(Context c) {
        LinearLayout root = Ui.sheetRoot(c);
        root.setPadding(Ui.dp(c, 20), Ui.dp(c, 10), Ui.dp(c, 20), Ui.dp(c, 24) + bottomInset);
        return root;
    }

    private LinearLayout sheetHeader(Context c, String title, String rightText, View.OnClickListener onRight, Runnable onClose) {
        ThemeColors tc = ThemeColors.get(c);
        LinearLayout row = Ui.row(c);
        row.addView(Ui.bold(c, title, 18f, tc.textPrimary), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (rightText != null) {
            TextView action = Ui.text(c, rightText, 12.5f, tc.accent, true);
            action.setPadding(Ui.dp(c, 8), Ui.dp(c, 8), Ui.dp(c, 2), Ui.dp(c, 8));
            action.setOnClickListener(onRight);
            row.addView(action);
        }
        if (onClose != null) {
            ImageView close = Ui.iconButton(c, R.drawable.ic_close, 34, 18, tc.textSecondary,
                    Ui.alpha(tc.textSecondary, 0.12f), "关闭");
            close.setOnClickListener(v -> onClose.run());
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(Ui.dp(c, 34), Ui.dp(c, 34));
            clp.leftMargin = Ui.dp(c, 4);
            row.addView(close, clp);
        }
        return row;
    }

    private EditText sheetInput(Context c, String text, String hint) {
        ThemeColors tc = ThemeColors.get(c);
        EditText input = new EditText(c);
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        input.setImeOptions(EditorInfo.IME_ACTION_GO);
        input.setText(text == null ? "" : text);
        input.setHint(hint);
        input.setHintTextColor(tc.textTertiary);
        input.setTextColor(tc.textPrimary);
        input.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        input.setBackground(Ui.round(tc.inputFill, Ui.dpF(c, 16), Math.max(1, Ui.dp(c, 1)), tc.glassStroke));
        input.setPadding(Ui.dp(c, 14), Ui.dp(c, 13), Ui.dp(c, 14), Ui.dp(c, 13));
        return input;
    }

    private void showAddressSheet() {
        if (destroyed) {
            return;
        }
        final Context c = getContext();
        final ThemeColors tc = ThemeColors.get(c);
        final BottomSheetDialog dialog = new BottomSheetDialog(c);
        LinearLayout root = newSheetRoot(c);
        root.addView(sheetHeader(c, "打开链接", null, null, dialog::dismiss));
        TextView hint = Ui.text(c, "输入网址，或直接输入关键词搜索 GitHub 仓库", 11.5f, tc.textSecondary, false);
        LinearLayout.LayoutParams hintLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hintLp.topMargin = Ui.dp(c, 6);
        root.addView(hint, hintLp);

        String current = currentUrl();
        final EditText input = sheetInput(c, current, "github.com 或 搜索关键词");
        LinearLayout.LayoutParams inputLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        inputLp.topMargin = Ui.dp(c, 12);
        root.addView(input, inputLp);

        GradientPillButton go = new GradientPillButton(c);
        go.setPrimary(true);
        go.setText("前往");
        LinearLayout.LayoutParams goLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(c, 50));
        goLp.topMargin = Ui.dp(c, 12);
        root.addView(go, goLp);

        // Quick targets
        LinearLayout quickLabel = Ui.row(c);
        TextView ql = Ui.text(c, "快捷入口", 11.5f, tc.textTertiary, true);
        LinearLayout.LayoutParams qlBoxLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        qlBoxLp.topMargin = Ui.dp(c, 16);
        quickLabel.addView(ql);
        root.addView(quickLabel, qlBoxLp);

        android.widget.HorizontalScrollView hs = new android.widget.HorizontalScrollView(c);
        hs.setHorizontalScrollBarEnabled(false);
        hs.setOverScrollMode(OVER_SCROLL_NEVER);
        LinearLayout chips = Ui.row(c);
        chips.setPadding(0, Ui.dp(c, 8), Ui.dp(c, 8), Ui.dp(c, 2));
        String[][] quick = {
                {"GitHub 首页", HOME},
                {"Trending", GitHubLinks.TRENDING},
                {"Explore", GitHubLinks.EXPLORE},
                {"Issues", GitHubLinks.ISSUES},
                {"Pull Requests", GitHubLinks.PULLS},
                {"我的 Star", GitHubLinks.STARS},
        };
        for (String[] q : quick) {
            TextView chip = Ui.text(c, q[0], 12.5f, tc.textPrimary, true);
            chip.setPadding(Ui.dp(c, 13), Ui.dp(c, 8), Ui.dp(c, 13), Ui.dp(c, 8));
            chip.setBackground(Ui.rippleRound(tc.chipFill, Ui.dpF(c, 18), Math.max(1, Ui.dp(c, 1)),
                    tc.glassStrokeSoft, Ui.alpha(tc.accent, 0.12f)));
            chip.setClickable(true);
            chip.setFocusable(true);
            chip.setOnClickListener(v -> {
                dialog.dismiss();
                submitAddress(q[1]);
            });
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.rightMargin = Ui.dp(c, 8);
            chips.addView(chip, clp);
        }
        hs.addView(chips, new android.widget.HorizontalScrollView.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(hs, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        final Runnable submit = () -> {
            String raw = input.getText() == null ? "" : input.getText().toString();
            String url = GitHubLinks.normalizeInput(raw);
            if (url == null) {
                NetworkUtils.toast(c, "请输入网址或搜索关键词");
                return;
            }
            dialog.dismiss();
            submitAddress(url);
        };
        go.setOnClickListener(v -> submit.run());
        input.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_DONE || actionId == EditorInfo.IME_ACTION_SEARCH) {
                submit.run();
                return true;
            }
            return false;
        });

        presentSheet(dialog, root, true, true);
        input.post(() -> {
            if (dialog.isShowing()) {
                input.requestFocus();
                input.setSelection(0, input.getText() == null ? 0 : input.getText().length());
            }
        });
    }

    private void submitAddress(String url) {
        NetworkUtils.hideKeyboard(getContext() instanceof Activity ? (Activity) getContext() : null);
        Tab t = getActive();
        if (t == null) {
            addTab(url, true);
        } else {
            loadUrlInTab(t, url, true);
        }
    }

    private void showTabsSheet() {
        if (destroyed) {
            return;
        }
        final Context c = getContext();
        final ThemeColors tc = ThemeColors.get(c);
        final BottomSheetDialog dialog = new BottomSheetDialog(c);
        final LinearLayout root = newSheetRoot(c);
        final TextView countView = Ui.text(c, "", 11.5f, tc.textSecondary, false);
        final LinearLayout headerRow = Ui.row(c);
        headerRow.addView(Ui.bold(c, "标签页", 18f, tc.textPrimary));
        LinearLayout.LayoutParams countLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        countLp.leftMargin = Ui.dp(c, 8);
        headerRow.addView(countView, countLp);
        ImageView close = Ui.iconButton(c, R.drawable.ic_close, 34, 18, tc.textSecondary,
                Ui.alpha(tc.textSecondary, 0.12f), "关闭");
        close.setOnClickListener(v -> dialog.dismiss());
        headerRow.addView(close);
        root.addView(headerRow, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        ScrollView scroll = new ScrollView(c);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(OVER_SCROLL_NEVER);
        final LinearLayout list = Ui.column(c);
        list.setPadding(0, Ui.dp(c, 10), 0, Ui.dp(c, 4));
        scroll.addView(list, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams scrollLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        root.addView(scroll, scrollLp);

        GradientPillButton newTab = new GradientPillButton(c);
        newTab.setPrimary(true);
        newTab.setText("新建标签页");
        newTab.setOnClickListener(v -> {
            dialog.dismiss();
            if (!destroyed) {
                addTab(HOME, true);
            }
        });
        LinearLayout.LayoutParams ntLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(c, 50));
        ntLp.topMargin = Ui.dp(c, 12);
        root.addView(newTab, ntLp);

        final Runnable[] refreshRef = new Runnable[1];
        refreshRef[0] = () -> {
            list.removeAllViews();
            if (tabs.isEmpty()) {
                dialog.dismiss();
                host.closeBrowser();
                return;
            }
            countView.setText("共 " + tabs.size() + " 个 · 最多 " + MAX_TABS + " 个");
            for (final Tab tab : new ArrayList<>(tabs)) {
                final boolean isActiveTab = tab.id == activeId;
                LinearLayout row = Ui.row(c);
                row.setPadding(Ui.dp(c, 11), Ui.dp(c, 10), Ui.dp(c, 6), Ui.dp(c, 10));
                row.setClickable(true);
                row.setFocusable(true);
                int fill = isActiveTab ? tc.accentSoft : tc.inputFill;
                int stroke = isActiveTab ? Ui.alpha(tc.accent, 0.34f) : tc.glassStrokeSoft;
                row.setBackground(Ui.rippleRound(fill, Ui.dpF(c, 16), Math.max(1, Ui.dp(c, 1)), stroke, Ui.alpha(tc.accent, 0.12f)));

                String badgeSeed = tab.url == null || tab.url.isEmpty() ? HOME : tab.url;
                TextView badge = Ui.text(c, GitHubLinks.siteInitial(badgeSeed), 14f, Color.WHITE, true);
                badge.setGravity(Gravity.CENTER);
                badge.setBackground(Ui.badgeGradient(tc, badgeSeed, Ui.dpF(c, 11)));
                row.addView(badge, new LinearLayout.LayoutParams(Ui.dp(c, 32), Ui.dp(c, 32)));

                LinearLayout col = Ui.column(c);
                TextView title = Ui.text(c, tab.title == null || tab.title.isEmpty() ? GitHubLinks.fallbackTitle(tab.url) : tab.title,
                        13.5f, tc.textPrimary, true);
                title.setSingleLine(true);
                title.setEllipsize(TextUtils.TruncateAt.END);
                col.addView(title);
                TextView url = Ui.text(c, GitHubLinks.displayUrl(tab.url == null || tab.url.isEmpty() ? HOME : tab.url),
                        11f, isActiveTab ? tc.accent : tc.textTertiary, false);
                url.setSingleLine(true);
                url.setEllipsize(TextUtils.TruncateAt.END);
                LinearLayout.LayoutParams urlLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                urlLp.topMargin = Ui.dp(c, 3);
                col.addView(url, urlLp);
                LinearLayout.LayoutParams colLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                colLp.leftMargin = Ui.dp(c, 10);
                row.addView(col, colLp);

                ImageView closeTab = Ui.iconButton(c, R.drawable.ic_close, 34, 17, tc.textTertiary,
                        Ui.alpha(tc.textTertiary, 0.14f), "关闭标签页");
                closeTab.setOnClickListener(v -> {
                    int idx = tabs.indexOf(tab);
                    if (idx < 0) {
                        return;
                    }
                    boolean wasActive = tab.id == activeId;
                    removeTabInternal(tab);
                    if (tabs.isEmpty()) {
                        activeId = -1;
                        saveSession();
                        dialog.dismiss();
                        host.closeBrowser();
                        return;
                    }
                    if (wasActive) {
                        Tab next = tabs.get(Math.max(0, Math.min(idx, tabs.size() - 1)));
                        activeId = -1;
                        switchTab(next.id, true);
                    } else {
                        updateChrome();
                        saveSession();
                    }
                    refreshRef[0].run();
                });
                row.addView(closeTab);

                row.setOnClickListener(v -> {
                    dialog.dismiss();
                    if (tab.id != activeId) {
                        switchTab(tab.id, true);
                    }
                });
                LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                rowLp.bottomMargin = Ui.dp(c, 8);
                list.addView(row, rowLp);
            }
        };
        refreshRef[0].run();

        presentSheet(dialog, root, true, false);
    }

    private void showMenuSheet() {
        if (destroyed) {
            return;
        }
        final Tab t = getActive();
        if (t == null) {
            return;
        }
        final Context c = getContext();
        final ThemeColors tc = ThemeColors.get(c);
        final String pageUrl = currentUrl();
        final BottomSheetDialog dialog = new BottomSheetDialog(c);
        LinearLayout root = newSheetRoot(c);
        root.addView(sheetHeader(c, "页面菜单", null, null, dialog::dismiss));
        TextView hostView = Ui.text(c, GitHubLinks.displayUrl(pageUrl), 11.5f, tc.textSecondary, false);
        hostView.setSingleLine(true);
        hostView.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams hostLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hostLp.topMargin = Ui.dp(c, 5);
        root.addView(hostView, hostLp);

        LinearLayout list = Ui.column(c);
        LinearLayout.LayoutParams listLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        listLp.topMargin = Ui.dp(c, 10);
        root.addView(list, listLp);

        boolean bookmarked = bookmarks.contains(pageUrl);

        if (t.translating) {
            list.addView(menuRow(c, R.drawable.ic_translate, "取消翻译", "翻译中", true, v -> {
                dialog.dismiss();
                cancelPageTranslation();
            }));
        } else if (t.translated) {
            list.addView(menuRow(c, R.drawable.ic_translate, "显示英文原文", "已翻译", true, v -> {
                dialog.dismiss();
                restorePageTranslation(t);
            }));
        } else {
            list.addView(menuRow(c, R.drawable.ic_translate, "翻译此页为中文", null, false, v -> {
                dialog.dismiss();
                if (t.loading) {
                    NetworkUtils.toast(c, "页面加载中，请稍候再翻译");
                } else {
                    startPageTranslation(t);
                }
            }));
        }
        list.addView(menuRow(c, R.drawable.ic_translate, "文本翻译", "英 → 中", false, v -> {
            dialog.dismiss();
            mainHandler.postDelayed(() -> {
                if (!destroyed) {
                    TextTranslatorSheet.show(c, "", bottomInset);
                }
            }, 120);
        }));
        list.addView(menuRow(c, R.drawable.ic_refresh, "刷新", null, false, v -> {
            dialog.dismiss();
            reloadActive();
        }));
        list.addView(menuRow(c, R.drawable.ic_bookmark, bookmarked ? "取消收藏" : "收藏此页",
                bookmarked ? "已收藏" : null, bookmarked, v -> {
                    dialog.dismiss();
                    toggleBookmark();
                }));
        list.addView(menuRow(c, R.drawable.ic_copy, "复制链接", null, false, v -> {
            dialog.dismiss();
            NetworkUtils.copyToClipboard(c, "链接", pageUrl);
        }));
        list.addView(menuRow(c, R.drawable.ic_share, "分享链接", null, false, v -> {
            dialog.dismiss();
            NetworkUtils.shareText(c, pageUrl);
        }));
        list.addView(menuRow(c, R.drawable.ic_external, "在系统浏览器打开", null, false, v -> {
            dialog.dismiss();
            NetworkUtils.openExternal(c, pageUrl);
        }));
        list.addView(menuRow(c, R.drawable.ic_desktop, "桌面版网站", desktopMode ? "已开启" : "已关闭", desktopMode, v -> {
            dialog.dismiss();
            toggleDesktopMode();
        }));
        list.addView(menuRow(c, R.drawable.ic_download, "下载记录", null, false, v -> {
            dialog.dismiss();
            mainHandler.postDelayed(this::showDownloadsSheet, 120);
        }));
        list.addView(menuRow(c, R.drawable.ic_tabs, "关闭当前标签页", null, false, v -> {
            dialog.dismiss();
            closeCurrentTab();
        }));

        presentSheet(dialog, root, true, false);
    }

    private LinearLayout menuRow(Context c, int iconRes, String label, String trailing, boolean highlightTrailing,
                                 View.OnClickListener click) {
        ThemeColors tc = ThemeColors.get(c);
        LinearLayout row = Ui.row(c);
        row.setPadding(Ui.dp(c, 10), Ui.dp(c, 12), Ui.dp(c, 10), Ui.dp(c, 12));
        row.setClickable(true);
        row.setFocusable(true);
        row.setBackground(Ui.rippleMask(Ui.dpF(c, 14), Ui.alpha(tc.accent, 0.10f)));
        ImageView icon = Ui.icon(c, iconRes, 19, highlightTrailing ? tc.accent : tc.textSecondary);
        row.addView(icon, new LinearLayout.LayoutParams(Ui.dp(c, 19), Ui.dp(c, 19)));
        TextView tv = Ui.text(c, label, 14.5f, tc.textPrimary, true);
        LinearLayout.LayoutParams tvLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tvLp.leftMargin = Ui.dp(c, 13);
        row.addView(tv, tvLp);
        if (trailing != null) {
            TextView tr = Ui.text(c, trailing, 11.5f, highlightTrailing ? tc.accent : tc.textTertiary, true);
            row.addView(tr);
        }
        row.setOnClickListener(click);
        return row;
    }

    private void toggleBookmark() {
        String url = currentUrl();
        Tab t = getActive();
        if (bookmarks.contains(url)) {
            bookmarks.remove(url);
            NetworkUtils.toast(getContext(), "已取消收藏");
        } else {
            String title = t == null ? GitHubLinks.fallbackTitle(url) : t.title;
            bookmarks.add(title, url);
            NetworkUtils.toast(getContext(), "已收藏");
        }
    }

    private void toggleDesktopMode() {
        Context c = getContext();
        desktopMode = !desktopMode;
        AppPrefs.setDesktopMode(c, desktopMode);
        Tab active = getActive();
        for (Tab t : tabs) {
            if (t.webView != null) {
                WebSettings s = t.webView.getSettings();
                s.setUserAgentString(desktopMode ? DESKTOP_UA : (defaultUa == null ? s.getUserAgentString() : defaultUa));
            }
        }
        NetworkUtils.toast(c, desktopMode ? "已切换为桌面版" : "已切换为移动版");
        if (active != null) {
            if (active.webView == null) {
                ensureWebView(active, active.url.isEmpty() ? HOME : active.url);
                attachWebView(active);
            }
            reloadActive();
        }
    }

    private void showDownloadsSheet() {
        if (destroyed) {
            return;
        }
        final Context c = getContext();
        final ThemeColors tc = ThemeColors.get(c);
        final BottomSheetDialog dialog = new BottomSheetDialog(c);
        final LinearLayout root = newSheetRoot(c);
        final List<DownloadRecord> records = downloads.all();
        root.addView(sheetHeader(c, "下载记录", records.isEmpty() ? null : "清除记录", v -> {
            downloads.clear();
            dialog.dismiss();
            NetworkUtils.toast(c, "已清除下载记录");
        }, dialog::dismiss));

        if (records.isEmpty()) {
            LinearLayout empty = Ui.column(c);
            empty.setGravity(Gravity.CENTER_HORIZONTAL);
            empty.setPadding(0, Ui.dp(c, 28), 0, Ui.dp(c, 20));
            FrameLayout badge = new FrameLayout(c);
            badge.setBackground(Ui.round(tc.accentSoft, Ui.dpF(c, 22), 0, 0));
            ImageView icon = Ui.icon(c, R.drawable.ic_download, 28, tc.accent);
            FrameLayout.LayoutParams ilp = new FrameLayout.LayoutParams(Ui.dp(c, 28), Ui.dp(c, 28));
            ilp.gravity = Gravity.CENTER;
            badge.addView(icon, ilp);
            empty.addView(badge, new LinearLayout.LayoutParams(Ui.dp(c, 66), Ui.dp(c, 66)));
            TextView title = Ui.text(c, "还没有下载记录", 15f, tc.textPrimary, true);
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tlp.topMargin = Ui.dp(c, 14);
            empty.addView(title, tlp);
            TextView desc = Ui.text(c, "在 GitHub 下载 Release 或 Raw 文件时，\n记录会出现在这里", 12.5f, tc.textSecondary, false);
            desc.setGravity(Gravity.CENTER);
            desc.setLineSpacing(Ui.dpF(c, 3), 1.0f);
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            dlp.topMargin = Ui.dp(c, 7);
            empty.addView(desc, dlp);
            root.addView(empty);
            presentSheet(dialog, root, true, false);
            return;
        }

        ScrollView scroll = new ScrollView(c);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(OVER_SCROLL_NEVER);
        LinearLayout list = Ui.column(c);
        list.setPadding(0, Ui.dp(c, 10), 0, 0);
        DownloadManager dm = (DownloadManager) c.getSystemService(Context.DOWNLOAD_SERVICE);
        for (final DownloadRecord record : records) {
            int status = -1;
            if (dm != null) {
                Cursor cursor = null;
                try {
                    cursor = dm.query(new DownloadManager.Query().setFilterById(record.id));
                    if (cursor != null && cursor.moveToFirst()) {
                        int idx = cursor.getColumnIndex(DownloadManager.COLUMN_STATUS);
                        if (idx >= 0) {
                            status = cursor.getInt(idx);
                        }
                    }
                } catch (Exception ignored) {
                } finally {
                    if (cursor != null) {
                        cursor.close();
                    }
                }
            }
            final int finalStatus = status;
            LinearLayout row = Ui.row(c);
            row.setPadding(Ui.dp(c, 10), Ui.dp(c, 10), Ui.dp(c, 8), Ui.dp(c, 10));
            row.setClickable(true);
            row.setFocusable(true);
            row.setBackground(Ui.rippleRound(tc.inputFill, Ui.dpF(c, 16), Math.max(1, Ui.dp(c, 1)),
                    tc.glassStrokeSoft, Ui.alpha(tc.accent, 0.10f)));

            boolean success = status == DownloadManager.STATUS_SUCCESSFUL;
            boolean failed = status == DownloadManager.STATUS_FAILED;
            int tint = success ? tc.success : failed ? tc.danger : tc.accent;
            int soft = success ? tc.successSoft : failed ? tc.dangerSoft : tc.accentSoft;
            FrameLayout badge = new FrameLayout(c);
            badge.setBackground(Ui.round(soft, Ui.dpF(c, 11), 0, 0));
            ImageView icon = Ui.icon(c, success ? R.drawable.ic_check : failed ? R.drawable.ic_warning : R.drawable.ic_download, 18, tint);
            FrameLayout.LayoutParams ilp = new FrameLayout.LayoutParams(Ui.dp(c, 18), Ui.dp(c, 18));
            ilp.gravity = Gravity.CENTER;
            badge.addView(icon, ilp);
            row.addView(badge, new LinearLayout.LayoutParams(Ui.dp(c, 34), Ui.dp(c, 34)));

            LinearLayout col = Ui.column(c);
            TextView name = Ui.text(c, record.fileName, 13f, tc.textPrimary, true);
            name.setSingleLine(true);
            name.setEllipsize(TextUtils.TruncateAt.MIDDLE);
            col.addView(name);
            String statusText = status == DownloadManager.STATUS_SUCCESSFUL ? "已完成"
                    : status == DownloadManager.STATUS_FAILED ? "下载失败"
                    : status == DownloadManager.STATUS_RUNNING ? "下载中"
                    : status == DownloadManager.STATUS_PENDING ? "等待中"
                    : status == DownloadManager.STATUS_PAUSED ? "已暂停"
                    : "记录已失效";
            String meta = statusText + " · " + (record.accelerated ? "加速网关" : "直连")
                    + (record.timestamp > 0 ? " · " + NetworkUtils.timeAgo(record.timestamp) : "");
            TextView sub = Ui.text(c, meta, 11f, tc.textSecondary, false);
            sub.setSingleLine(true);
            sub.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            slp.topMargin = Ui.dp(c, 3);
            col.addView(sub, slp);
            LinearLayout.LayoutParams colLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            colLp.leftMargin = Ui.dp(c, 10);
            colLp.rightMargin = Ui.dp(c, 6);
            row.addView(col, colLp);

            if (success) {
                TextView open = Ui.text(c, "打开", 12f, tc.accent, true);
                open.setPadding(Ui.dp(c, 10), Ui.dp(c, 7), Ui.dp(c, 10), Ui.dp(c, 7));
                open.setBackground(Ui.round(tc.accentSoft, Ui.dpF(c, 14), 0, 0));
                row.addView(open);
            } else if (failed) {
                TextView retry = Ui.text(c, "重试", 12f, tc.accent, true);
                retry.setPadding(Ui.dp(c, 10), Ui.dp(c, 7), Ui.dp(c, 10), Ui.dp(c, 7));
                retry.setBackground(Ui.round(tc.accentSoft, Ui.dpF(c, 14), 0, 0));
                row.addView(retry);
            }

            row.setOnClickListener(v -> {
                if (finalStatus == DownloadManager.STATUS_SUCCESSFUL) {
                    openDownloaded(record.id);
                } else if (finalStatus == DownloadManager.STATUS_FAILED) {
                    dialog.dismiss();
                    retryDownload(record);
                } else {
                    NetworkUtils.toast(c, finalStatus == -1 ? "该下载已超过系统保留时间" : "下载完成后会自动出现在通知栏");
                }
            });
            LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rowLp.bottomMargin = Ui.dp(c, 8);
            list.addView(row, rowLp);
        }
        scroll.addView(list, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        presentSheet(dialog, root, true, false);
    }

    private void openDownloaded(long downloadId) {
        Context c = getContext();
        DownloadManager dm = (DownloadManager) c.getSystemService(Context.DOWNLOAD_SERVICE);
        if (dm == null) {
            NetworkUtils.toast(c, "系统下载服务不可用");
            return;
        }
        try {
            Uri uri = dm.getUriForDownloadedFile(downloadId);
            if (uri == null) {
                NetworkUtils.toast(c, "文件已被移除，可重新下载");
                return;
            }
            String mime = dm.getMimeTypeForDownloadedFile(downloadId);
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(uri, TextUtils.isEmpty(mime) ? "*/*" : mime);
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(intent);
        } catch (Exception e) {
            NetworkUtils.toast(c, "没有可打开此文件的应用，可在通知栏或下载目录中打开");
        }
    }
}
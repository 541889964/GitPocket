package com.gitpocket.app;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.net.VpnService;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.AccelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.webkit.CookieManager;
import android.webkit.WebChromeClient;
import android.webkit.WebStorage;
import android.webkit.WebViewDatabase;
import android.widget.FrameLayout;

import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import com.gitpocket.app.browser.BrowserView;
import com.gitpocket.app.core.AppPrefs;
import com.gitpocket.app.core.NetworkUtils;
import com.gitpocket.app.core.RecordStore;
import com.gitpocket.app.core.ThemeColors;
import com.gitpocket.app.core.Ui;
import com.gitpocket.app.ui.DiagnosticsSheet;
import com.gitpocket.app.ui.TextTranslatorSheet;
import com.gitpocket.app.ui.HomeView;
import com.gitpocket.app.ui.MeView;
import com.gitpocket.app.ui.RecordsView;
import com.gitpocket.app.ui.SettingsView;
import com.gitpocket.app.ui.widgets.AuroraBackgroundView;
import com.gitpocket.app.ui.widgets.BottomNavView;
import com.gitpocket.app.vpn.GitDnsVpnService;
import com.gitpocket.app.vpn.VpnState;

/** Single-activity shell: hosts the four main screens, the browser and the DNS-only VPN flow. */
public class MainActivity extends AppCompatActivity implements
        HomeView.Host, MeView.Host, RecordsView.Host, SettingsView.Host, BrowserView.Host, DiagnosticsSheet.Host {

    private FrameLayout root;
    private View mainContent;
    private FrameLayout screenContainer;
    private AuroraBackgroundView auroraBg;
    private BottomNavView bottomNav;
    private HomeView homeView;
    private MeView meView;
    private RecordsView recordsView;
    private SettingsView settingsView;
    private BrowserView browserView;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private int currentTab = 0;
    private int topInset = 0;
    private int bottomInset = 0;
    private boolean browserShown = false;
    private boolean accelDesired = false;
    private int providerRestartToken = 0;
    private Runnable pendingVpnConsent = null;
    private Runnable pendingAccelAfterNotify = null;
    private Runnable pendingStorageGrant = null;
    private BrowserView.FilePickCallback pendingFilePick = null;

    private final ActivityResultLauncher<Intent> vpnConsentLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (result != null && result.getResultCode() == RESULT_OK) {
                    startVpnService();
                    final Runnable callback = pendingVpnConsent;
                    pendingVpnConsent = null;
                    if (callback != null) {
                        mainHandler.postDelayed(() -> {
                            if (!isFinishing() && !isDestroyed() && accelDesired) {
                                callback.run();
                            }
                        }, 500);
                    }
                } else {
                    pendingVpnConsent = null;
                    accelDesired = false;
                    NetworkUtils.toast(this, "未授予 VPN 权限，无法开启直连加速");
                }
            });

    private final ActivityResultLauncher<String[]> repoFilePickerLauncher =
            registerForActivityResult(new ActivityResultContracts.OpenMultipleDocuments(), uris -> {
                if (meView != null && uris != null && !uris.isEmpty()) {
                    meView.onRepoFilesPicked(uris);
                }
            });

    private final ActivityResultLauncher<Intent> filePickerLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                BrowserView.FilePickCallback callback = pendingFilePick;
                pendingFilePick = null;
                if (callback == null) {
                    return;
                }
                Uri[] uris = null;
                try {
                    uris = WebChromeClient.FileChooserParams.parseResult(
                            result == null ? RESULT_CANCELED : result.getResultCode(),
                            result == null ? null : result.getData());
                } catch (Exception ignored) {
                }
                callback.onPicked(uris);
            });

    private final ActivityResultLauncher<String> storagePermissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
                Runnable action = pendingStorageGrant;
                pendingStorageGrant = null;
                if (Boolean.TRUE.equals(granted)) {
                    if (action != null) {
                        action.run();
                    }
                } else {
                    NetworkUtils.toast(this, "未授予存储权限，无法保存下载文件");
                }
            });

    private final ActivityResultLauncher<String> notificationPermissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
                // Whether or not the user allows notifications, the VPN itself can still run.
                Runnable callback = pendingAccelAfterNotify;
                pendingAccelAfterNotify = null;
                prepareAndStartVpn(callback);
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        AppPrefs.applySavedTheme(this);
        super.onCreate(savedInstanceState);

        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= 29) {
            getWindow().setNavigationBarContrastEnforced(false);
        }
        WindowInsetsControllerCompat controller = WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        boolean dark = ThemeColors.isDark(this);
        controller.setAppearanceLightStatusBars(!dark);
        controller.setAppearanceLightNavigationBars(!dark);

        setContentView(R.layout.activity_main);
        root = findViewById(R.id.root);
        mainContent = findViewById(R.id.main_content);
        screenContainer = findViewById(R.id.screen_container);
        auroraBg = findViewById(R.id.aurora_bg);
        bottomNav = findViewById(R.id.bottom_nav);
        root.setBackgroundColor(ThemeColors.get(this).bgBase);

        homeView = new HomeView(this, this);
        meView = new MeView(this, this);
        recordsView = new RecordsView(this, this);
        settingsView = new SettingsView(this, this);
        screenContainer.addView(homeView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        screenContainer.addView(meView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        screenContainer.addView(recordsView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        screenContainer.addView(settingsView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        browserView = new BrowserView(this, this);
        browserView.setVisibility(View.GONE);
        root.addView(browserView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout());
            topInset = bars.top;
            bottomInset = bars.bottom;
            applyInsets();
            return insets;
        });

        currentTab = Math.max(0, Math.min(3, AppPrefs.getLastMainTab(this)));
        accelDesired = VpnState.isRunning();
        bottomNav.setOnItemSelected(index -> {
            if (browserShown) {
                return;
            }
            switchMainTab(index);
        });
        bottomNav.setSelectedItem(currentTab, false);
        switchMainTab(currentTab);
        applyInsets();

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (browserShown) {
                    if (browserView.handleBack()) {
                        return;
                    }
                    hideBrowser();
                    return;
                }
                if (currentTab == 1 && meView != null && meView.handleBack()) {
                    return;
                }
                if (currentTab != 0) {
                    switchMainTab(0);
                    return;
                }
                setEnabled(false);
                getOnBackPressedDispatcher().onBackPressed();
                setEnabled(true);
            }
        });

        handleViewIntent(getIntent());
    }

    private void applyInsets() {
        if (homeView == null) {
            return;
        }
        homeView.setInsets(topInset, bottomInset);
        meView.setInsets(topInset, bottomInset);
        recordsView.setInsets(topInset, bottomInset);
        settingsView.setInsets(topInset, bottomInset);
        browserView.setInsets(topInset, bottomInset);
        ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) bottomNav.getLayoutParams();
        int marginH = Ui.dp(this, 22);
        int marginB = Ui.dp(this, 16) + bottomInset;
        if (lp.leftMargin != marginH || lp.rightMargin != marginH || lp.bottomMargin != marginB) {
            lp.setMargins(marginH, 0, marginH, marginB);
            bottomNav.setLayoutParams(lp);
        }    }

    private void switchMainTab(int index) {
        if (index < 0 || index > 3) {
            index = 0;
        }
        currentTab = index;
        AppPrefs.setLastMainTab(this, index);
        bottomNav.selectIndex(index, false);
        homeView.setVisibility(index == 0 ? View.VISIBLE : View.GONE);
        meView.setVisibility(index == 1 ? View.VISIBLE : View.GONE);
        recordsView.setVisibility(index == 2 ? View.VISIBLE : View.GONE);
        settingsView.setVisibility(index == 3 ? View.VISIBLE : View.GONE);
        if (index == 0) {
            homeView.onShown();
        } else if (index == 1) {
            meView.onShown();
        } else if (index == 2) {
            recordsView.onShown();
        } else {
            settingsView.onShown();
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Browser presentation
    // ---------------------------------------------------------------------------------------------

    private void openInBrowser(String url, boolean newTab) {
        if (url == null || url.isEmpty()) {
            return;
        }
        NetworkUtils.hideKeyboard(this);
        if (!browserShown) {
            browserShown = true;
            mainContent.setVisibility(View.INVISIBLE);
            auroraBg.setVisibility(View.GONE);
            browserView.animate().cancel();
            browserView.setVisibility(View.VISIBLE);
            browserView.setAlpha(0f);
            browserView.setTranslationY(Ui.dpF(this, 16));
            browserView.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .setDuration(220)
                    .setInterpolator(new DecelerateInterpolator())
                    .start();
        }
        browserView.openUrl(url, newTab);
        browserView.onShown();
    }

    private void hideBrowser() {
        if (!browserShown) {
            return;
        }
        NetworkUtils.hideKeyboard(this);
        browserView.onHidden();
        browserShown = false;
        mainContent.setVisibility(View.VISIBLE);
        auroraBg.setVisibility(View.VISIBLE);
        browserView.animate().cancel();
        browserView.animate()
                .alpha(0f)
                .translationY(Ui.dpF(this, 14))
                .setDuration(170)
                .setInterpolator(new AccelerateInterpolator())
                .withEndAction(() -> {
                    if (!browserShown) {
                        browserView.setVisibility(View.GONE);
                        browserView.setAlpha(1f);
                        browserView.setTranslationY(0f);
                    }
                })
                .start();
        switchMainTab(currentTab);
    }

    private void handleViewIntent(Intent intent) {
        if (intent == null || !Intent.ACTION_VIEW.equals(intent.getAction())) {
            return;
        }
        Uri data = intent.getData();
        if (data == null) {
            return;
        }
        String scheme = data.getScheme();
        if ("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme)) {
            String url = data.toString();
            if (url.toLowerCase(java.util.Locale.ROOT).startsWith("http://")) {
                url = "https://" + url.substring(7);
            }
            openInBrowser(url, false);
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleViewIntent(intent);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (browserShown) {
            browserView.onShown();
        } else if (currentTab == 1 && meView != null) {
            meView.onShown();
        }
    }

    @Override
    protected void onPause() {
        if (browserShown) {
            browserView.onHidden();
        }
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        if (pendingFilePick != null) {
            try {
                pendingFilePick.onPicked(null);
            } catch (Exception ignored) {
            }
            pendingFilePick = null;
        }
        pendingVpnConsent = null;
        pendingAccelAfterNotify = null;
        pendingStorageGrant = null;
        mainHandler.removeCallbacksAndMessages(null);
        if (browserView != null) {
            browserView.onDestroy();
        }
        super.onDestroy();
    }

    // ---------------------------------------------------------------------------------------------
    // Host callbacks: navigation, theme, VPN, file picker
    // ---------------------------------------------------------------------------------------------

    @Override
    public void openUrl(String url) {
        openInBrowser(url, false);
    }

    @Override
    public void openRecords(int tab) {
        switchMainTab(2);
        recordsView.selectTab(tab);
    }

    @Override
    public void pickRepoFiles() {
        if (meView == null) {
            return;
        }
        NetworkUtils.hideKeyboard(this);
        try {
            repoFilePickerLauncher.launch(new String[]{"*/*"});
        } catch (Exception e) {
            String msg = e.getMessage() == null ? "系统限制" : e.getMessage();
            NetworkUtils.toast(this, "无法打开文件选择器：" + msg);
        }
    }

    @Override
    public void openDiagnostics() {
        DiagnosticsSheet.show(this, this);
    }

    @Override
    public void openTextTranslator() {
        NetworkUtils.hideKeyboard(this);
        TextTranslatorSheet.show(this, "", bottomInset);
    }

    @Override
    public void requestAcceleration(boolean enable, Runnable onEnabled) {
        handleAcceleration(enable, onEnabled);
    }

    @Override
    public void applyTheme(int mode) {
        AppPrefs.setThemeMode(this, mode);
        int night = mode == AppPrefs.THEME_LIGHT ? AppCompatDelegate.MODE_NIGHT_NO
                : mode == AppPrefs.THEME_DARK ? AppCompatDelegate.MODE_NIGHT_YES
                : AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM;
        if (AppCompatDelegate.getDefaultNightMode() != night) {
            AppCompatDelegate.setDefaultNightMode(night);
        } else {
            recreate();
        }
    }

    @Override
    public void onProviderChanged(String providerId) {
        if (!VpnState.isRunning() || !accelDesired) {
            return;
        }
        NetworkUtils.toast(this, "正在切换 DNS 服务并重启直连加速");
        final int token = ++providerRestartToken;
        try {
            startService(new Intent(this, GitDnsVpnService.class).setAction(GitDnsVpnService.ACTION_STOP));
        } catch (Exception ignored) {
        }
        mainHandler.postDelayed(() -> {
            if (token == providerRestartToken && accelDesired && !isFinishing() && !isDestroyed()) {
                startVpnService();
            }
        }, 550);
    }

    @Override
    public void onDesktopModeChanged(boolean enabled) {
        browserView.applyDesktopPreference(enabled);
    }

    @Override
    public void onGatewayChanged(boolean enabled, String url) {
        // The next download reads the updated preference directly from AppPrefs.
    }

    @Override
    public void clearWebData() {
        try {
            CookieManager.getInstance().removeAllCookies(null);
            CookieManager.getInstance().flush();
        } catch (Exception ignored) {
        }
        try {
            WebStorage.getInstance().deleteAllData();
        } catch (Exception ignored) {
        }
        try {
            WebViewDatabase db = WebViewDatabase.getInstance(this);
            db.clearFormData();
            db.clearHttpAuthUsernamePassword();
            db.clearUsernamePassword();
        } catch (Exception ignored) {
        }
        browserView.clearWebData();
        NetworkUtils.toast(this, "已清除网页数据");
    }

    @Override
    public void clearRecords() {
        new RecordStore(this, "bookmarks", 200).clear();
        new RecordStore(this, "history", 300).clear();
        recordsView.reloadData();
        homeView.refreshRecent();
        browserView.reloadRecords();
        NetworkUtils.toast(this, "已清除收藏与历史");
    }

    @Override
    public void pickFile(WebChromeClient.FileChooserParams params, BrowserView.FilePickCallback callback) {
        if (pendingFilePick != null) {
            try {
                pendingFilePick.onPicked(null);
            } catch (Exception ignored) {
            }
            pendingFilePick = null;
        }
        Intent intent = null;
        try {
            intent = params == null ? null : params.createIntent();
        } catch (Exception ignored) {
        }
        if (intent == null) {
            NetworkUtils.toast(this, "无法打开文件选择器");
            callback.onPicked(null);
            return;
        }
        pendingFilePick = callback;
        try {
            filePickerLauncher.launch(intent);
        } catch (Exception e) {
            pendingFilePick = null;
            callback.onPicked(null);
            NetworkUtils.toast(this, "无法打开文件选择器");
        }
    }

    @Override
    public void ensureLegacyStoragePermission(Runnable onGranted) {
        if (Build.VERSION.SDK_INT <= 28
                && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            pendingStorageGrant = onGranted;
            try {
                storagePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE);
            } catch (Exception e) {
                pendingStorageGrant = null;
                NetworkUtils.toast(this, "未授予存储权限，无法保存下载文件");
            }
            return;
        }
        if (onGranted != null) {
            onGranted.run();
        }
    }

    @Override
    public void closeBrowser() {
        hideBrowser();
    }

    // ---------------------------------------------------------------------------------------------
    // DNS-only VPN control
    // ---------------------------------------------------------------------------------------------

    private void handleAcceleration(boolean enable, Runnable onEnabled) {
        if (!enable) {
            accelDesired = false;
            providerRestartToken++;
            pendingAccelAfterNotify = null;
            stopVpnService();
            return;
        }
        accelDesired = true;
        if (VpnState.isRunning()) {
            if (onEnabled != null) {
                onEnabled.run();
            }
            return;
        }
        if (!NetworkUtils.isNetworkAvailable(this)) {
            accelDesired = false;
            NetworkUtils.toast(this, "当前没有网络连接，请检查网络后重试");
            return;
        }
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            pendingAccelAfterNotify = onEnabled;
            try {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS);
                return;
            } catch (Exception e) {
                pendingAccelAfterNotify = null;
            }
        }
        prepareAndStartVpn(onEnabled);
    }

    private void prepareAndStartVpn(Runnable onEnabled) {
        if (!accelDesired) {
            return;
        }
        Intent prepare = null;
        try {
            prepare = VpnService.prepare(this);
        } catch (Exception ignored) {
        }
        if (prepare != null) {
            pendingVpnConsent = onEnabled;
            try {
                vpnConsentLauncher.launch(prepare);
            } catch (Exception e) {
                pendingVpnConsent = null;
                accelDesired = false;
                NetworkUtils.toast(this, "无法打开 VPN 授权页面");
            }
            return;
        }
        startVpnService();
        if (onEnabled != null) {
            mainHandler.postDelayed(() -> {
                if (!isFinishing() && !isDestroyed() && accelDesired) {
                    onEnabled.run();
                }
            }, 500);
        }
    }

    private void startVpnService() {
        try {
            Intent start = new Intent(this, GitDnsVpnService.class).setAction(GitDnsVpnService.ACTION_START);
            ContextCompat.startForegroundService(this, start);
        } catch (Exception e) {
            accelDesired = false;
            String msg = e.getMessage() == null ? "系统限制" : e.getMessage();
            NetworkUtils.toast(this, "无法启动直连加速：" + msg);
        }
    }

    private void stopVpnService() {
        try {
            startService(new Intent(this, GitDnsVpnService.class).setAction(GitDnsVpnService.ACTION_STOP));
        } catch (Exception e) {
            try {
                stopService(new Intent(this, GitDnsVpnService.class));
            } catch (Exception ignored) {
            }
            VpnState.setStopped();
        }
    }
}
package com.gitpocket.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import org.robolectric.shadows.ShadowDialog;

import androidx.appcompat.app.AppCompatDelegate;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.test.core.app.ApplicationProvider;

import com.gitpocket.app.core.AppPrefs;
import com.gitpocket.app.core.RecordItem;
import com.gitpocket.app.core.RecordStore;
import com.gitpocket.app.ui.widgets.BottomNavView;
import com.gitpocket.app.vpn.VpnState;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.io.File;
import java.io.FileOutputStream;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/** Robolectric UI smoke tests + native-graphics screenshots for visual review. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, qualifiers = "w393dp-h852dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class MainUiTest {
    private static final int WIDTH_PX = 1179;  // 393dp @ xxhdpi
    private static final int HEIGHT_PX = 2556; // 852dp @ xxhdpi
    private static final File SHOT_DIR = new File("/home/user/Doubao/chats/38461000242127874/screenshots");

    private ActivityController<MainActivity> controller;

    @Before
    public void setUp() {
        Context app = ApplicationProvider.getApplicationContext();
        app.getSharedPreferences("gitpocket_prefs", Context.MODE_PRIVATE).edit().clear().commit();
        app.getSharedPreferences("gitpocket_records", Context.MODE_PRIVATE).edit().clear().commit();
        app.getSharedPreferences("gitpocket_session", Context.MODE_PRIVATE).edit().clear().commit();
        app.getSharedPreferences("gitpocket_auth", Context.MODE_PRIVATE).edit().clear().commit();
        VpnState.resetForTest();
        AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM);
    }

    @After
    public void tearDown() {
        if (controller != null) {
            try {
                controller.pause().stop().destroy();
            } catch (Exception ignored) {
            }
            controller = null;
        }
        AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM);
    }

    private MainActivity launch() {
        controller = Robolectric.buildActivity(MainActivity.class).setup();
        MainActivity activity = controller.get();
        activity.getSharedPreferences("gitpocket_prefs", Context.MODE_PRIVATE);
        View root = activity.findViewById(R.id.root);
        ViewCompat.dispatchApplyWindowInsets(root,
                new WindowInsetsCompat.Builder()
                        .setInsets(WindowInsetsCompat.Type.systemBars(), Insets.of(0, 72, 0, 48))
                        .build());
        layout(activity);
        return activity;
    }

    private void layout(MainActivity activity) {
        View root = activity.findViewById(R.id.root);
        root.measure(View.MeasureSpec.makeMeasureSpec(WIDTH_PX, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(HEIGHT_PX, View.MeasureSpec.EXACTLY));
        root.layout(0, 0, WIDTH_PX, HEIGHT_PX);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
    }

    private List<String> visibleTexts(View view) {
        List<String> out = new ArrayList<>();
        collectTexts(view, out);
        return out;
    }

    private void collectTexts(View view, List<String> out) {
        if (view == null || view.getVisibility() != View.VISIBLE) {
            return;
        }
        if (view instanceof TextView) {
            CharSequence text = ((TextView) view).getText();
            if (text != null && text.length() > 0) {
                out.add(text.toString());
            }
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                collectTexts(group.getChildAt(i), out);
            }
        }
    }

    private TextView findVisibleText(View root, String expected) {
        if (root == null || root.getVisibility() != View.VISIBLE) {
            return null;
        }
        if (root instanceof TextView && !(root instanceof android.widget.EditText)) {
            CharSequence text = ((TextView) root).getText();
            if (text != null && expected.contentEquals(text)) {
                return (TextView) root;
            }
        }
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) {
                TextView found = findVisibleText(group.getChildAt(i), expected);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private boolean hasVisibleText(View root, String expected) {
        for (String text : visibleTexts(root)) {
            if (text.equals(expected)) {
                return true;
            }
        }
        return false;
    }

    private boolean hasVisibleHint(View root, String hint) {
        List<android.widget.EditText> edits = new ArrayList<>();
        collectEdits(root, edits);
        for (android.widget.EditText e : edits) {
            if (e.getHint() != null && hint.contentEquals(e.getHint())) {
                return true;
            }
        }
        return false;
    }

    private void collectEdits(View view, List<android.widget.EditText> out) {
        if (view == null || view.getVisibility() != View.VISIBLE) {
            return;
        }
        if (view instanceof android.widget.EditText) {
            out.add((android.widget.EditText) view);
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                collectEdits(group.getChildAt(i), out);
            }
        }
    }

    private boolean hasVisibleTextContaining(View root, String part) {
        for (String text : visibleTexts(root)) {
            if (text.contains(part)) {
                return true;
            }
        }
        return false;
    }

    private void shot(View root, String name) {
        try {
            SHOT_DIR.mkdirs();
            Bitmap bitmap = Bitmap.createBitmap(WIDTH_PX, HEIGHT_PX, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bitmap);
            root.draw(canvas);
            File file = new File(SHOT_DIR, name + ".png");
            try (FileOutputStream out = new FileOutputStream(file)) {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out);
            }
            assertTrue("screenshot should not be empty: " + file, file.length() > 8000);
        } catch (Exception e) {
            fail("screenshot failed: " + e);
        }
    }

    @Test
    public void home_rendersAllCoreSections() {
        MainActivity activity = launch();
        View root = activity.findViewById(R.id.root);
        assertTrue(hasVisibleText(root, "GitPocket"));
        assertTrue(hasVisibleText(root, "一键直连 GitHub"));
        assertTrue(hasVisibleText(root, "一键开启直连加速"));
        assertTrue(hasVisibleHint(root, "搜索 GitHub 仓库、用户、Issue"));
        assertTrue(hasVisibleText(root, "快捷入口"));
        assertTrue(hasVisibleText(root, "英译中"));
        assertTrue(hasVisibleText(root, "输入或粘贴英文，一键翻译成中文"));
        assertTrue(!hasVisibleText(root, "最近访问"));
        assertTrue(hasVisibleText(root, "普通网络"));
        assertTrue(hasVisibleTextContaining(root, "阿里 DNS"));
        assertTrue(!hasVisibleTextContaining(root, "还没有足迹"));
        // Bottom navigation labels are drawn on canvas; verify the view exists and is sized.
        BottomNavView nav = activity.findViewById(R.id.bottom_nav);
        assertNotNull(nav);
        assertTrue(nav.getWidth() > 0);
        assertTrue(nav.getHeight() > 0);
        shot(root, "home_light");
    }

    @Test
    public void bottomNav_switchesBetweenHomeReposRecordsSettings() {
        MainActivity activity = launch();
        View root = activity.findViewById(R.id.root);
        BottomNavView nav = activity.findViewById(R.id.bottom_nav);

        nav.selectIndex(1, true);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        layout(activity);
        assertTrue(hasVisibleText(root, "我的仓库"));
        assertTrue(hasVisibleText(root, "登录 GitHub"));
        assertTrue(hasVisibleText(root, "使用 Token 登录"));
        assertTrue(hasVisibleText(root, "去 GitHub 创建 Token"));
        assertTrue(!hasVisibleText(root, "一键直连 GitHub"));
        shot(root, "repos_logged_out");

        nav.selectIndex(2, true);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        layout(activity);
        assertTrue(hasVisibleText(root, "记录"));
        assertTrue(hasVisibleText(root, "暂无收藏"));
        assertTrue(hasVisibleText(root, "收藏与浏览足迹"));
        shot(root, "records_empty");

        nav.selectIndex(3, true);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        layout(activity);
        assertTrue(hasVisibleText(root, "设置"));
        assertTrue(hasVisibleText(root, "主题"));
        assertTrue(hasVisibleText(root, "DNS 解析服务"));
        assertTrue(hasVisibleText(root, "下载加速"));
        assertTrue(hasVisibleText(root, "网络体检"));
        assertTrue(hasVisibleText(root, "诊断日志"));
        assertTrue(hasVisibleText(root, "自动翻译英文页面"));
        assertTrue(hasVisibleText(root, "文本翻译"));
        assertTrue(hasVisibleTextContaining(root, "只接管全机 DNS"));
        shot(root, "settings");

        nav.selectIndex(0, true);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        layout(activity);
        assertTrue(hasVisibleText(root, "一键直连 GitHub"));
        assertEquals(AppPrefs.getLastMainTab(activity), 0);
    }

    @Test
    public void repoLoginSheet_opensAndShowsTokenSteps() {
        MainActivity activity = launch();
        View root = activity.findViewById(R.id.root);
        BottomNavView nav = activity.findViewById(R.id.bottom_nav);
        nav.selectIndex(1, true);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        layout(activity);
        TextView loginBtn = findVisibleText(root, "使用 Token 登录");
        assertNotNull("login button should be visible", loginBtn);
        loginBtn.performClick();
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        layout(activity);
        android.app.Dialog latest = ShadowDialog.getLatestDialog();
        assertNotNull("login sheet should be shown", latest);
        assertTrue(latest instanceof BottomSheetDialog);
        assertTrue(latest.isShowing());
        View dialogRoot = latest.getWindow().getDecorView();
        assertTrue(hasVisibleTextContaining(dialogRoot, "去 GitHub 创建 Token"));
        assertTrue(hasVisibleText(dialogRoot, "验证并登录"));
        assertTrue(hasVisibleHint(dialogRoot, "2. 粘贴 Token（ghp_… 或 github_pat_…）"));
        latest.dismiss();
    }

    @Test
    public void settings_diagnosticsLog_showsPlaceholderWhenEmpty() {
        MainActivity activity = launch();
        View root = activity.findViewById(R.id.root);
        BottomNavView nav = activity.findViewById(R.id.bottom_nav);
        nav.selectIndex(3, true);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        layout(activity);
        TextView logRowTitle = findVisibleText(root, "诊断日志");
        assertNotNull(logRowTitle);
        // Click the row containing this title (walk up to the clickable row).
        View clickable = logRowTitle;
        while (clickable != null && !clickable.isClickable()) {
            clickable = (View) clickable.getParent();
        }
        assertNotNull("diagnostics row should be clickable", clickable);
        clickable.performClick();
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        android.app.Dialog latest = ShadowDialog.getLatestDialog();
        assertNotNull(latest);
        assertTrue(latest.isShowing());
        View dialogRoot = latest.getWindow().getDecorView();
        assertTrue(hasVisibleTextContaining(dialogRoot, "暂无诊断日志"));
        latest.dismiss();
    }

    @Test
    public void records_showPersistedBookmarksAndClearFromSettingsMethod() {
        Context app = ApplicationProvider.getApplicationContext();
        RecordStore bookmarks = new RecordStore(app, "bookmarks", 200);
        bookmarks.add("octocat/Hello-World", "https://github.com/octocat/Hello-World");
        bookmarks.add("GitHub Trending", "https://github.com/trending");

        MainActivity activity = launch();
        View root = activity.findViewById(R.id.root);
        BottomNavView nav = activity.findViewById(R.id.bottom_nav);
        nav.selectIndex(2, true);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        layout(activity);
        assertTrue(hasVisibleText(root, "octocat/Hello-World"));
        assertTrue(hasVisibleText(root, "GitHub Trending"));
        assertTrue(hasVisibleTextContaining(root, "2 个收藏"));
        shot(root, "records_filled");

        // Home's recent list must show history entries persisted by the browser store.
        RecordStore history = new RecordStore(app, "history", 300);
        history.add("octocat/Hello-World", "https://github.com/octocat/Hello-World");
        nav.selectIndex(0, true);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        layout(activity);
        assertTrue(hasVisibleText(root, "octocat/Hello-World"));

        // Clear from the Settings host callback: both screens and the stores update.
        activity.clearRecords();
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        layout(activity);
        assertTrue(!hasVisibleText(root, "octocat/Hello-World"));
        assertTrue(!hasVisibleText(root, "最近访问"));
        nav.selectIndex(2, true);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        layout(activity);
        assertTrue(hasVisibleText(root, "暂无收藏"));
        assertEquals(0, new RecordStore(app, "bookmarks", 200).size());
        assertEquals(0, new RecordStore(app, "history", 300).size());
    }

    @Test
    public void darkTheme_rendersDarkHomeAndSettings() {
        AppPrefs.setThemeMode(ApplicationProvider.getApplicationContext(), AppPrefs.THEME_DARK);
        MainActivity activity = launch();
        View root = activity.findViewById(R.id.root);
        assertTrue(hasVisibleText(root, "一键直连 GitHub"));
        shot(root, "home_dark");

        BottomNavView nav = activity.findViewById(R.id.bottom_nav);
        nav.selectIndex(3, true);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        layout(activity);
        assertTrue(hasVisibleText(root, "设置"));
        shot(root, "settings_dark");
    }

    @Test
    public void settingsRows_exposeExpectedValues() {
        MainActivity activity = launch();
        View root = activity.findViewById(R.id.root);
        BottomNavView nav = activity.findViewById(R.id.bottom_nav);
        nav.selectIndex(3, true);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        layout(activity);
        assertTrue(hasVisibleTextContaining(root, "阿里 DNS"));
        assertTrue(hasVisibleTextContaining(root, "gh-proxy.com"));
        assertTrue(hasVisibleText(root, "主题"));
        assertTrue(hasVisibleText(root, "纯净版"));
        assertTrue(hasVisibleTextContaining(root, "1.0.2 · 轻量 GitHub 直连浏览器"));
        assertTrue(hasVisibleText(root, "诊断日志"));
        assertTrue(hasVisibleText(root, "查看源代码"));
    }

    @Test
    public void browser_opensAddressAndClosesBackToHome() {
        MainActivity activity = launch();
        View root = activity.findViewById(R.id.root);
        activity.openUrl("https://github.com/");
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        layout(activity);
        List<String> texts = visibleTexts(root);
        boolean foundAddress = false;
        for (String text : texts) {
            if (text.equals("github.com")) {
                foundAddress = true;
                break;
            }
        }
        assertTrue("browser address pill should show github.com; visible=" + texts, foundAddress);
        assertTrue("address bar should expose the 译 button", hasVisibleText(root, "译"));
        shot(root, "browser_translate");

        activity.closeBrowser();
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        layout(activity);
        assertTrue(hasVisibleText(root, "GitPocket"));
        assertTrue(hasVisibleText(root, "一键直连 GitHub"));
    }

    @Test
    public void homeTranslateEntry_opensTextTranslatorSheet() {
        MainActivity activity = launch();
        View root = activity.findViewById(R.id.root);
        TextView entry = findVisibleText(root, "英译中");
        assertNotNull("translation entry should be visible on home", entry);
        View clickable = entry;
        while (clickable != null && !clickable.isClickable()) {
            clickable = (View) clickable.getParent();
        }
        assertNotNull("translation entry should be clickable", clickable);
        clickable.performClick();
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        android.app.Dialog latest = ShadowDialog.getLatestDialog();
        assertNotNull("text translator sheet should be shown", latest);
        assertTrue(latest instanceof BottomSheetDialog);
        assertTrue(latest.isShowing());
        View dialogRoot = latest.getWindow().getDecorView();
        layoutDialog(latest);
        assertTrue(hasVisibleText(dialogRoot, "文本翻译"));
        assertTrue(hasVisibleText(dialogRoot, "翻译成中文"));
        assertTrue(hasVisibleHint(dialogRoot, "输入或粘贴英文内容…"));
        assertTrue(hasVisibleText(dialogRoot, "译文会显示在这里"));
        shotDialog(latest, "text_translator");
        latest.dismiss();
    }

    @Test
    public void browserMenu_offersPageTranslateAndTextTranslator() {
        MainActivity activity = launch();
        View root = activity.findViewById(R.id.root);
        activity.openUrl("https://github.com/");
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        layout(activity);
        assertTrue("address bar should expose the 译 button", hasVisibleText(root, "译"));

        android.view.View menuBtn = findViewByDescription(root, "页面菜单");
        assertNotNull("page menu button should exist", menuBtn);
        menuBtn.performClick();
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        android.app.Dialog menuDialog = ShadowDialog.getLatestDialog();
        assertNotNull(menuDialog);
        assertTrue(menuDialog instanceof BottomSheetDialog);
        View menuRoot = menuDialog.getWindow().getDecorView();
        assertTrue(hasVisibleText(menuRoot, "翻译此页为中文"));
        assertTrue(hasVisibleText(menuRoot, "文本翻译"));

        TextView textRow = findVisibleText(menuRoot, "文本翻译");
        assertNotNull(textRow);
        View clickable = textRow;
        while (clickable != null && !clickable.isClickable()) {
            clickable = (View) clickable.getParent();
        }
        assertNotNull(clickable);
        clickable.performClick();
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(260));
        android.app.Dialog latest = ShadowDialog.getLatestDialog();
        assertNotNull("text translator sheet should open from browser menu", latest);
        assertTrue(latest instanceof BottomSheetDialog);
        assertTrue(latest.isShowing());
        View dialogRoot = latest.getWindow().getDecorView();
        assertTrue(hasVisibleText(dialogRoot, "翻译成中文"));
        latest.dismiss();
    }

    private android.view.View findViewByDescription(View view, String desc) {
        if (view == null) {
            return null;
        }
        CharSequence cd = view.getContentDescription();
        if (cd != null && desc.contentEquals(cd)) {
            return view;
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                View found = findViewByDescription(group.getChildAt(i), desc);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private void layoutDialog(android.app.Dialog dialog) {
        View decor = dialog.getWindow().getDecorView();
        decor.measure(View.MeasureSpec.makeMeasureSpec(WIDTH_PX, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(HEIGHT_PX, View.MeasureSpec.EXACTLY));
        decor.layout(0, 0, WIDTH_PX, HEIGHT_PX);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
    }

    private void shotDialog(android.app.Dialog dialog, String name) {
        try {
            SHOT_DIR.mkdirs();
            layoutDialog(dialog);
            Bitmap bitmap = Bitmap.createBitmap(WIDTH_PX, HEIGHT_PX, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bitmap);
            canvas.drawColor(0xFFE9EEF8);
            dialog.getWindow().getDecorView().draw(canvas);
            File file = new File(SHOT_DIR, name + ".png");
            try (FileOutputStream out = new FileOutputStream(file)) {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out);
            }
            assertTrue("dialog screenshot should not be empty: " + file, file.length() > 8000);
        } catch (Exception e) {
            fail("dialog screenshot failed: " + e);
        }
    }
}
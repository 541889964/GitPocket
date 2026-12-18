package com.gitpocket.app;

import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.test.core.app.ApplicationProvider;

import com.gitpocket.app.github.GitHubClient;
import com.gitpocket.app.ui.MeView;
import com.gitpocket.app.ui.widgets.AuroraBackgroundView;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/**
 * Renders the logged-in repository list/detail screens without network by injecting
 * sample data into MeView, producing screenshots for visual review and asserting the
 * key labels are present.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, qualifiers = "w393dp-h852dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class RepoSnapshotTest {
    private static final int WIDTH_PX = 1179;
    private static final int HEIGHT_PX = 2556;
    private static final File SHOT_DIR = new File("/home/user/Doubao/chats/38461000242127874/screenshots");
    private Context app;

    @Before
    public void setUp() {
        app = ApplicationProvider.getApplicationContext();
        app.getSharedPreferences("gitpocket_auth", Context.MODE_PRIVATE).edit()
                .putString("token_enc", "test-ciphertext")
                .putString("login", "octocat")
                .putString("name", "The Octocat")
                .putString("avatar", "")
                .commit();
    }

    @After
    public void tearDown() {
        app.getSharedPreferences("gitpocket_auth", Context.MODE_PRIVATE).edit().clear().commit();
    }

    private static GitHubClient.Repo repo(String name, boolean priv, String desc, String lang, int stars, String updated) {
        GitHubClient.Repo r = new GitHubClient.Repo();
        r.name = name;
        r.fullName = "octocat/" + name;
        r.ownerLogin = "octocat";
        r.privateRepo = priv;
        r.description = desc;
        r.language = lang;
        r.stars = stars;
        r.updatedAt = updated;
        r.defaultBranch = "main";
        r.htmlUrl = "https://github.com/octocat/" + name;
        return r;
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        Field f = target.getClass().getDeclaredField(name);
        f.setAccessible(true);
        f.set(target, value);
    }

    private static void invokeRebuild(MeView view) throws Exception {
        Method m = MeView.class.getDeclaredMethod("rebuild");
        m.setAccessible(true);
        m.invoke(view);
    }

    private void saveShot(View root, String name) throws Exception {
        SHOT_DIR.mkdirs();
        Bitmap bitmap = Bitmap.createBitmap(WIDTH_PX, HEIGHT_PX, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        root.draw(canvas);
        File file = new File(SHOT_DIR, name + ".png");
        try (FileOutputStream out = new FileOutputStream(file)) {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out);
        }
        assertTrue("screenshot should not be empty: " + file, file.length() > 12000);
    }

    private boolean hasText(View root, String expected) {
        if (root == null || root.getVisibility() != View.VISIBLE) {
            return false;
        }
        if (root instanceof TextView && !(root instanceof android.widget.EditText)) {
            CharSequence text = ((TextView) root).getText();
            if (text != null && expected.contentEquals(text)) {
                return true;
            }
        }
        if (root instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) root;
            for (int i = 0; i < g.getChildCount(); i++) {
                if (hasText(g.getChildAt(i), expected)) {
                    return true;
                }
            }
        }
        return false;
    }

    @Test
    public void loggedInRepoListAndDetail_renderWithSampleData() throws Exception {
        Context ctx = app;
        FrameLayout root = new FrameLayout(ctx);
        root.setBackgroundColor(Color.WHITE);
        root.addView(new AuroraBackgroundView(ctx), new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        MeView me = new MeView(ctx, new MeView.Host() {
            @Override
            public void openUrl(String url) {
            }

            @Override
            public void pickRepoFiles() {
            }
        });
        me.setInsets(72, 48);
        root.addView(me, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        GitHubClient.User user = new GitHubClient.User();
        user.login = "octocat";
        user.name = "The Octocat";
        user.avatarUrl = "";
        setField(me, "user", user);

        List<GitHubClient.Repo> repos = new ArrayList<>();
        GitHubClient.Repo gitpocket = repo("GitPocket", false, "轻量 GitHub 直连浏览器 · Android", "Java", 128, "2026-12-18T09:30:00Z");
        repos.add(gitpocket);
        repos.add(repo("dotfiles", true, "我的配置与脚本", "Shell", 3, "2026-12-16T12:00:00Z"));
        repos.add(repo("notes", false, "", "", 0, "2026-12-10T08:00:00Z"));
        setField(me, "repos", repos);
        setField(me, "lastLoadedAt", 1L);
        invokeRebuild(me);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        root.measure(View.MeasureSpec.makeMeasureSpec(WIDTH_PX, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(HEIGHT_PX, View.MeasureSpec.EXACTLY));
        root.layout(0, 0, WIDTH_PX, HEIGHT_PX);
        assertTrue(hasText(root, "我的仓库"));
        assertTrue(hasText(root, "GitPocket"));
        assertTrue(hasText(root, "dotfiles"));
        assertTrue(hasText(root, "共 3 个仓库"));
        assertTrue(hasText(root, "退出"));
        saveShot(root, "repos_list");

        // Detail view
        List<GitHubClient.RepoContent> contents = new ArrayList<>();
        GitHubClient.RepoContent docs = new GitHubClient.RepoContent();
        docs.name = "docs";
        docs.path = "docs";
        docs.sha = "d1";
        docs.type = "dir";
        contents.add(docs);
        GitHubClient.RepoContent readme = new GitHubClient.RepoContent();
        readme.name = "README.md";
        readme.path = "README.md";
        readme.sha = "f1";
        readme.type = "file";
        readme.size = 1240;
        contents.add(readme);
        GitHubClient.RepoContent hello = new GitHubClient.RepoContent();
        hello.name = "hello.txt";
        hello.path = "hello.txt";
        hello.sha = "f2";
        hello.type = "file";
        hello.size = 18;
        contents.add(hello);

        setField(me, "currentRepo", gitpocket);
        setField(me, "currentPath", "");
        setField(me, "contents", contents);
        invokeRebuild(me);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        root.measure(View.MeasureSpec.makeMeasureSpec(WIDTH_PX, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(HEIGHT_PX, View.MeasureSpec.EXACTLY));
        root.layout(0, 0, WIDTH_PX, HEIGHT_PX);
        assertTrue(hasText(root, "octocat/GitPocket"));
        assertTrue(hasText(root, "上传文件"));
        assertTrue(hasText(root, "新建文件"));
        assertTrue(hasText(root, "README.md"));
        assertTrue(hasText(root, "docs"));
        assertTrue(hasText(root, "文件"));
        saveShot(root, "repo_detail");
    }
}
package com.gitpocket.app.github;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import android.content.Context;

import androidx.test.core.app.ApplicationProvider;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.IOException;
import java.util.List;

/** Pure parsing / URL / auth-preference tests for the GitHub integration (no network). */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class GitHubClientTest {

    @Test
    public void parseUser_readsLoginNameAndAvatar() throws Exception {
        GitHubClient.User user = GitHubClient.parseUser(
                "{\"login\":\"octocat\",\"name\":\"The Octocat\",\"avatar_url\":\"https://avatars.githubusercontent.com/u/1\"}");
        assertEquals("octocat", user.login);
        assertEquals("The Octocat", user.displayName());
        assertEquals("https://avatars.githubusercontent.com/u/1", user.avatarUrl);

        GitHubClient.User noName = GitHubClient.parseUser("{\"login\":\"mona\",\"name\":null}");
        assertEquals("mona", noName.displayName());
        assertEquals("", noName.name);

        try {
            GitHubClient.parseUser("{}");
            fail("missing login must fail");
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("用户信息"));
        }
        try {
            GitHubClient.parseUser("not json");
            fail("broken JSON must fail");
        } catch (IOException expected) {
            // expected
        }
    }

    @Test
    public void parseRepos_readsListFieldsAndFallbacks() throws Exception {
        String json = "[" +
                "{\"id\":7,\"name\":\"GitPocket\",\"full_name\":\"octocat/GitPocket\",\"owner\":{\"login\":\"octocat\"}," +
                "\"description\":\"轻量 GitHub 直连浏览器\",\"default_branch\":\"trunk\",\"language\":\"Java\"," +
                "\"html_url\":\"https://github.com/octocat/GitPocket\",\"updated_at\":\"2026-12-18T09:30:00Z\"," +
                "\"private\":true,\"stargazers_count\":128,\"forks_count\":4,\"open_issues_count\":2}," +
                "{\"id\":8,\"name\":\"notes\",\"full_name\":\"octocat/notes\",\"description\":null,\"private\":false}" +
                "]";
        List<GitHubClient.Repo> repos = GitHubClient.parseRepos(json);
        assertEquals(2, repos.size());
        GitHubClient.Repo a = repos.get(0);
        assertEquals("octocat", a.owner());
        assertEquals("GitPocket", a.repoName());
        assertEquals("octocat/GitPocket", a.fullName);
        assertEquals("轻量 GitHub 直连浏览器", a.description);
        assertEquals("trunk", a.defaultBranch);
        assertEquals("Java", a.language);
        assertEquals("https://github.com/octocat/GitPocket", a.htmlUrl);
        assertEquals("2026-12-18T09:30:00Z", a.updatedAt);
        assertTrue(a.privateRepo);
        assertEquals(128, a.stars);
        assertEquals(4, a.forks);
        assertEquals(2, a.openIssues);

        GitHubClient.Repo b = repos.get(1);
        assertEquals("octocat", b.ownerLogin);
        assertEquals("notes", b.repoName());
        assertEquals("", b.description);
        assertEquals("main", b.defaultBranch);
        assertFalse(b.privateRepo);
        assertEquals(0, b.stars);
    }

    @Test
    public void parseRepos_rejectsBrokenPayload() throws Exception {
        try {
            GitHubClient.parseRepos("{\"message\":\"Bad credentials\"}");
            fail("object payload should fail list parsing");
        } catch (IOException expected) {
            // expected
        }
        assertEquals(0, GitHubClient.parseRepos("[]").size());
    }

    @Test
    public void parseContents_supportsDirectoryFileAndEmptyRepo() throws Exception {
        String array = "[" +
                "{\"name\":\"docs\",\"path\":\"docs\",\"sha\":\"abc123\",\"type\":\"dir\",\"size\":0}," +
                "{\"name\":\"README.md\",\"path\":\"README.md\",\"sha\":\"def456\",\"type\":\"file\",\"size\":1240}" +
                "]";
        List<GitHubClient.RepoContent> list = GitHubClient.parseContents(array);
        assertEquals(2, list.size());
        assertTrue(list.get(0).isDir());
        assertEquals("abc123", list.get(0).sha);
        assertFalse(list.get(1).isDir());
        assertEquals(1240, list.get(1).size);
        assertEquals("README.md", list.get(1).name);

        List<GitHubClient.RepoContent> single = GitHubClient.parseContents(
                "{\"name\":\"hello.txt\",\"path\":\"docs/hello.txt\",\"sha\":\"s1\",\"type\":\"file\",\"size\":5}");
        assertEquals(1, single.size());
        assertEquals("docs/hello.txt", single.get(0).path);

        assertEquals(0, GitHubClient.parseContents("").size());
        assertEquals(0, GitHubClient.parseContents("[]").size());
        try {
            GitHubClient.parseContents("[broken");
            fail("broken JSON should fail");
        } catch (IOException expected) {
            // expected
        }
    }

    @Test
    public void webUrls_preferHtmlUrlAndEncodeSpacesAndUnicode() {
        GitHubClient.Repo repo = new GitHubClient.Repo();
        repo.fullName = "octocat/notes";
        repo.ownerLogin = "octocat";
        repo.name = "notes";
        repo.defaultBranch = "main";
        assertEquals("https://github.com/octocat/notes", GitHubClient.repoWebUrl(repo));

        repo.htmlUrl = "https://github.com/octocat/notes";
        assertEquals("https://github.com/octocat/notes", GitHubClient.repoWebUrl(repo));
        repo.htmlUrl = "javascript:alert(1)";
        assertEquals("https://github.com/octocat/notes", GitHubClient.repoWebUrl(repo));

        String fileUrl = GitHubClient.fileWebUrl(repo, "docs/我的 笔记.md", "main");
        assertTrue(fileUrl, fileUrl.startsWith("https://github.com/octocat/notes/blob/main/docs/"));
        assertTrue(fileUrl, fileUrl.endsWith(".md"));
        assertFalse(fileUrl, fileUrl.contains(" "));
        assertFalse(fileUrl, fileUrl.contains("我的"));

        String fallbackBranch = GitHubClient.fileWebUrl(repo, "README.md", null);
        assertEquals("https://github.com/octocat/notes/blob/main/README.md", fallbackBranch);
        assertNotNull(GitHubClient.fileWebUrl(null, "a", "b"));
    }

    @Test
    public void authStore_profileFieldsAreNonSecretAndClearable() {
        Context ctx = ApplicationProvider.getApplicationContext();
        AuthStore.clear(ctx);
        assertFalse(AuthStore.hasSession(ctx));
        assertNull(AuthStore.getToken(ctx));

        GitHubClient.User user = new GitHubClient.User();
        user.login = "octocat";
        user.name = "The Octocat";
        user.avatarUrl = "https://example.test/a.png";
        AuthStore.updateProfile(ctx, user);
        assertEquals("octocat", AuthStore.getLogin(ctx));
        assertEquals("The Octocat", AuthStore.getName(ctx));
        assertEquals("https://example.test/a.png", AuthStore.getAvatarUrl(ctx));
        // Profile alone is not a session: the encrypted token must exist too.
        assertFalse(AuthStore.hasSession(ctx));

        try {
            AuthStore.saveSession(ctx, "   ", user);
            fail("blank token must be rejected before touching the Keystore");
        } catch (IllegalArgumentException expected) {
            // expected
        } catch (Exception other) {
            fail("unexpected exception: " + other);
        }
        AuthStore.clear(ctx);
        assertEquals("", AuthStore.getLogin(ctx));
        assertEquals("", AuthStore.getAvatarUrl(ctx));
        assertFalse(AuthStore.hasSession(ctx));
    }

    @Test
    public void errorMessages_areLocalizedAndActionable_throughStatusCodes() {
        GitHubClient.GitHubException unauthorized = new GitHubClient.GitHubException(401, "x", "");
        assertTrue(unauthorized.isUnauthorized());
        GitHubClient.GitHubException rate = new GitHubClient.GitHubException(403, "请求过于频繁", "API rate limit exceeded");
        assertFalse(rate.isUnauthorized());
        assertEquals(403, rate.status);
        assertEquals("请求过于频繁", rate.getMessage());
        assertEquals("API rate limit exceeded", rate.apiMessage);
    }
}
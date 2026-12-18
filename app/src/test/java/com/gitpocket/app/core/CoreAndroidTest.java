package com.gitpocket.app.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;

import androidx.test.core.app.ApplicationProvider;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.List;

/** Android-dependent tests for URL rules, local stores and preferences. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class CoreAndroidTest {
    private Context context;

    @Before
    public void setUp() {
        context = ApplicationProvider.getApplicationContext();
        context.getSharedPreferences("gitpocket_prefs", Context.MODE_PRIVATE).edit().clear().commit();
        context.getSharedPreferences("gitpocket_records", Context.MODE_PRIVATE).edit().clear().commit();
    }

    // ---------------------------------------------------------------------------------------------
    // GitHubLinks
    // ---------------------------------------------------------------------------------------------

    @Test
    public void normalizeInput_keepsHttpsAndUpgradesHttp() {
        assertEquals("https://github.com/owner/repo", GitHubLinks.normalizeInput("https://github.com/owner/repo"));
        assertEquals("https://github.com/owner/repo", GitHubLinks.normalizeInput("  https://github.com/owner/repo  "));
        assertEquals("https://github.com/owner/repo", GitHubLinks.normalizeInput("http://github.com/owner/repo"));
        assertEquals("https://github.com", GitHubLinks.normalizeInput("github.com"));
        assertEquals("https://gist.github.com/foo", GitHubLinks.normalizeInput("gist.github.com/foo"));
    }

    @Test
    public void normalizeInput_turnsKeywordsIntoRepositorySearch() {
        assertEquals(GitHubLinks.searchUrl("android webview"), GitHubLinks.normalizeInput("android webview"));
        assertTrue(GitHubLinks.searchUrl("中文").contains("type=repositories"));
        String url = GitHubLinks.normalizeInput("webkit");
        assertTrue(url.startsWith(GitHubLinks.SEARCH_PREFIX));
        assertTrue(url.endsWith("&type=repositories"));
        assertEquals(null, GitHubLinks.normalizeInput(null));
        assertEquals(null, GitHubLinks.normalizeInput("   "));
    }

    @Test
    public void normalizeUrl_andDisplayHelpers() {
        assertEquals(GitHubLinks.HOME, GitHubLinks.normalizeUrl(null));
        assertEquals(GitHubLinks.HOME, GitHubLinks.normalizeUrl(""));
        assertEquals("https://example.com/a", GitHubLinks.normalizeUrl("http://example.com/a"));
        assertEquals("https://example.com/a", GitHubLinks.normalizeUrl("example.com/a"));
        assertEquals("about:blank", GitHubLinks.normalizeUrl("about:blank"));

        assertEquals("github.com/owner/repo", GitHubLinks.displayUrl("https://github.com/owner/repo/"));
        assertEquals("example.com", GitHubLinks.displayUrl("https://www.example.com/"));
        assertEquals("新标签页", GitHubLinks.displayUrl(""));
        assertEquals("新标签页", GitHubLinks.displayUrl("about:blank"));

        assertEquals("github.com/owner/repo", GitHubLinks.fallbackTitle("https://github.com/owner/repo/"));
        assertEquals("新标签页", GitHubLinks.fallbackTitle(""));
        assertEquals("github.com/a", GitHubLinks.fallbackTitle("https://github.com/a#readme"));
        assertEquals("github.com/foo", GitHubLinks.cleanTitle("https://github.com/foo", "https://github.com/foo"));
        assertEquals("Title line", GitHubLinks.cleanTitle("  Title\n  line  ", "https://github.com/foo"));
        assertEquals("github.com/foo", GitHubLinks.cleanTitle(null, "https://github.com/foo"));
    }

    @Test
    public void hostChecks_andRecordableRules() {
        assertTrue(GitHubLinks.isGithubHost("https://github.com/a"));
        assertTrue(GitHubLinks.isGithubHost("https://gist.github.com/a"));
        assertTrue(GitHubLinks.isGithubHost("https://raw.githubusercontent.com/a/b"));
        assertTrue(GitHubLinks.isGithubHost("https://foo.github.io"));
        assertTrue(GitHubLinks.isGithubHost("https://github.blog/x"));
        assertFalse(GitHubLinks.isGithubHost("https://evil-github.com/a"));
        assertFalse(GitHubLinks.isGithubHost("https://github.com.evil.example/a"));

        assertTrue(GitHubLinks.isRecordable("https://github.com/owner/repo"));
        assertFalse(GitHubLinks.isRecordable("https://github.com/logout?return_to=x"));
        assertFalse(GitHubLinks.isRecordable("https://github.com/login?return_to=x"));
        assertFalse(GitHubLinks.isRecordable("https://example.com/"));
        assertFalse(GitHubLinks.isRecordable("about:blank"));

        assertEquals("G", GitHubLinks.siteInitial("https://github.com/x"));
        assertEquals("E", GitHubLinks.siteInitial("https://www.example.com"));
        assertEquals("E", GitHubLinks.siteInitial("https://m.example.com"));
        assertEquals("G", GitHubLinks.siteInitial(""));
        assertEquals("github.com", GitHubLinks.hostOf("https://GitHub.com/x"));
    }

    @Test
    public void downloadAccelerationRules_onlyCoverPrefixFriendlyLinks() {
        assertTrue(GitHubLinks.isAcceleratableDownload("https://github.com/owner/repo/releases/download/v1/app.apk"));
        assertTrue(GitHubLinks.isAcceleratableDownload("https://github.com/owner/repo/archive/refs/heads/main.zip"));
        assertTrue(GitHubLinks.isAcceleratableDownload("https://raw.githubusercontent.com/owner/repo/main/README.md"));
        assertTrue(GitHubLinks.isAcceleratableDownload("https://gist.githubusercontent.com/u/id/raw/a.txt"));
        assertTrue(GitHubLinks.isAcceleratableDownload("https://codeload.github.com/owner/repo/zip/refs/heads/main"));

        assertFalse(GitHubLinks.isAcceleratableDownload("https://github.com/owner/repo"));
        assertFalse(GitHubLinks.isAcceleratableDownload("https://github.com/owner/repo/issues/1"));
        assertFalse(GitHubLinks.isAcceleratableDownload("https://github.com/owner/repo/releases/tag/v1"));
        assertFalse(GitHubLinks.isAcceleratableDownload("https://objects.githubusercontent.com/foo"));
        assertFalse(GitHubLinks.isAcceleratableDownload("http://raw.githubusercontent.com/a/b"));
        assertFalse(GitHubLinks.isAcceleratableDownload(null));
    }

    @Test
    public void gatewayNormalizationAndPrefixing() {
        assertEquals("https://gh-proxy.com/", GitHubLinks.normalizeGateway(null));
        assertEquals("https://gh-proxy.com/", GitHubLinks.normalizeGateway("  "));
        assertEquals("https://gh-proxy.com/", GitHubLinks.normalizeGateway("gh-proxy.com"));
        assertEquals("https://gh-proxy.com/", GitHubLinks.normalizeGateway("http://gh-proxy.com"));
        assertEquals("https://example.com/gh/", GitHubLinks.normalizeGateway("https://example.com/gh"));
        assertEquals("https://example.com/gh/", GitHubLinks.normalizeGateway("https://example.com/gh/"));

        String orig = "https://raw.githubusercontent.com/owner/repo/main/a.txt";
        assertEquals("https://gh-proxy.com/" + orig, GitHubLinks.gatewayUrl("https://gh-proxy.com/", orig));
        String already = "https://gh-proxy.com/" + orig;
        assertEquals(already, GitHubLinks.gatewayUrl("https://gh-proxy.com/", already));
        String upgraded = "https://raw.githubusercontent.com/a/b";
        assertEquals("https://gh-proxy.com/" + upgraded, GitHubLinks.gatewayUrl(null, "http://raw.githubusercontent.com/a/b"));
        assertEquals("https://github.com/", GitHubLinks.normalizeUrl(null));
    }

    // ---------------------------------------------------------------------------------------------
    // RecordStore / DownloadStore
    // ---------------------------------------------------------------------------------------------

    @Test
    public void recordStore_dedupesCapsAndSharesStateAcrossInstances() {
        RecordStore store = new RecordStore(context, "bookmarks", 3);
        assertEquals(0, store.size());
        assertFalse(store.contains("https://github.com/a"));

        store.add("Repo A", "https://github.com/a");
        store.add("Repo B", "https://github.com/b");
        store.add("Repo C", "https://github.com/c");
        assertEquals(3, store.size());
        assertEquals("Repo C", store.all().get(0).title);

        // Re-adding an existing URL moves it to the top and updates the title.
        store.add("Repo A2", "https://github.com/a");
        List<RecordItem> items = store.all();
        assertEquals(3, items.size());
        assertEquals("Repo A2", items.get(0).title);
        assertEquals("https://github.com/a", items.get(0).url);
        assertTrue(store.contains("https://github.com/a"));
        assertTrue(items.get(0).timestamp > 0);

        // Cap is enforced.
        store.add("Repo D", "https://github.com/d");
        assertEquals(3, store.size());
        assertFalse(store.contains("https://github.com/b"));

        // Blank URL ignored; blank title gets fallback.
        store.add("No URL", "");
        store.add("   ", "https://github.com/e");
        assertEquals("github.com/e", store.all().get(0).title);

        // Another instance sees the same persisted data and can reload.
        RecordStore second = new RecordStore(context, "bookmarks", 10);
        assertTrue(second.contains("https://github.com/a"));
        second.remove("https://github.com/a");
        assertFalse(second.contains("https://github.com/a"));
        // The first instance refreshes to pick up the change made by the second instance.
        assertTrue(store.contains("https://github.com/a"));
        store.reload();
        assertFalse(store.contains("https://github.com/a"));

        second.clear();
        assertEquals(0, second.size());
        store.reload();
        assertEquals(0, store.size());
    }

    @Test
    public void recordStore_survivesCorruptedStorage() {
        context.getSharedPreferences("gitpocket_records", Context.MODE_PRIVATE)
                .edit().putString("history", "{not json").commit();
        RecordStore store = new RecordStore(context, "history", 10);
        assertEquals(0, store.size());
        store.add("X", "https://github.com/x");
        assertEquals(1, store.size());
    }

    @Test
    public void downloadStore_persistsAndRemovesRecords() {
        DownloadStore store = new DownloadStore(context);
        assertEquals(0, store.all().size());
        store.add(new DownloadRecord(101L, "https://github.com/a/releases/download/v1/a.apk", "a.apk", 1700000000000L, true));
        store.add(null);
        store.add(new DownloadRecord(102L, "https://raw.githubusercontent.com/a/b", "b.txt", 1700000001000L, false));
        assertEquals(2, store.all().size());
        assertEquals(102L, store.all().get(0).id);
        assertTrue(store.all().get(1).accelerated);

        DownloadStore second = new DownloadStore(context);
        assertEquals(2, second.all().size());
        assertEquals("b.txt", second.all().get(0).fileName);
        second.remove(101L);
        assertEquals(1, second.all().size());
        assertEquals(102L, second.all().get(0).id);
        second.clear();
        assertEquals(0, second.all().size());
        assertEquals(0, new DownloadStore(context).all().size());
    }

    @Test
    public void downloadRecord_rejectsInvalidJson() {
        assertEquals(null, DownloadRecord.fromJson(null));
        assertEquals(null, DownloadRecord.fromJson(new org.json.JSONObject()));
        DownloadRecord rec = new DownloadRecord(7L, "https://x/y", "y", 123L, true);
        DownloadRecord parsed = DownloadRecord.fromJson(rec.toJson());
        assertNotNull(parsed);
        assertEquals(7L, parsed.id);
        assertEquals("https://x/y", parsed.sourceUrl);
        assertEquals("y", parsed.fileName);
        assertEquals(123L, parsed.timestamp);
        assertTrue(parsed.accelerated);
    }

    // ---------------------------------------------------------------------------------------------
    // AppPrefs
    // ---------------------------------------------------------------------------------------------

    @Test
    public void prefs_haveSensibleDefaultsAndPersistChanges() {
        assertEquals(AppPrefs.THEME_SYSTEM, AppPrefs.getThemeMode(context));
        assertEquals("ali", AppPrefs.getProviderId(context));
        assertFalse(AppPrefs.isDesktopMode(context));
        assertFalse(AppPrefs.isGatewayEnabled(context));
        assertEquals("https://gh-proxy.com/", AppPrefs.getGatewayUrl(context));
        assertEquals(0, AppPrefs.getLastMainTab(context));

        AppPrefs.setThemeMode(context, AppPrefs.THEME_DARK);
        AppPrefs.setProviderId(context, "dnspod");
        AppPrefs.setDesktopMode(context, true);
        AppPrefs.setGatewayEnabled(context, true);
        AppPrefs.setGatewayUrl(context, "https://example.com/gh/");
        AppPrefs.setLastMainTab(context, 2);

        assertEquals(AppPrefs.THEME_DARK, AppPrefs.getThemeMode(context));
        assertEquals("dnspod", AppPrefs.getProviderId(context));
        assertTrue(AppPrefs.isDesktopMode(context));
        assertTrue(AppPrefs.isGatewayEnabled(context));
        assertEquals("https://example.com/gh/", AppPrefs.getGatewayUrl(context));
        assertEquals(2, AppPrefs.getLastMainTab(context));

        AppPrefs.setGatewayUrl(context, "   ");
        assertEquals(AppPrefs.DEFAULT_GATEWAY, AppPrefs.getGatewayUrl(context));
    }
}
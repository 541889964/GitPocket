package com.gitpocket.app.github;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Assume;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * Opt-in live smoke test against the real GitHub REST API. It only runs when
 * GITPOCKET_LIVE_TOKEN is set (a PAT with repo + delete_repo), creates a uniquely
 * named temporary private repo and always deletes it afterwards.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class GitHubLiveApiTest {

    @Test
    public void liveCrudRoundTrip_createsUploadsEditsDeletesAndCleansUp() throws Exception {
        String raw = System.getenv("GITPOCKET_LIVE_TOKEN");
        Assume.assumeTrue("set GITPOCKET_LIVE_TOKEN to run the live GitHub API smoke test",
                raw != null && !raw.trim().isEmpty());
        GitHubClient client = new GitHubClient(raw.trim());
        GitHubClient.User me = client.getUser();
        assertNotNull(me.login);
        assertFalse(me.login.isEmpty());

        String repoName = "gitpocket-smoke-" + Long.toString(System.currentTimeMillis(), 36);
        boolean created = false;
        try {
            GitHubClient.Repo repo = client.createRepo(repoName, "GitPocket automated smoke test (temporary)", true);
            created = true;
            assertEquals(repoName, repo.repoName());
            assertEquals(me.login, repo.owner());
            assertEquals(me.login + "/" + repoName, repo.fullName);
            assertTrue("new repo must be private", repo.privateRepo);
            String branch = repo.defaultBranch;

            boolean listed = false;
            for (GitHubClient.Repo r : client.listOwnedRepos()) {
                if (r.fullName.equals(repo.fullName)) {
                    listed = true;
                    break;
                }
            }
            assertTrue("created repo should appear in owned repos", listed);

            List<GitHubClient.RepoContent> root = client.listContents(me.login, repoName, "", branch);
            assertFalse("auto_init should create README", root.isEmpty());
            assertNotNull(findByName(root, "README.md"));

            client.uploadFile(me.login, repoName, "hello.txt",
                    "hello GitPocket".getBytes(StandardCharsets.UTF_8),
                    "Add hello.txt via GitPocket", branch, null);
            client.uploadFile(me.login, repoName, "docs/notes.md",
                    "# Notes\n".getBytes(StandardCharsets.UTF_8),
                    "Add notes via GitPocket", branch, null);

            List<GitHubClient.RepoContent> afterUpload = client.listContents(me.login, repoName, "", branch);
            GitHubClient.RepoContent hello = findByName(afterUpload, "hello.txt");
            assertNotNull("hello.txt should exist after upload", hello);
            assertFalse(hello.isDir());
            GitHubClient.RepoContent docs = findByName(afterUpload, "docs");
            assertNotNull("nested directory should exist", docs);
            assertTrue(docs.isDir());

            List<GitHubClient.RepoContent> docsList = client.listContents(me.login, repoName, "docs", branch);
            assertEquals(1, docsList.size());
            assertEquals("notes.md", docsList.get(0).name);

            // Overwrite an existing file by supplying its blob sha.
            client.uploadFile(me.login, repoName, "hello.txt",
                    "updated GitPocket".getBytes(StandardCharsets.UTF_8),
                    "Update hello.txt via GitPocket", branch, hello.sha);
            List<GitHubClient.RepoContent> afterUpdate = client.listContents(me.login, repoName, "", branch);
            GitHubClient.RepoContent helloUpdated = findByName(afterUpdate, "hello.txt");
            assertNotNull(helloUpdated);
            assertFalse(helloUpdated.sha.equals(hello.sha));

            GitHubClient.Repo refreshed = client.getRepo(me.login, repoName);
            assertEquals(repo.fullName, refreshed.fullName);
            assertEquals(branch, refreshed.defaultBranch);

            GitHubClient.Repo pub = client.updateRepoPrivacy(me.login, repoName, false);
            assertFalse("privacy toggle to public", pub.privateRepo);
            GitHubClient.Repo priv = client.updateRepoPrivacy(me.login, repoName, true);
            assertTrue("privacy toggle back to private", priv.privateRepo);

            GitHubClient.RepoContent notes = docsList.get(0);
            client.deleteFile(me.login, repoName, notes.path, notes.sha, branch, "Delete notes via GitPocket");
            List<GitHubClient.RepoContent> afterDelete =
                    awaitRootWithout(client, me.login, repoName, branch, "docs", 2);
            assertEquals("only empty docs/ was removed; hello.txt and README remain", 2, afterDelete.size());
            assertNotNull(findByName(afterDelete, "hello.txt"));
            assertNotNull(findByName(afterDelete, "README.md"));
            assertEquals(null, findByName(afterDelete, "docs"));

            client.deleteFile(me.login, repoName, helloUpdated.path, helloUpdated.sha, branch,
                    "Delete hello.txt via GitPocket");
            List<GitHubClient.RepoContent> finalRoot =
                    awaitRootWithout(client, me.login, repoName, branch, "hello.txt", 1);
            assertEquals(1, finalRoot.size());
            assertEquals("README.md", finalRoot.get(0).name);

            // Delete repository inside the try block so we can verify the 404 afterwards.
            client.deleteRepo(me.login, repoName);
            created = false;
            try {
                client.getRepo(me.login, repoName);
                fail("deleted repo must not be readable anymore");
            } catch (GitHubClient.GitHubException e) {
                assertEquals(404, e.status);
            }
        } catch (GitHubClient.GitHubException e) {
            fail("GitHub API error status=" + e.status + " message=" + e.getMessage()
                    + " api=" + e.apiMessage);
        } finally {
            if (created) {
                try {
                    client.deleteRepo(me.login, repoName);
                } catch (Exception cleanupError) {
                    System.err.println("GitHubLiveApiTest cleanup failed: " + cleanupError.getMessage());
                }
            }
        }
    }

    /** GitHub's contents API can briefly serve a cached tree right after a commit; poll until settled. */
    private static List<GitHubClient.RepoContent> awaitRootWithout(GitHubClient client, String owner,
            String repo, String branch, String removedName, int expectedSize) throws Exception {
        List<GitHubClient.RepoContent> root = client.listContents(owner, repo, "", branch);
        long deadline = System.currentTimeMillis() + 8000L;
        while (System.currentTimeMillis() < deadline
                && (root.size() != expectedSize || findByName(root, removedName) != null)) {
            Thread.sleep(350L);
            root = client.listContents(owner, repo, "", branch);
        }
        return root;
    }

    private static GitHubClient.RepoContent findByName(List<GitHubClient.RepoContent> list, String name) {
        for (GitHubClient.RepoContent c : list) {
            if (name.equals(c.name)) {
                return c;
            }
        }
        return null;
    }
}
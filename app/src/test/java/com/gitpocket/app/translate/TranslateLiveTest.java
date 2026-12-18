package com.gitpocket.app.translate;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.content.Context;

import androidx.test.core.app.ApplicationProvider;

import org.junit.Assume;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.Arrays;
import java.util.List;

/**
 * Optional real-network smoke test. Skipped unless GITPOCKET_LIVE_TRANSLATE is set.
 * Verifies that the production engine (default endpoints + OkHttp client) can translate through
 * the live provider chain from this machine.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class TranslateLiveTest {
    @Test
    public void realTranslationSmoke() throws Exception {
        Assume.assumeTrue("set GITPOCKET_LIVE_TRANSLATE=1 to run",
                System.getenv("GITPOCKET_LIVE_TRANSLATE") != null);
        Context app = ApplicationProvider.getApplicationContext();
        app.getSharedPreferences("gitpocket_translate_cache", Context.MODE_PRIVATE)
                .edit().clear().commit();
        TranslateEngine engine = TranslateEngine.get(app);
        long stamp = System.currentTimeMillis();
        List<String> out = engine.translateNow(Arrays.asList(
                "Welcome to the repository settings page (" + stamp + ")",
                "Pull requests"), null);
        System.out.println("LIVE_TRANSLATE " + out);
        assertEquals(2, out.size());
        assertTrue("expected Chinese output: " + out.get(0),
                out.get(0).matches(".*[\\u4e00-\\u9fff].*"));
        assertTrue("expected Chinese output: " + out.get(1),
                out.get(1).matches(".*[\\u4e00-\\u9fff].*"));
    }
}
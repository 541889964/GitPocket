package com.gitpocket.app.dns;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import org.junit.Test;

import java.util.List;

/**
 * Optional real-network smoke test for the production hedging DoH client.
 * Enable with GITPOCKET_LIVE_DNS=1; skipped in normal offline runs.
 */
public class DohLiveTest {
    @Test
    public void productionClientResolvesFastAndServesCacheHits() throws Exception {
        assumeTrue("1".equals(System.getenv("GITPOCKET_LIVE_DNS")));
        DohClient client = new DohClient(DohProvider.ALI);
        try {
            long t0 = System.nanoTime();
            List<String> first = client.resolveIPv4("github.com");
            long coldMs = (System.nanoTime() - t0) / 1_000_000L;
            assertFalse(first.isEmpty());
            for (String ip : first) {
                assertTrue("bad IPv4: " + ip, ip.matches("\\d+\\.\\d+\\.\\d+\\.\\d+"));
            }

            long t1 = System.nanoTime();
            List<String> cached = client.resolveIPv4("github.com");
            long warmMs = (System.nanoTime() - t1) / 1_000_000L;
            assertFalse(cached.isEmpty());

            long t2 = System.nanoTime();
            List<String> api = client.resolveIPv4("api.github.com");
            long secondColdMs = (System.nanoTime() - t2) / 1_000_000L;
            assertFalse(api.isEmpty());

            System.out.println("DOH_LIVE github.com cold=" + coldMs + "ms warm=" + warmMs
                    + "ms api.github.com cold=" + secondColdMs + "ms ips=" + first);
            assertTrue("cold lookup should stay responsive but was " + coldMs + "ms", coldMs < 5000);
            assertTrue("cache hit should be near-instant but was " + warmMs + "ms", warmMs < 100);
        } finally {
            client.close();
        }
    }
}
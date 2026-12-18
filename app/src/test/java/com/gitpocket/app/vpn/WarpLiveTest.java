package com.gitpocket.app.vpn;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import com.wireguard.config.Config;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import java.util.List;

/** Optional real-network smoke test: registers a free WARP device via production WarpClient. */
@RunWith(RobolectricTestRunner.class)
@org.robolectric.annotation.Config(sdk = 33)
public class WarpLiveTest {
    @Test
    public void registerRealWarpProfileAndBuildConfig() throws Exception {
        assumeTrue("1".equals(System.getenv("GITPOCKET_LIVE_WARP")));
        WarpProfile profile = WarpClient.register();
        assertTrue(profile.isValid());
        assertTrue(profile.addressV4.matches("\\d+\\.\\d+\\.\\d+\\.\\d+"));
        assertTrue(profile.peerPublicKey.length() > 20);
        List<String> endpoints = WarpEndpoints.candidates(profile);
        assertFalse(endpoints.isEmpty());
        Config config = WarpTunnelConfig.build(profile, endpoints.get(0));
        assertTrue(config.toWgQuickString().contains("0.0.0.0/0"));
        System.out.println("WARP_LIVE host=" + profile.endpointHost + " v4=" + profile.addressV4
                + " candidates=" + endpoints);
    }
}
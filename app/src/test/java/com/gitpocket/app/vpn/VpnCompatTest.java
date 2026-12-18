package com.gitpocket.app.vpn;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Regression guard: VpnService.Builder.setMetered is API 29+, minSdk is 26. */
public class VpnCompatTest {
    @Test
    public void meteredOnlySupportedOnAndroid10AndAbove() {
        assertFalse(GitDnsVpnService.supportsMetered(26));
        assertFalse(GitDnsVpnService.supportsMetered(27));
        assertFalse(GitDnsVpnService.supportsMetered(28));
        assertTrue(GitDnsVpnService.supportsMetered(29));
        assertTrue(GitDnsVpnService.supportsMetered(34));
    }

    @Test
    public void ipv4OnlyTunnelAnswersAaaaAndHttpsLocally() {
        assertTrue(GitDnsVpnService.isLocalNoDataType(28)); // AAAA
        assertTrue(GitDnsVpnService.isLocalNoDataType(65)); // HTTPS/SVCB
        assertFalse(GitDnsVpnService.isLocalNoDataType(1)); // A
        assertFalse(GitDnsVpnService.isLocalNoDataType(16)); // TXT
    }
}
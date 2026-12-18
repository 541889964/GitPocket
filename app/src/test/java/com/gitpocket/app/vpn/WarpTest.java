package com.gitpocket.app.vpn;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import android.content.Context;

import androidx.test.core.app.ApplicationProvider;

import com.wireguard.config.Config;
import com.wireguard.config.Interface;
import com.wireguard.config.Peer;
import com.wireguard.crypto.KeyPair;

import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import java.io.IOException;
import java.net.InetAddress;
import java.util.List;

@RunWith(RobolectricTestRunner.class)
@org.robolectric.annotation.Config(sdk = 33)
public class WarpTest {
    private static final String SAMPLE_RESPONSE = "{"
            + "\"id\":\"42d49033-7ffc-4e11-a5f5-972fe254f5eb\","
            + "\"token\":\"94052000-4139-4782-a2fb-ad8d8429b3d8\","
            + "\"config\":{\"peers\":[{\"public_key\":\"bmXOC+F1FxEMF9dyiK2H5/1SUtzH0JuVo51h2wPfgyo=\","
            + "\"endpoint\":{\"v4\":\"162.159.192.10:0\",\"host\":\"engage.cloudflareclient.com:2408\",\"ports\":[2408,500,1701,4500]}}],"
            + "\"interface\":{\"addresses\":{\"v4\":\"172.16.0.2\",\"v6\":\"2606:4700:110:83e2:362b:d822:3ce:9d52\"}}}}";

    private static WarpProfile validProfile() throws Exception {
        KeyPair ours = new KeyPair();
        return WarpClient.parseRegistration(SAMPLE_RESPONSE, ours.getPrivateKey().toBase64());
    }

    @Test
    public void parseRegistration_extractsDeviceKeysAndAddresses() throws Exception {
        KeyPair ours = new KeyPair();
        WarpProfile p = WarpClient.parseRegistration(SAMPLE_RESPONSE, ours.getPrivateKey().toBase64());
        assertTrue(p.isValid());
        assertEquals("42d49033-7ffc-4e11-a5f5-972fe254f5eb", p.deviceId);
        assertEquals("94052000-4139-4782-a2fb-ad8d8429b3d8", p.token);
        assertEquals("bmXOC+F1FxEMF9dyiK2H5/1SUtzH0JuVo51h2wPfgyo=", p.peerPublicKey);
        assertEquals("172.16.0.2", p.addressV4);
        assertEquals("2606:4700:110:83e2:362b:d822:3ce:9d52", p.addressV6);
        assertEquals("162.159.192.10", p.endpointHost);
        assertEquals(p.peerPublicKey, WarpProfile.fromJson(p.toJson()).peerPublicKey);
    }

    @Test
    public void parseRegistration_rejectsIncompletePayload() {
        try {
            WarpClient.parseRegistration("{\"config\":null}", "priv");
            fail("expected IOException");
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("config") || expected.getMessage().contains("WARP"));
        }
    }

    @Test
    public void registrationRequest_carriesGeneratedWireGuardPublicKey() throws Exception {
        KeyPair pair = new KeyPair();
        String pub = pair.getPublicKey().toBase64();
        JSONObject body = new JSONObject(WarpClient.buildRequestBody(pub));
        assertEquals(pub, body.getString("key"));
        assertEquals("PC", body.getString("model"));
        assertEquals("en_US", body.getString("locale"));
        assertTrue(body.getString("tos").endsWith("Z"));
        assertFalse(pair.getPrivateKey().toBase64().equals(pub));
    }

    @Test
    public void candidates_prioritizesWorkingPortsAndLastEndpoint() throws Exception {
        WarpProfile p = validProfile();
        p.lastEndpoint = "162.159.192.10:4500";
        List<String> list = WarpEndpoints.candidates(p);
        assertEquals("162.159.192.10:4500", list.get(0));
        assertTrue(list.contains("162.159.192.10:1701"));
        assertTrue(list.contains("162.159.192.10:500"));
        assertTrue(list.contains("162.159.192.10:2408"));
        assertTrue(list.contains("162.159.192.1:1701"));
        assertEquals(7, list.size());
        assertEquals("162.159.192.10", WarpEndpoints.hostFromV4Endpoint("162.159.192.10:0"));
        assertEquals("162.159.192.10", WarpEndpoints.hostFromV4Endpoint("[162.159.192.10]:2408"));
        assertEquals("162.159.192.10", WarpEndpoints.hostFromV4Endpoint("engage.cloudflareclient.com:2408"));
    }

    @Test
    public void tunnelConfig_isFullTunnelWithWarpDnsAndMtu() throws Exception {
        WarpProfile p = validProfile();
        Config config = WarpTunnelConfig.build(p, "162.159.192.10:1701");
        Interface iface = config.getInterface();
        assertEquals(1280, iface.getMtu().get().intValue());
        assertEquals(2, iface.getAddresses().size());
        boolean hasV4Dns = false;
        for (InetAddress dns : iface.getDnsServers()) {
            if ("1.1.1.1".equals(dns.getHostAddress())) {
                hasV4Dns = true;
            }
        }
        assertTrue("WARP DNS 1.1.1.1 must be configured", hasV4Dns);
        assertEquals(1, config.getPeers().size());
        Peer peer = config.getPeers().get(0);
        assertEquals(2, peer.getAllowedIps().size());
        assertEquals(25, peer.getPersistentKeepalive().get().intValue());
        assertNotNull(peer.getEndpoint().get());
        assertTrue(peer.getEndpoint().get().toString().contains("162.159.192.10"));
        boolean hasV4Route = false;
        boolean hasV6Route = false;
        for (com.wireguard.config.InetNetwork network : peer.getAllowedIps()) {
            String text = network.toString();
            if ("0.0.0.0/0".equals(text)) {
                hasV4Route = true;
            }
            if (text.contains(":") && text.endsWith("/0")) {
                hasV6Route = true;
            }
        }
        assertTrue("IPv4 full route required", hasV4Route);
        assertTrue("IPv6 full route required", hasV6Route);
        String quick = config.toWgQuickString();
        assertTrue(quick.contains("0.0.0.0/0"));
        assertTrue(quick.contains("1.1.1.1"));
    }


    @Test
    public void encryptedPayload_packRoundTripsTwelveAndSixteenByteIv() {
        for (int ivLen : new int[]{12, 16}) {
            byte[] iv = new byte[ivLen];
            for (int i = 0; i < ivLen; i++) {
                iv[i] = (byte) (i * 7 + 3);
            }
            byte[] cipher = new byte[]{1, 2, 3, 4, 5};
            byte[][] parts = WarpStore.unpack(WarpStore.pack(iv, cipher));
            assertEquals(ivLen, parts[0].length);
            for (int i = 0; i < ivLen; i++) {
                assertEquals(iv[i], parts[0][i]);
            }
            for (int i = 0; i < cipher.length; i++) {
                assertEquals(cipher[i], parts[1][i]);
            }
        }
        try {
            WarpStore.unpack(new byte[]{0, 1, 2});
            fail("zero iv length must be rejected");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("payload"));
        }
    }

    @Test
    public void warpTrace_acceptsOnlyRealWarpEgress() {
        assertTrue(WarpEndpoints.isWarpTrace("h=1.1.1.1\nip=1.2.3.4\nwarp=on\ngateway=off\n"));
        assertTrue(WarpEndpoints.isWarpTrace("warp=plus\r\n"));
        assertFalse(WarpEndpoints.isWarpTrace("warp=off\n"));
        assertFalse(WarpEndpoints.isWarpTrace("warp=online\n"));
        assertFalse(WarpEndpoints.isWarpTrace(null));
    }

    @Test
    public void store_roundTripsProfileAndClear() throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        WarpStore.clear(context);
        WarpProfile p = validProfile();
        p.lastEndpoint = "162.159.192.10:1701";
        WarpStore.save(context, p);
        WarpProfile loaded = WarpStore.load(context);
        assertNotNull(loaded);
        assertEquals(p.privateKey, loaded.privateKey);
        assertEquals(p.peerPublicKey, loaded.peerPublicKey);
        assertEquals(p.addressV4, loaded.addressV4);
        assertEquals("162.159.192.10:1701", loaded.lastEndpoint);
        WarpStore.clear(context);
        assertEquals(null, WarpStore.load(context));
    }
}
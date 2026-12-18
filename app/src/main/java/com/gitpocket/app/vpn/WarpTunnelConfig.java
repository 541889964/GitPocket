package com.gitpocket.app.vpn;

import com.wireguard.config.Config;
import com.wireguard.config.Interface;
import com.wireguard.config.Peer;

/** Builds a full-tunnel WireGuard config (IPv4 + IPv6 default routes, WARP DNS). */
public final class WarpTunnelConfig {
    private WarpTunnelConfig() {
    }

    public static Config build(WarpProfile profile, String endpoint) throws Exception {
        if (profile == null || !profile.isValid()) {
            throw new IllegalArgumentException("WARP 配置不完整");
        }
        Interface.Builder ib = new Interface.Builder();
        ib.parsePrivateKey(profile.privateKey);
        StringBuilder addresses = new StringBuilder(profile.addressV4).append("/32");
        if (profile.addressV6 != null && !profile.addressV6.isEmpty()) {
            addresses.append(", ").append(profile.addressV6).append("/128");
        }
        ib.parseAddresses(addresses.toString());
        ib.parseDnsServers("1.1.1.1, 1.0.0.1");
        ib.setMtu(1280);

        Peer.Builder pb = new Peer.Builder();
        pb.parsePublicKey(profile.peerPublicKey);
        pb.parseAllowedIPs("0.0.0.0/0, ::/0");
        pb.parseEndpoint(endpoint);
        pb.parsePersistentKeepalive("25");

        return new Config.Builder()
                .setInterface(ib.build())
                .addPeer(pb.build())
                .build();
    }
}
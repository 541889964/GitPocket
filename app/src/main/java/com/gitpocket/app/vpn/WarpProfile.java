package com.gitpocket.app.vpn;

import org.json.JSONException;
import org.json.JSONObject;

/** Persisted Cloudflare WARP device profile (WireGuard keys + assigned tunnel addresses). */
public final class WarpProfile {
    public String deviceId = "";
    public String token = "";
    public String privateKey = "";
    public String peerPublicKey = "";
    public String addressV4 = "";
    public String addressV6 = "";
    public String endpointHost = "";
    public String lastEndpoint = "";

    public boolean isValid() {
        return !privateKey.isEmpty() && !peerPublicKey.isEmpty()
                && !addressV4.isEmpty() && !endpointHost.isEmpty();
    }

    public String toJson() throws JSONException {
        JSONObject o = new JSONObject();
        o.put("device_id", deviceId == null ? "" : deviceId);
        o.put("token", token == null ? "" : token);
        o.put("private_key", privateKey == null ? "" : privateKey);
        o.put("peer_public_key", peerPublicKey == null ? "" : peerPublicKey);
        o.put("address_v4", addressV4 == null ? "" : addressV4);
        o.put("address_v6", addressV6 == null ? "" : addressV6);
        o.put("endpoint_host", endpointHost == null ? "" : endpointHost);
        o.put("last_endpoint", lastEndpoint == null ? "" : lastEndpoint);
        return o.toString();
    }

    public static WarpProfile fromJson(String json) throws JSONException {
        JSONObject o = new JSONObject(json);
        WarpProfile p = new WarpProfile();
        p.deviceId = o.optString("device_id", "");
        p.token = o.optString("token", "");
        p.privateKey = o.optString("private_key", "");
        p.peerPublicKey = o.optString("peer_public_key", "");
        p.addressV4 = o.optString("address_v4", "");
        p.addressV6 = o.optString("address_v6", "");
        p.endpointHost = o.optString("endpoint_host", "");
        p.lastEndpoint = o.optString("last_endpoint", "");
        return p;
    }
}
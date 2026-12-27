package org.telegram.utils.proxy;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.xrayrust.mobile.XrayVlessUrlImporter;

import java.util.Locale;

/** Profiles keep the user's original text. Only the runtime copy gets a local listener. */
public final class XrayProfile {
    private XrayProfile() {}

    private static JSONObject config(String input) throws JSONException {
        if (input.regionMatches(true, 0, "vless://", 0, 8)) {
            input = XrayVlessUrlImporter.INSTANCE.profile(input).getConfigJson();
        }
        JSONObject root = new JSONObject(input);
        if (!root.has("outbounds") && root.has("protocol")) {
            root = new JSONObject().put("outbounds", new JSONArray().put(root));
        }
        return root;
    }

    public static ProxySettings parse(String raw) {
        if (raw == null || raw.length() > 262144) return null;
        String text = raw.trim();
        try {
            JSONArray out = config(text).getJSONArray("outbounds");
            for (int i = 0; i < out.length(); i++) {
                JSONObject node = out.getJSONObject(i);
                String protocol = node.getString("protocol").toLowerCase(Locale.ROOT);
                if (protocol.isEmpty() || protocol.equals("freedom") || protocol.equals("blackhole")
                        || protocol.equals("direct") || protocol.equals("dns") || protocol.equals("block")) continue;
                JSONObject settings = node.getJSONObject("settings");
                JSONArray servers = settings.optJSONArray("vnext");
                if (servers == null) servers = settings.optJSONArray("servers");
                JSONObject server = servers == null ? settings : servers.getJSONObject(0);
                String address = server.optString("address", "");
                if (!address.matches("[a-zA-Z0-9._:\\[\\]-]{1,253}")) address = "Xray";
                int port = server.optInt("port", 0);
                if (port > 0 && port <= 65535) address += ":" + port;
                return ProxySettings.builder().setType(ProxySettings.Type.XRAY).setAddress(address)
                        .setSecret(text).build();
            }
        } catch (Exception ignored) {
            // Parser errors may contain private credentials.
        }
        return null;
    }

    public static String localConfig(String text, int port, String user, String password) throws JSONException {
        JSONObject root = config(text);
        JSONArray old = root.optJSONArray("inbounds");
        String tag = "catogram-in";
        if (old != null) {
            for (int i = 0; i < old.length(); i++) {
                JSONObject entry = old.optJSONObject(i);
                if (entry == null) continue;
                String protocol = entry.optString("protocol");
                if (i == 0 || "socks".equals(protocol) || "tun".equals(protocol)) {
                    tag = entry.optString("tag", "catogram-in");
                    if ("socks".equals(protocol) || "tun".equals(protocol)) break;
                }
            }
        }
        JSONObject account = new JSONObject().put("user", user).put("pass", password);
        JSONObject settings = new JSONObject().put("auth", "password").put("udp", false)
                .put("accounts", new JSONArray().put(account));
        JSONObject inbound = new JSONObject().put("tag", tag).put("protocol", "socks")
                .put("listen", "127.0.0.1").put("port", port).put("settings", settings);
        root.put("inbounds", new JSONArray().put(inbound));
        // No TUN, file logging, management endpoints or additional listeners in app-only mode.
        for (String key : new String[]{"log", "api", "stats", "metrics", "reverse", "fakedns", "observatory", "burstObservatory"}) {
            root.remove(key);
        }
        JSONObject dns = root.optJSONObject("dns");
        if (dns != null) dns.remove("fakeIp");
        return root.toString();
    }
}

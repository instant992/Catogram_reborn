package org.telegram.utils.proxy;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/** Maps /api/servers to app-only Xray profiles. */
public final class FoxCatalog {
    private FoxCatalog() {}

    public static Map<Long, ProxySettings> parse(JSONObject response, boolean linked) throws Exception {
        if (!response.getBoolean("success")) throw new IllegalArgumentException();
        boolean sponsor = linked && Boolean.TRUE.equals(response.get("is_sponsor"));
        Map<Long, ProxySettings> result = new LinkedHashMap<>();
        for (String group : new String[]{"lte", "wifi"}) {
            JSONArray rows = response.getJSONArray(group);
            if (rows.length() > 200) throw new IllegalArgumentException();
            for (int i = 0; i < rows.length(); i++) {
                JSONObject row = rows.getJSONObject(i);
                boolean restricted = !Boolean.FALSE.equals(row.get("sponsorOnly"));
                if (restricted && !sponsor) continue;
                long id = row.getLong("id");
                if (id <= 0 || result.containsKey(id)) throw new IllegalArgumentException();
                String network = row.getString("network").toLowerCase(Locale.ROOT);
                String host = row.getString("address").trim();
                int port = row.getInt("port");
                if (host.isEmpty() || port <= 0 || port > 65535) throw new IllegalArgumentException();
                String protocol = row.optString("protocol", "vless").toLowerCase(Locale.ROOT);
                if (!protocol.equals("vless") && !protocol.equals("vmess") && !protocol.equals("trojan")
                        && !protocol.equals("hysteria2") && !protocol.equals("shadowsocks") && !protocol.equals("wireguard")) continue;
                String supplied = row.optString("config", "").trim();
                String config;
                if (!supplied.isEmpty()) {
                    JSONObject suppliedJson = new JSONObject(supplied);
                    JSONArray outbounds = suppliedJson.optJSONArray("outbounds");
                    if (outbounds == null || outbounds.length() == 0 || !outbounds.getJSONObject(0).has("protocol")) continue;
                    outbounds.getJSONObject(0).put("tag", "catogram-" + group + (restricted ? "-sponsor-" : "-") + id);
                    config = suppliedJson.toString();
                } else {
                    config = buildConfig(row, group, restricted, id, host, port, protocol);
                }
                String label = cleanLabel(row.getString("name"));
                String category = group.equals("lte") ? "LTE" : "WiFi";
                if (!label.toLowerCase(Locale.ROOT).startsWith(group)) label = category + " · " + label;
                result.put(id, ProxySettings.builder().setType(ProxySettings.Type.XRAY)
                        .setAddress(label)
                        .setSecret(config).build());
            }
        }
        return result;
    }

    private static String buildConfig(JSONObject row, String group, boolean restricted, long id,
                                      String host, int port, String protocol) throws Exception {
        String credential = row.optString("uuid", "");
        JSONObject outbound = new JSONObject().put("tag", "catogram-" + group + (restricted ? "-sponsor-" : "-") + id)
                .put("protocol", protocol);
        if (protocol.equals("vless") || protocol.equals("vmess")) {
            JSONObject user = new JSONObject().put("id", uuid(credential))
                    .put("encryption", protocol.equals("vless") ? "none" : "auto");
            String flow = row.optString("flow", "");
            if (!flow.isEmpty()) user.put("flow", flow);
            JSONObject node = new JSONObject().put("address", host).put("port", port)
                    .put("users", new JSONArray().put(user));
            outbound.put("settings", new JSONObject().put(protocol.equals("vless") ? "vnext" : "vnext", new JSONArray().put(node)));
            // VMess uses the same vnext shape in Xray, with encryption auto.
        } else if (protocol.equals("trojan") || protocol.equals("hysteria2") || protocol.equals("shadowsocks")) {
            JSONObject server = new JSONObject().put("address", host).put("port", port)
                    .put("password", credential);
            if (protocol.equals("shadowsocks")) server.put("method", row.optString("method", "chacha20-ietf-poly1305"));
            outbound.put("settings", new JSONObject().put("servers", new JSONArray().put(server)));
        } else {
            JSONObject peer = new JSONObject().put("publicKey", row.optString("publicKey", ""))
                    .put("endpoint", host + ":" + port);
            outbound.put("settings", new JSONObject().put("secretKey", credential)
                    .put("peers", new JSONArray().put(peer)));
        }
        JSONObject stream = new JSONObject().put("network", row.optString("network", "tcp"))
                .put("security", "reality").put("realitySettings", new JSONObject()
                        .put("serverName", row.optString("sni", host)).put("publicKey", row.optString("publicKey", ""))
                        .put("shortId", row.optString("shortId", "")).put("fingerprint", row.optString("fingerprint", "chrome")));
        if (protocol.equals("vless") || protocol.equals("vmess")) {
            outbound.put("streamSettings", stream);
            if ("grpc".equals(row.optString("network"))) stream.put("grpcSettings",
                    new JSONObject().put("serviceName", row.optString("serviceName", "")));
        }
        return new JSONObject().put("outbounds", new JSONArray().put(outbound)).toString();
    }

    private static String uuid(String value) {
        try { return UUID.fromString(value).toString(); }
        catch (Exception ignored) { return UUID.nameUUIDFromBytes(value.getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString(); }
    }

    private static String cleanLabel(String value) {
        return value.trim().replaceFirst("(?i)^FoxCloud\\s*[·:|-]?\\s*", "").replaceFirst(" [★♥]$", "");
    }

    public static String displayName(ProxySettings settings) {
        return id(settings) == 0 ? settings.getAddress() : cleanLabel(settings.getAddress());
    }

    public static String protocol(ProxySettings settings) {
        if (settings == null || settings.getType() != ProxySettings.Type.XRAY) return "";
        try {
            JSONArray outbounds = new JSONObject(settings.getXrayConfig()).optJSONArray("outbounds");
            if (outbounds != null) for (int i = 0; i < outbounds.length(); i++) {
                String value = outbounds.optJSONObject(i).optString("protocol", "").toLowerCase(Locale.ROOT);
                if (!value.isEmpty() && !value.equals("freedom") && !value.equals("blackhole")) return value;
            }
        } catch (Exception ignored) { }
        return "xray";
    }

    public static boolean isSponsor(ProxySettings settings) {
        return settings.catalogTag.contains("-sponsor-") || (settings.catalogTag.startsWith("fox-")
                && (settings.getAddress().endsWith(" ★") || settings.getAddress().endsWith(" ♥")));
    }

    public static boolean matches(ProxySettings settings, boolean wifi) {
        if (settings.catalogTag.isEmpty()) return true;
        boolean isWifi = settings.catalogTag.startsWith("fox-")
                ? displayName(settings).toLowerCase(Locale.ROOT).startsWith("wifi")
                : settings.catalogTag.startsWith("catogram-wifi-");
        return wifi == isWifi;
    }

    public static long id(ProxySettings settings) {
        String tag = settings.catalogTag;
        return tag.isEmpty() ? 0 : Long.parseLong(tag.substring(tag.lastIndexOf('-') + 1));
    }

    static String catalogTag(String config, String address) {
        if (!config.startsWith("{") || (!config.contains("catogram-") && !config.contains("fox-"))) return "";
        try {
            String tag = new JSONObject(config).getJSONArray("outbounds").getJSONObject(0).getString("tag");
            if (tag.matches("catogram-(lte|wifi)-(sponsor-)?[0-9]+") ||
                    (address.startsWith("FoxCloud · ") && tag.matches("fox-[0-9]+"))) {
                if (Long.parseLong(tag.substring(tag.lastIndexOf('-') + 1)) > 0) return tag;
            }
        } catch (Exception ignored) {
        }
        return "";
    }
}



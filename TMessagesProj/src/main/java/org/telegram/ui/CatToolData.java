package org.telegram.ui;

import org.json.JSONObject;
import org.json.JSONArray;
import java.net.URL;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class CatToolData {
    private static final Pattern EXTERA_META = Pattern.compile("(?m)^\\s*__(id|name|description|author|version|icon|app_version|sdk_version)__\\s*=\\s*[\\\"']([^\\\"']*)[\\\"']");
    private static final String[] ADS = {"doubleclick.net", "googlesyndication.com", "googleadservices.com",
            "adservice.google.com", "adnxs.com", "adsrvr.org", "rubiconproject.com", "pubmatic.com",
            "ads.yahoo.com", "an.yandex.ru", "ad.mail.ru", "adfox.ru", "criteo.com", "criteo.net"};

    static boolean blocked(String host) {
        if (host == null) return false;
        host = host.toLowerCase(Locale.ROOT);
        if (host.endsWith(".")) host = host.substring(0, host.length() - 1);
        for (String domain : ADS) {
            if (host.equals(domain) || host.endsWith("." + domain)) return true;
        }
        return false;
    }

    static JSONObject plugin(String raw) throws Exception {
        if (raw.length() > 16384) throw new IllegalArgumentException();
        JSONObject p = new JSONObject(raw);
        String name = ((String)p.get("name")).trim();
        String action = (String)p.get("action");
        String template = (String)p.get("template");
        if (name.isEmpty() || name.length() > 48 || name.contains("\n") || name.contains("\r")
                || !("ai".equals(action) || "draft".equals(action)) || template.length() > 4096
                || !template.contains("{text}") || template.indexOf("{text}") != template.lastIndexOf("{text}")) {
            throw new IllegalArgumentException();
        }
        return new JSONObject().put("name", name).put("action", action).put("template", template);
    }

    static JSONObject exteraManifest(String raw) throws Exception {
        if (raw.length() > 262144 || !raw.contains("BasePlugin") || !raw.contains("__id__")) {
            throw new IllegalArgumentException();
        }
        JSONObject result = new JSONObject().put("kind", "extera-python").put("source", raw);
        Matcher matcher = EXTERA_META.matcher(raw);
        int count = 0;
        while (matcher.find()) {
            result.put(matcher.group(1), matcher.group(2));
            count++;
        }
        String id = result.optString("id", "").trim();
        String name = result.optString("name", "").trim();
        if (count < 2 || id.length() < 1 || id.length() > 64 || name.length() < 1 || name.length() > 96
                || !id.matches("[A-Za-z0-9_.-]+")) throw new IllegalArgumentException();
        return result;
    }

    static URL endpoint(String url) throws Exception {
        URL parsed = new URL(url);
        if (!"https".equals(parsed.getProtocol()) || parsed.getHost().isEmpty() || parsed.getUserInfo() != null
                || parsed.getRef() != null || parsed.getQuery() != null || url.contains("\\")
                || url.matches("(?s).*\\s.*")) throw new IllegalArgumentException();
        return parsed;
    }

    static JSONObject request(String model, String text) throws Exception {
        JSONObject message = new JSONObject().put("role", "user").put("content", text);
        return new JSONObject().put("model", model).put("stream", false).put("messages", new JSONArray().put(message));
    }

    private static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    static String html(JSONArray rows) {
        StringBuilder out = new StringBuilder("<!doctype html><meta charset=utf-8><title>Catogram</title>"
                + "<style>body{max-width:48rem;margin:auto;padding:1rem;font:16px sans-serif;overflow-wrap:anywhere}"
                + "article{white-space:pre-wrap;padding:1rem 0;border-bottom:1px solid #aaa}</style>");
        java.text.SimpleDateFormat format = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.ROOT);
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.optJSONObject(i);
            out.append("<article dir=auto><b>").append(escape(row.optString("sender"))).append("</b> · ")
                    .append(format.format(new java.util.Date(row.optLong("date") * 1000L))).append("<br>")
                    .append(escape(row.optString("text"))).append("</article>");
        }
        return out.toString();
    }
}

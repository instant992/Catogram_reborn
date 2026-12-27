package org.telegram.ui;

import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.text.InputType;
import android.text.TextUtils;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.messenger.*;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;

import java.io.*;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.net.ssl.HttpsURLConnection;

import static org.telegram.messenger.LocaleController.getString;

public final class CatTools {
    static final int EXPORT = 9015;
    private static String key = "";
    private static volatile Boolean filter;
    private final BaseFragment parent;
    private final ChatActivity chat;
    private final String selected;

    private CatTools(BaseFragment parent, String selected) {
        this.parent = parent;
        this.chat = parent instanceof ChatActivity ? (ChatActivity)parent : null;
        this.selected = selected;
    }

    private static SharedPreferences prefs() {
        return ApplicationLoader.applicationContext.getSharedPreferences("cat_tools", 0);
    }

    public static boolean blocked(String host) {
        if (filter == null) filter = prefs().getBoolean("filter", false);
        return filter && CatToolData.blocked(host);
    }

    private static boolean restricted(ChatActivity c) {
        return c.isSecretChat() || c.isPeerNoForwards() || c.getDialogId() == UserObject.VERIFY;
    }

    static boolean allowed(ChatActivity c, MessageObject m) {
        return !restricted(c) && m != null && m.messageOwner != null && m.getDialogId() == c.getDialogId()
                && m.getId() > 0 && m.isSent() && !m.isSponsored() && !m.isEphemeral() && !m.isSecret()
                && !m.isSecretMedia() && !m.messageOwner.noforwards && !m.isRestrictedMessage
                && !m.hasPaidMediaPreview() && m.type != MessageObject.TYPE_PAID_MEDIA && !m.hasMediaSpoilers()
                && !TextUtils.isEmpty(m.messageOwner.message);
    }

    private static void toast(int id) {
        AndroidUtilities.runOnUIThread(() -> Toast.makeText(ApplicationLoader.applicationContext,
                getString(id), Toast.LENGTH_SHORT).show());
    }

    private void later(Runnable action) {
        AndroidUtilities.runOnUIThread(() -> {
            if (parent.getParentActivity() != null && !parent.isPaused()) action.run();
        }, 120);
    }

    private AlertDialog.Builder dialog(String title) {
        return new AlertDialog.Builder(parent.getParentActivity()).setTitle(title)
                .setNegativeButton(getString(R.string.Cancel), null);
    }

    private void menu(String title, CharSequence[] choices, java.util.function.IntConsumer callback) {
        parent.showDialog(dialog(title).setItems(choices, (d, i) -> later(() -> callback.accept(i))).create());
    }

    public static void settings(BaseFragment parent) {
        new CatTools(parent, null).settings();
    }

    private void settings() {
        boolean on = prefs().getBoolean("filter", false);
        menu(getString(R.string.CatTools), new String[]{getString(R.string.CatAssist),
                getString(R.string.CatActions), getString(R.string.CatBlock) + " · " +
                getString(on ? R.string.NotificationsOn : R.string.NotificationsOff)}, i -> {
            if (i == 0) assistant(null);
            if (i == 1) plugins();
            if (i == 2) {
                prefs().edit().putBoolean("filter", !on).apply();
                filter = !on;
                settings();
            }
        });
    }

    static void chat(ChatActivity c, MessageObject message) {
        if (restricted(c) || message != null && !allowed(c, message)) {
            toast(R.string.CatRestricted);
            return;
        }
        CatTools tools = new CatTools(c, message == null ? null : message.messageOwner.message);
        tools.later(() -> {
            ArrayList<String> items = new ArrayList<>();
            items.add(getString(R.string.CatAssist));
            items.add(getString(R.string.CatActions));
            items.add(getString(R.string.CatPythonActions));
            if (message == null) items.add(getString(R.string.CatExport));
            tools.menu(getString(R.string.CatTools), items.toArray(new String[0]), i -> {
                if (i == 0) tools.assistant(tools.input());
                if (i == 1) tools.plugins();
                if (i == 2) CatPlugins.actions(c, message);
                if (i == 3) tools.export();
            });
        });
    }

    private String input() {
        if (selected != null) return selected;
        CharSequence draft = chat.getChatActivityEnterView() == null ? null : chat.getChatActivityEnterView().getFieldText();
        return draft == null ? "" : draft.toString();
    }

    private LinearLayout form() {
        LinearLayout layout = new LinearLayout(parent.getParentActivity());
        layout.setOrientation(LinearLayout.VERTICAL);
        int pad = AndroidUtilities.dp(20);
        layout.setPadding(pad, 0, pad, pad);
        return layout;
    }

    private EditText field(LinearLayout layout, String hint, String text, boolean multi) {
        EditText edit = new EditText(layout.getContext());
        edit.setTextColor(Theme.getColor(Theme.key_dialogTextBlack));
        edit.setHintTextColor(Theme.getColor(Theme.key_dialogTextGray));
        edit.setSingleLine(!multi);
        edit.setMaxLines(multi ? 8 : 1);
        edit.setHint(hint);
        edit.setText(text);
        edit.setTextSize(15);
        layout.addView(edit, -1, -2);
        return edit;
    }

    private void result(String title, String value) {
        AlertDialog.Builder builder = dialog(title).setMessage(value)
                .setPositiveButton(getString(R.string.Copy), (d, i) -> AndroidUtilities.addToClipboard(value));
        if (chat != null && chat.getChatActivityEnterView() != null && TextUtils.isEmpty(chat.getChatActivityEnterView().getFieldText())) {
            builder.setNegativeButton(getString(R.string.CatInsertDraft), (d, i) -> {
                if (chat.getChatActivityEnterView() != null && TextUtils.isEmpty(chat.getChatActivityEnterView().getFieldText())) {
                    chat.getChatActivityEnterView().setFieldText(value);
                }
            });
        }
        parent.showDialog(builder.create());
    }

    private JSONArray actions() {
        try {
            return new JSONArray(prefs().getString("actions", "[]"));
        } catch (Exception e) {
            return new JSONArray();
        }
    }

    private void plugins() {
        JSONArray list = actions();
        String[] names = new String[list.length() + 1];
        names[0] = getString(R.string.CatImportAction);
        for (int j = 0; j < list.length(); j++) names[j + 1] = list.optJSONObject(j).optString("name");
        menu(getString(R.string.CatActions), names, index -> {
            if (index == 0) {
                LinearLayout layout = form();
                EditText json = field(layout, "{\"name\":\"…\",\"action\":\"draft\",\"template\":\"… {text}\"}", "", true);
                parent.showDialog(dialog(names[0]).setMessage(getString(R.string.CatSchema)).setView(layout)
                        .setPositiveButton(getString(R.string.Save), (d, i) -> {
                            try {
                                JSONObject plugin;
                                String raw = json.getText().toString();
                                try {
                                    plugin = CatToolData.plugin(raw);
                                } catch (Exception ignored) {
                                    plugin = CatToolData.exteraManifest(raw);
                                    plugin.remove("source");
                                }
                                int j = 0;
                                while (j < list.length() && !names[j + 1].equals(plugin.getString("name"))) j++;
                                if (j >= 30) throw new IllegalArgumentException();
                                list.put(j, plugin);
                                prefs().edit().putString("actions", list.toString()).apply();
                                later(this::plugins);
                            } catch (Exception e) {
                                toast(R.string.CatBadAction);
                            }
                        }).create());
                return;
            }
            JSONObject plugin = list.optJSONObject(index - 1);
            String description = "extera-python".equals(plugin.optString("kind"))
                    ? getString(R.string.CatExteraUnsupported) + "\n" + plugin.optString("description")
                    : plugin.optString("action") + "\n" + plugin.optString("template");
            AlertDialog.Builder b = dialog(names[index]).setMessage(description)
                    .setNegativeButton(getString(R.string.Delete), (d, i) -> {
                        list.remove(index - 1);
                        prefs().edit().putString("actions", list.toString()).apply();
                        later(this::plugins);
                    });
            if (chat != null && !"extera-python".equals(plugin.optString("kind"))) b.setPositiveButton(getString(R.string.CatRunAction), (d, i) -> later(() -> {
                String value = plugin.optString("template").replace("{text}", input());
                if ("ai".equals(plugin.optString("action"))) assistant(value);
                else result(names[index], value);
            }));
            parent.showDialog(b.create());
        });
    }

    private void assistant(String initial) {
        LinearLayout layout = form();
        String endpoint = prefs().getString("endpoint", "");
        String model = prefs().getString("model", "");
        EditText ep = field(layout, getString(R.string.CatEndpoint), endpoint, false);
        EditText mo = field(layout, getString(R.string.CatModel), model, false);
        EditText prompt = field(layout, getString(R.string.CatPrompt), initial == null ? input() : initial, true);
        EditText token = field(layout, getString(R.string.CatApiKey), "", false);
        token.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        parent.showDialog(dialog(getString(R.string.CatAssist)).setMessage(getString(R.string.CatReview)).setView(layout)
                .setPositiveButton(getString(R.string.Send), (d, i) -> {
                    String u = ep.getText().toString().trim(), m = mo.getText().toString().trim();
                    String text = prompt.getText().toString();
                    try {
                        CatToolData.endpoint(u);
                        if (m.length() == 0 || m.length() > 128 || text.length() == 0 || text.length() > 12000) throw new Exception();
                        prefs().edit().putString("endpoint", u).putString("model", m).apply();
                        key = token.getText().toString();
                        request(u, m, text, key);
                    } catch (Exception e) {
                        toast(R.string.CatInvalidAI);
                    }
                }).create());
    }

    private void request(String endpoint, String model, String text, String bearer) {
        AlertDialog loading = new AlertDialog.Builder(parent.getParentActivity()).setTitle(getString(R.string.CatAssist))
                .setMessage(getString(R.string.Loading)).setNegativeButton(getString(R.string.Cancel), null).create();
        AtomicBoolean cancelled = new AtomicBoolean(false);
        loading.setOnCancelListener(d -> cancelled.set(true));
        parent.showDialog(loading);
        new Thread(() -> {
            String answer = null, error = null;
            HttpsURLConnection connection = null;
            try {
                URL url = CatToolData.endpoint(endpoint);
                connection = (HttpsURLConnection) url.openConnection();
                connection.setInstanceFollowRedirects(false);
                connection.setConnectTimeout(10000);
                connection.setReadTimeout(60000);
                connection.setRequestMethod("POST");
                connection.setDoOutput(true);
                connection.setRequestProperty("Content-Type", "application/json");
                if (!TextUtils.isEmpty(bearer)) connection.setRequestProperty("Authorization", "Bearer " + bearer);
                byte[] data = CatToolData.request(model, text).toString().getBytes(StandardCharsets.UTF_8);
                connection.getOutputStream().write(data);
                int status = connection.getResponseCode();
                InputStream stream = status >= 200 && status < 300 ? connection.getInputStream() : connection.getErrorStream();
                String body = stream == null ? "" : new String(readAll(stream), StandardCharsets.UTF_8);
                if (status < 200 || status >= 300) throw new IOException("HTTP " + status);
                JSONObject json = new JSONObject(body);
                answer = json.getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content");
                if (answer.length() > 30000) answer = answer.substring(0, 30000);
            } catch (Exception e) {
                error = e.getMessage() == null ? getString(R.string.ErrorOccurred) : e.getMessage();
            } finally {
                if (connection != null) connection.disconnect();
            }
            final String result = answer, failure = error;
            AndroidUtilities.runOnUIThread(() -> {
                if (cancelled.get() || parent.getParentActivity() == null) return;
                try { parent.dismissCurrentDialog(); } catch (Exception ignore) {}
                if (result != null) result(getString(R.string.CatAssist), result);
                else toast(R.string.ErrorOccurred);
            });
        }, "CatogramAI").start();
    }

    private byte[] readAll(InputStream input) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int n, total = 0;
        while ((n = input.read(buffer)) != -1 && total < 1024 * 1024) {
            out.write(buffer, 0, n); total += n;
        }
        input.close();
        return out.toByteArray();
    }

    private void export() {
        if (chat == null || restricted(chat)) { toast(R.string.CatRestricted); return; }
        JSONArray rows = new JSONArray();
        for (MessageObject message : chat.messages) {
            if (message == null || message.messageOwner == null || message.getDialogId() != chat.getDialogId()
                    || message.getId() <= 0 || message.isSponsored() || message.isEphemeral() || message.isSecret()
                    || message.isSecretMedia() || message.messageOwner.noforwards || message.isRestrictedMessage
                    || message.hasPaidMediaPreview() || message.type == MessageObject.TYPE_PAID_MEDIA
                    || message.hasMediaSpoilers() || TextUtils.isEmpty(message.messageOwner.message)) continue;
            try {
                JSONObject row = new JSONObject();
                row.put("id", message.getId());
                row.put("date", message.messageOwner.date);
                long fromId = message.getFromChatId();
                MessagesController controller = MessagesController.getInstance(message.currentAccount);
                TLRPC.User user = fromId > 0 ? controller.getUser(fromId) : null;
                TLRPC.Chat fromChat = fromId < 0 ? controller.getChat(-fromId) : null;
                String sender = user != null ? ContactsController.formatName(user.first_name, user.last_name)
                        : fromChat != null ? fromChat.title : "";
                row.put("sender", sender);
                row.put("text", message.messageOwner.message);
                rows.put(row);
            } catch (Exception ignore) {}
        }
        try {
            rows = sort(rows);
            String html = CatToolData.html(rows);
            chat.pendingCatExport = html;
            Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("text/html").putExtra(Intent.EXTRA_TITLE, "catogram-export.html");
            chat.startActivityForResult(intent, EXPORT);
        } catch (Exception e) { toast(R.string.ErrorOccurred); }
    }

    private JSONArray sort(JSONArray input) {
        ArrayList<JSONObject> values = new ArrayList<>();
        for (int i = 0; i < input.length(); i++) values.add(input.optJSONObject(i));
        values.sort(Comparator.comparingLong(o -> o.optLong("date")));
        JSONArray result = new JSONArray();
        for (JSONObject value : values) result.put(value);
        return result;
    }

    static void save(ChatActivity chat, Uri uri, String content) {
        new Thread(() -> {
            try (OutputStream out = ApplicationLoader.applicationContext.getContentResolver().openOutputStream(uri)) {
                if (out != null) out.write(content.getBytes(StandardCharsets.UTF_8));
                toast(R.string.CatSaved);
            } catch (Exception e) { toast(R.string.ErrorOccurred); }
        }, "CatogramExport").start();
    }
}


package org.telegram.ui;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.widget.EditText;
import android.widget.Toast;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.ScrollView;
import android.widget.LinearLayout;
import com.chaquo.python.PyObject;
import com.chaquo.python.Python;
import com.chaquo.python.android.AndroidPlatform;
import com.exteragram.messenger.plugins.PluginsController;
import org.json.*;
import org.telegram.tgnet.TLObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.messenger.*;
import org.telegram.messenger.SendMessagesHelper.SendMessageParams;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.Theme;
import java.io.*;
import java.util.*;

import static org.telegram.messenger.LocaleController.getString;

public final class CatPlugins {
    public static final int PICK = 9026;
    private static volatile PyObject engine;
    private static boolean started;
    static final java.util.concurrent.ExecutorService worker = java.util.concurrent.Executors.newSingleThreadExecutor();
    private static final ThreadLocal<Boolean> sending = new ThreadLocal<>();
    private static SharedPreferences prefs() {
        return ApplicationLoader.applicationContext.getSharedPreferences("python_plugins", 0);
    }
    private static File dir() {
        File root = new File(ApplicationLoader.applicationContext.getNoBackupFilesDir(), "plugins");
        root.mkdirs();
        return root;
    }
    private static File source(String id) {
        File plugin = new File(dir(), id + ".plugin");
        return plugin.exists() ? plugin : new File(dir(), id + ".elyx");
    }
    private static synchronized Python python() {
        if (!Python.isStarted()) Python.start(new AndroidPlatform(ApplicationLoader.applicationContext));
        return Python.getInstance();
    }

    private static synchronized PyObject runtime() {
        if (engine == null) {
            PyObject module = python().getModule("cat_plugins");
            module.callAttr("init", dir().getAbsolutePath(), prefs().getAll());
            engine = module;
        }
        return engine;
    }
    private static boolean active(String id) { return PluginsController.getInstance().isPluginActive(id); }
    private static void error(Throwable e) {
        String reason = e.getMessage();
        String label = reason == null ? e.getClass().getSimpleName() : reason.split("\\n")[0];
        AndroidUtilities.runOnUIThread(() -> Toast.makeText(ApplicationLoader.applicationContext,
                getString(R.string.CatPython) + " · " + label.substring(0, Math.min(140, label.length())), Toast.LENGTH_LONG).show());
    }
    public static void event(String name) {
        if (!started && "RESUME".equals(name)) {
            started = true;
            for (String id : installed()) if (prefs().getBoolean("enabled:" + id, false)) {
                if (prefs().getBoolean("loading:" + id, false)) {
                    prefs().edit().remove("enabled:" + id).remove("loading:" + id).apply();
                    Toast.makeText(ApplicationLoader.applicationContext, getString(R.string.CatRecovery) + " " + id, Toast.LENGTH_LONG).show();
                } else enable(id, null);
            }
        }
        worker.execute(() -> {
            try { if (engine != null) engine.callAttr("event", name); } catch (Throwable e) { error(e); }
        });
    }
    public static SendMessageParams beforeSend(int account, SendMessageParams params) {
        if (engine == null || params == null || params.message == null || sending.get() != null) return params;
        sending.set(true);
        try {
            PyObject out = engine.callAttr("before_send", account, params);
            return out == null ? null : out.toJava(SendMessageParams.class);
        } catch (Throwable e) { error(e); return params; }
        finally { sending.remove(); }
    }
    public static <T> T update(int account, T obj, Class<T> type, boolean group) {
        if (engine == null || obj == null || !PluginsController.getInstance().hasObservers()) return obj;
        try {
            PyObject result = engine.callAttr("update",obj.getClass().getSimpleName(),account,obj,group);
            return result == null ? null : result.toJava(type);
        } catch (Throwable ignored) { return obj; }
    }
    private static final ThreadLocal<Boolean> inRpc = new ThreadLocal<>();
    private static boolean rpcEnabled() {
        return engine != null && PluginsController.getInstance().hasObservers() && inRpc.get() == null;
    }
    public static TLObject beforeRequest(int account, String name, TLObject request) {
        if (!rpcEnabled()) return request;
        inRpc.set(true);
        try {
            PyObject out = engine.callAttr("before_request", account, name, request);
            return out == null ? null : out.toJava(TLObject.class);
        } catch (Throwable ignored) { return request; }
        finally { inRpc.remove(); }
    }
    public static TLObject[] requestCompleted(int account, String name, TLObject response, TLRPC.TL_error error) {
        if (!rpcEnabled()) return null;
        inRpc.set(true);
        try {
            List<PyObject> values = engine.callAttr("after_request", account, name, response, error).asList();
            PyObject result = values.get(0), failure = values.get(1);
            return new TLObject[] {result == null ? null : result.toJava(TLObject.class),
                    failure == null ? null : failure.toJava(TLRPC.TL_error.class)};
        } catch (Throwable ignored) { return null; }
        finally { inRpc.remove(); }
    }
    static boolean dispatchIntent(Intent intent, String phase) {
        if (engine == null || intent == null) return false;
        try { return engine.callAttr("dispatch_intent", intent, phase).toBoolean(); }
        catch (Throwable ignored) { return false; }
    }
    public static boolean openFile(File file, MessageObject message, Activity activity, BaseFragment fragment) {
        if (file == null || !file.isFile()) return false;
        if (fragment != null && installable(message)) {
            stage(fragment, file, null, icons(attachmentName(message)));
            return true;
        }
        if (engine == null) return false;
        try {
            return engine.callAttr("open_file", file, message, activity, fragment).toBoolean();
        } catch (Throwable ex) { error(ex); return false; }
    }
    private static List<String> installed() {
        List<String> ids = new ArrayList<>();
        String[] files = dir().list();
        if (files != null) for (String f : files) {
            if (f.endsWith(".plugin") || f.endsWith(".elyx")) {
                int dot = f.lastIndexOf('.');
                ids.add(f.substring(0, dot));
            }
        }
        Collections.sort(ids);
        return ids;
    }
    private static void report(BaseFragment p, int title, Throwable e) {
        FileLog.e(e);
        String detail = e.toString();
        String message = detail.substring(0, Math.min(3500, detail.length()));
        prefs().edit().putString("lastError", getString(title) + "\n\n" + message).apply();
        AndroidUtilities.runOnUIThread(() -> {
            BaseFragment current = p != null ? p : LaunchActivity.getSafeLastFragment();
            if (current != null && !current.isPaused() && current.getParentActivity() != null &&
                    !SharedConfig.isWaitingForPasscodeEnter && !SharedConfig.appLocked) showError(current);
        }, 350);
    }

    private static boolean showError(BaseFragment p) {
        String text = prefs().getString("lastError", "");
        if (text.isEmpty()) return false;
        AlertDialog d = new AlertDialog.Builder(p.getParentActivity()).setTitle(getString(R.string.CatPython))
                .setMessage(text).setPositiveButton(getString(R.string.OK), null)
                .setNegativeButton(getString(R.string.Copy), (dialog, w) -> AndroidUtilities.addToClipboard(text)).create();
        if (p.showDialog(d) == null) return false;
        prefs().edit().remove("lastError").apply();
        return true;
    }

    private static void installedDialog(BaseFragment p, String id, boolean duplicate) {
        later(p, () -> {
            try {
                JSONObject meta = new JSONObject(prefs().getString("meta:" + id, "{}"));
                boolean enabled = active(id);
                String info = meta.optString("name", id) + " " + meta.optString("version") +
                        "\n" + meta.optString("author");
                AlertDialog.Builder b = box(p,getString(duplicate ? R.string.CatPluginExists : R.string.CatPluginInstalled));
                if (!enabled) {
                    info += "\n\n" + getString(R.string.CatPythonWarning);
                    b.setPositiveButton(getString(R.string.Enable),(d,w)->enable(id,p));
                } else {
                    b.setPositiveButton(getString(R.string.Settings),(d,w)->later(p,()->settings(p,id)));
                }
                p.showDialog(b.setMessage(info).create());
            } catch (Exception ex) { report(p,R.string.CatPluginImportError,ex); }
        });
    }

    private static void enable(String id, BaseFragment parent) {
        worker.execute(() -> {
            if (!source(id).exists() || active(id)) return;
            if (!prefs().edit().putBoolean("loading:" + id, true).commit()) return;
            try {

                runtime().callAttr("load", source(id).getAbsolutePath(), id);
                prefs().edit().putBoolean("enabled:" + id, true).apply();
                AndroidUtilities.runOnUIThread(() -> prefs().edit().remove("loading:" + id).apply(), 8000);
            } catch (Throwable e) {
                prefs().edit().remove("enabled:" + id).remove("loading:" + id).apply();
                report(parent,R.string.CatPluginStartError,e);
                return;
            }
            if (parent != null) later(parent, () -> open(parent));
        });
    }
    private static void disable(BaseFragment parent, String id, boolean delete) {
        worker.execute(() -> {
            prefs().edit().remove("enabled:" + id).remove("loading:" + id).commit();
            try {
                if (active(id)) runtime().callAttr("unload", id);
                if (delete && source(id).delete()) {
                    prefs().edit().remove("meta:" + id).apply();
                    if (engine != null) engine.callAttr("clear", id);
                }
            } catch (Throwable e) { error(e); }
            later(parent, () -> open(parent));
        });
    }
    private static void later(BaseFragment parent, Runnable action) {
        AndroidUtilities.runOnUIThread(() -> {
            if (parent.getParentActivity() != null && !parent.isPaused()) action.run();
        }, 150);
    }
    private static AlertDialog.Builder box(BaseFragment p, String title) {
        return new AlertDialog.Builder(p.getParentActivity()).setTitle(title).setNegativeButton(getString(R.string.Cancel), null);
    }
    private interface Choice { void run(int index) throws Exception; }
    private static void list(BaseFragment p, String title, String[] names, Choice choose) {
        p.showDialog(box(p,title).setItems(names, (d,i) -> later(p, () -> {
            try { choose.run(i); } catch (Throwable e) { error(e); }
        })).create());
    }
    private static void openCards(BaseFragment p) {
        LinearLayout root=new LinearLayout(p.getParentActivity()); root.setOrientation(LinearLayout.VERTICAL); root.setPadding(AndroidUtilities.dp(18),AndroidUtilities.dp(8),AndroidUtilities.dp(18),AndroidUtilities.dp(8));
        ScrollView scroll=new ScrollView(p.getParentActivity()); scroll.addView(root);
        Switch all=new Switch(p.getParentActivity()); all.setText(getString(R.string.CatPluginsSystem)); all.setChecked(prefs().getBoolean("system_enabled",true));
        all.setOnCheckedChangeListener((v,on)->{prefs().edit().putBoolean("system_enabled",on).apply(); if(!on) for(String id:installed()) if(active(id)) disable(null,id,false);}); root.addView(all,new LinearLayout.LayoutParams(-1,AndroidUtilities.dp(58)));
        TextView add=new TextView(p.getParentActivity()); add.setText("+  "+getString(R.string.CatPickPlugin)); add.setTextSize(16); add.setTextColor(Theme.getColor(Theme.key_dialogTextBlue)); add.setPadding(0,AndroidUtilities.dp(8),0,AndroidUtilities.dp(16)); add.setOnClickListener(v->p.startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"),PICK)); root.addView(add);
        for(String id:installed()){try{JSONObject m=new JSONObject(prefs().getString("meta:"+id,"{}")); LinearLayout card=new LinearLayout(p.getParentActivity()); card.setOrientation(LinearLayout.VERTICAL); card.setPadding(AndroidUtilities.dp(16),AndroidUtilities.dp(12),AndroidUtilities.dp(12),AndroidUtilities.dp(12)); TextView title=new TextView(p.getParentActivity());title.setText(m.optString("name",id));title.setTextSize(20); TextView info=new TextView(p.getParentActivity());info.setText(getString(R.string.CatPluginVersion)+" "+m.optString("version","")+" · "+m.optString("author","")); TextView desc=new TextView(p.getParentActivity());desc.setText(m.optString("description",""));desc.setTextSize(15); Switch sw=new Switch(p.getParentActivity());sw.setText(getString(R.string.CatPluginEnable));sw.setChecked(active(id));sw.setOnCheckedChangeListener((v,on)->{if(on)enable(id,p);else disable(p,id,false);});card.addView(title);card.addView(info);card.addView(desc);card.addView(sw);root.addView(card,new LinearLayout.LayoutParams(-1,-2));}catch(Exception ignored){}}
        p.showDialog(new AlertDialog.Builder(p.getParentActivity()).setTitle(getString(R.string.CatPython)).setView(scroll).setNegativeButton(getString(R.string.Close),null).create());
    }
    public static void open(BaseFragment p){if(showError(p))return;openCards(p);}
    private static void openLegacy(BaseFragment p) {
        if (showError(p)) return;
        List<String> ids = installed();
        String[] names = new String[ids.size()+3];
        names[0] = getString(R.string.CatPickPlugin);
        names[1] = getString(R.string.CatPythonActions);
        names[2] = getString(R.string.CatPythonAbout);
        for (int i=0;i<ids.size();i++) {
            String id = ids.get(i);
            String label = id;
            try {
                JSONObject meta = new JSONObject(prefs().getString("meta:" + id, "{}"));
                label = meta.optString("name",id) + " " + meta.optString("version");
            } catch (JSONException ignored) {}
            names[i+3] = (active(id) ? "✓ " : "○ ") + label;
        }
        list(p,getString(R.string.CatPython),names,i -> {
            if (i == 0) p.startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), PICK);
            else if (i == 1) actions(p, null);
            else if (i == 2) org.telegram.messenger.browser.Browser.openUrl(p.getParentActivity(),"https://github.com/exteraSquad/exteraGram");
            else {
                String id = ids.get(i-3);
                JSONObject meta = new JSONObject(prefs().getString("meta:" + id, "{}"));
                boolean on = active(id);
                String[] options = on ? new String[]{getString(R.string.Disable),getString(R.string.Settings),getString(R.string.Delete)}
                        : new String[]{getString(R.string.Enable),getString(R.string.Delete)};
                list(p, meta.optString("name",id) + " " + meta.optString("version"), options, k -> {
                    if (k == options.length-1) {
                        p.showDialog(box(p,id).setPositiveButton(getString(R.string.Delete),(d,w)->disable(p,id,true)).create());
                    } else if (k == 1) settings(p,id);
                    else if (on) disable(p,id,false);
                    else p.showDialog(box(p,id).setMessage(meta.optString("author") + "\n" + meta.optString("description") +
                            "\n\n" + getString(R.string.CatPythonWarning)).setPositiveButton(getString(R.string.Enable),(d,w)->enable(id,p)).create());
                });
            }
        });
    }
    public static void picked(BaseFragment p, int result, Intent data) {
        if (result != Activity.RESULT_OK || data == null || data.getData() == null) return;
        stage(p, null, data.getData(), false);
    }

    private static String attachmentName(MessageObject m) {
        String name = m == null || m.getDocument() == null ? null : m.getDocumentName();
        return name == null ? "" : name.trim().toLowerCase(Locale.ROOT);
    }

    private static boolean icons(String name) {
        return name.endsWith(".icons");
    }

    public static boolean installable(MessageObject m) {
        String name = attachmentName(m);
        return icons(name) || name.endsWith(".plugin") || name.endsWith(".elyx");
    }

    public static boolean openAttachment(BaseFragment p, MessageObject m) {
        if (p == null || p.isPaused() || !installable(m)) return false;
        String path = m.messageOwner.attachPath;
        File file = path == null ? null : new File(path);
        if (file == null || !file.isFile())
            file = FileLoader.getInstance(m.currentAccount).getPathToMessage(m.messageOwner);
        if (file == null || !file.isFile()) return false;
        stage(p, file, null, icons(attachmentName(m)));
        return true;
    }

    private static void stage(BaseFragment p, File file, android.net.Uri uri, boolean iconPack) {
        if (!iconPack) Toast.makeText(ApplicationLoader.applicationContext,
                getString(R.string.CatPluginReading),Toast.LENGTH_SHORT).show();
        worker.execute(() -> {
            File tmp = null;
            try {
                tmp = File.createTempFile("install-", ".tmp", dir());
                try (InputStream in = file != null ? new FileInputStream(file) :
                        ApplicationLoader.applicationContext.getContentResolver().openInputStream(uri);
                     OutputStream out = new FileOutputStream(tmp)) {
                    byte[] buf = new byte[8192];
                    int total = 0, n;
                    while ((n = in.read(buf)) != -1) {
                        if ((total += n) > 16777216) throw new IOException("16 MiB");
                        out.write(buf, 0, n);
                    }
                }
                final File staged = tmp;
                if (iconPack) {
                    CatIconPack pack = CatIconPack.read(staged);
                    confirm(p, staged, getString(R.string.CatIconPacks), pack.description(),
                            getString(R.string.Apply), () -> pack.apply(staged));
                    return;
                }
                JSONObject meta = new JSONObject(python().getModule("cat_inspect").callAttr("inspect_file", staged.getAbsolutePath()).toString());
                String id = meta.getString("id");
                if (!id.matches("[A-Za-z0-9_][A-Za-z0-9_.-]{0,63}")) throw new IOException("ID");
                if (source(id).exists()) {
                    staged.delete();
                    installedDialog(p,id,true);
                    return;
                }
                String extension = meta.optBoolean("_archive") ? ".elyx" : ".plugin";
                String details = meta.getString("name") + " " + meta.optString("version") + "\n"
                        + meta.optString("author") + "\n" + meta.optString("description");
                confirm(p, staged, getString(R.string.CatPython),
                        details.substring(0, Math.min(1200, details.length())) + "\n\n" + getString(R.string.CatInstallWarning),
                        getString(R.string.CatInstallFile), () -> {
                    if (source(id).exists()) throw new IOException(getString(R.string.CatDuplicatePlugin));
                    if (!staged.renameTo(new File(dir(), id + extension))) throw new IOException();
                    prefs().edit().putString("meta:" + id, meta.toString()).remove("enabled:" + id).apply();
                    installedDialog(p,id,false);
                });
            } catch (Throwable ex) {
                if (tmp != null) tmp.delete();
                if (iconPack) CatIconPack.invalid(); else report(p,R.string.CatPluginImportError,ex);
            }
        });
    }

    private interface Install { void run() throws Exception; }
    private static void confirm(BaseFragment p, File file, String title, String text, String button, Install action) {
        confirm(p,file,title,text,button,action,0);
    }
    private static void confirm(BaseFragment p, File file, String title, String text, String button, Install action, int attempt) {
        AndroidUtilities.runOnUIThread(() -> {
            if (p.getParentActivity() == null || p.isPaused()) {
                if (attempt < 12) confirm(p,file,title,text,button,action,attempt+1);
                else { file.delete(); report(p,R.string.CatPluginImportError,new IOException(getString(R.string.CatPluginRetry))); }
                return;
            }
            boolean[] accepted = {false};
            AlertDialog dialog = box(p, title).setMessage(text).setPositiveButton(button, (d, w) -> {
                accepted[0] = true;
                worker.execute(() -> {
                    try { action.run(); } catch (Throwable ex) { report(p,R.string.CatPluginImportError,ex); }
                    finally { file.delete(); }
                });
            }).create();
            if (p.showDialog(dialog, d -> { if (!accepted[0]) file.delete(); }) == null) {
                if (attempt < 12) confirm(p,file,title,text,button,action,attempt+1);
                else { file.delete(); report(p,R.string.CatPluginImportError,new IOException(getString(R.string.CatPluginRetry))); }
            }
        }, attempt == 0 ? 0 : 250);
    }
    static boolean hasProfileActions(ProfileActivity profile) {
        try {
            return engine != null && !"[]".equals(engine.callAttr("menu", "PROFILE_ACTION_MENU",profile,null,profile.getDialogId(),profile.getCurrentAccount()).toString());
        } catch (Throwable e) { error(e); return false; }
    }
    static void actions(BaseFragment p, MessageObject message) {
        try {
            ChatActivity chat = p instanceof ChatActivity ? (ChatActivity)p : null;
            ProfileActivity profile = p instanceof ProfileActivity ? (ProfileActivity)p : null;
            String location = profile != null ? "PROFILE_ACTION_MENU" : chat == null ? "MAIN_MENU" : message == null ? "CHAT_ACTION_MENU" : "MESSAGE_CONTEXT_MENU";
            long dialogId = profile != null ? profile.getDialogId() : chat == null ? 0L : chat.getDialogId();
            JSONArray rows = engine == null ? new JSONArray() : new JSONArray(engine.callAttr("menu",location,p,message,dialogId,p.getCurrentAccount()).toString());
            if (rows.length()==0) {
                Toast.makeText(p.getParentActivity(),getString(R.string.CatPluginEmpty),Toast.LENGTH_SHORT).show();
                return;
            }
            String[] labels = new String[rows.length()];
            for(int i=0;i<labels.length;i++) labels[i]=rows.getJSONArray(i).getString(2);
            list(p,getString(R.string.CatPythonActions),labels,i -> {
                JSONArray row=rows.getJSONArray(i);
                engine.callAttr("click", row.getString(0),row.getString(1),p,message,dialogId,p.getCurrentAccount());
            });
        } catch(Throwable e) { error(e); }
    }
    private static void settings(BaseFragment p,String id) {
        settings(p,id,-1);
    }
    private static void settings(BaseFragment p,String id,int section) {
        try {
            JSONArray rows=new JSONArray(engine.callAttr("settings",id,section).toString());
            if (rows.length()==0) {
                Toast.makeText(p.getParentActivity(),getString(R.string.CatPluginEmpty),Toast.LENGTH_SHORT).show();
                return;
            }
            String[] labels = new String[rows.length()];
            for(int i=0;i<labels.length;i++) {
                JSONObject row = rows.getJSONObject(i);
                String value = row.isNull("value") ? "" : row.optString("value");
                if ("Selector".equals(row.optString("kind"))) value=row.getJSONArray("items").optString(row.optInt("value"));
                if ("Switch".equals(row.optString("kind"))) value=row.optBoolean("value") ? "✓" : "○";
                String subtitle = row.optString("subtext");
                labels[i]=row.getString("title") + (value.isEmpty()?"":" · "+value) + (subtitle.isEmpty()?"":"\n"+subtitle);
            }
            list(p,id,labels,i -> {
                JSONObject row=rows.getJSONObject(i);
                int index=row.getInt("index");
                switch(row.getString("kind")) {
                    case "Custom": {
                        org.telegram.ui.Components.RecyclerListView listView =
                                new org.telegram.ui.Components.RecyclerListView(p.getParentActivity());
                        android.view.View v = engine.callAttr("custom_view",id,index,p,listView).toJava(android.view.View.class);
                        if (v.getParent() != null) throw new IllegalStateException("View already attached");
                        p.showDialog(box(p,labels[i]).setView(v).create());
                        break;
                    }
                    case "Selector":
                        JSONArray items=row.getJSONArray("items");
                        String[] choices=new String[items.length()];
                        for(int k=0;k<choices.length;k++) choices[k]=items.getString(k);
                        list(p,labels[i],choices,k->change(p,id,index,String.valueOf(k)));
                        break;
                    case "Switch": change(p,id,index,String.valueOf(!row.optBoolean("value"))); break;
                    case "Text": engine.callAttr("change",id,index,"null"); break;
                    case "Section": settings(p,id,index); break;
                    case "Header": settings(p,id,-2); break;
                    default:
                        EditText edit=new EditText(p.getParentActivity());
                        edit.setTextColor(Theme.getColor(Theme.key_dialogTextBlack));
                        edit.setSingleLine(!row.optBoolean("multiline"));
                        if (row.optInt("limit") > 0) edit.setFilters(new android.text.InputFilter[]{
                                new android.text.InputFilter.LengthFilter(row.optInt("limit"))});
                        edit.setText(row.optString("value"));
                        p.showDialog(box(p,row.getString("title")).setView(edit).setPositiveButton(getString(R.string.Save),
                                (d,w)->change(p,id,index,JSONObject.quote(edit.getText().toString()))).create());
                }
            });
        } catch(Throwable e) { error(e); }
    }
    private static void change(BaseFragment p,String id,int index,String value) {
        try {
            engine.callAttr("change",id,index,value);
            later(p,()->settings(p,id,-2));
        } catch(Throwable e) { error(e); }
    }
}


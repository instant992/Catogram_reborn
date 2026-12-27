package org.telegram.ui;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;

import androidx.core.content.FileProvider;
import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.R;

import org.telegram.ui.ActionBar.BaseFragment;

import java.io.*;
import java.net.*;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.*;

import static org.telegram.messenger.LocaleController.getString;

public final class CatUpdates {
    private static final String REPO = "instant992/Catogram_reborn";
    private static final String API = "https://api.github.com/repos/" + REPO;
    private static final Pattern NAME = Pattern.compile("Catogram-([0-9A-Za-z._-]+)-([0-9]+)-arm64-v8a[.]apk");
    private static final ExecutorService worker = Executors.newSingleThreadExecutor();
    private static final AtomicBoolean busy = new AtomicBoolean();

    private static HttpURLConnection connect(String address) throws IOException {
        URL url = new URL(address);
        for (int i = 0; i < 5; i++) {
            String host = url.getHost();
            if (!"https".equals(url.getProtocol()) || !(host.equals("api.github.com") ||
                    host.equals("github.com") || host.endsWith(".githubusercontent.com"))) throw new IOException();
            HttpURLConnection c = (HttpURLConnection) url.openConnection();
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(12000);
            c.setReadTimeout(30000);
            c.setRequestProperty("User-Agent","Catogram-Android");
            c.setRequestProperty("Accept-Encoding","identity");
            try {
                int status = c.getResponseCode();
                if (status < 300 || status >= 400) return c;
                url = new URL(url, c.getHeaderField("Location"));
            } catch (IOException e) {
                c.disconnect();
                throw e;
            }
            c.disconnect();
        }
        throw new IOException();
    }

    private static String copy(InputStream input, OutputStream output, long limit, boolean progress) throws Exception {
        MessageDigest sha = MessageDigest.getInstance("SHA-256");
        byte[] buffer = new byte[65536];
        long count = 0, last = 0;
        int n;
        while ((n = input.read(buffer)) != -1) {
            if ((count += n) > limit) throw new IOException();
            sha.update(buffer, 0, n);
            output.write(buffer, 0, n);
            if (progress) {
                if (cancelled) throw new InterruptedIOException();
                long now = android.os.SystemClock.elapsedRealtime();
                if (now - last >= 400) {
                    last = now;
                    long done = count;
                    AndroidUtilities.runOnUIThread(() -> {
                        if (phase == Phase.DOWNLOADING) {
                            received = done;
                            CatUpdateUI.refresh(true);
                        }
                    });
                }
            }
        }
        StringBuilder hex = new StringBuilder("sha256:");
        for (byte b : sha.digest()) hex.append(Integer.toHexString((b & 255) + 256).substring(1));
        return hex.toString();
    }

    enum Phase { IDLE, CHECKING, CURRENT, AVAILABLE, DOWNLOADING, VERIFYING, READY, FAILED }
    static Phase phase = Phase.IDLE;
    static String version = "", failure = "";
    static long received, size;
    static int code;
    private static String url, digest;
    private static boolean initialized, pendingOpen, waitingPermission, autoInstall;
    private static volatile boolean cancelled;
    private static volatile HttpURLConnection transfer;

    static Context ctx() { return ApplicationLoader.applicationContext; }
    private static SharedPreferences prefs() { return ctx().getSharedPreferences("cat_updates",0); }
    private static File dir() { return new File(ctx().getFilesDir(), "cache/ota"); }
    private static File target() { return new File(dir(), "Catogram.apk"); }
    private static int installed() throws Exception {
        return ctx().getPackageManager().getPackageInfo(ctx().getPackageName(),0).versionCode;
    }

    private static final class Release {
        final String version, url, digest;
        final long size;
        final int code;
        final JSONObject asset;
        Release(JSONObject item) throws Exception {
            asset = item;
            Matcher match = NAME.matcher(item.getString("name"));
            if (!match.matches()) throw new IOException();
            version = match.group(1);
            code = Integer.parseInt(match.group(2));
            url = item.getString("browser_download_url");
            digest = item.getString("digest");
            size = item.getLong("size");
            if (!digest.matches("sha256:[a-f0-9]{64}") || size <= 0 || size > 256L*1024*1024 ||
                    !url.startsWith("https://github.com/"+REPO+"/releases/download/")) throw new IOException();
        }
    }

    private static void setRelease(Release r) {
        version = r.version;
        code = r.code;
        size = r.size;
        digest = r.digest;
        url = r.url;
        received = 0;
        prefs().edit().putString("asset", r.asset.toString()).apply();
    }

    private static void state(Phase next) {
        phase = next;
        CatUpdateUI.refresh(true);
    }

    static boolean visible() {
        return phase == Phase.AVAILABLE || phase == Phase.DOWNLOADING || phase == Phase.VERIFYING ||
                phase == Phase.READY || phase == Phase.FAILED;
    }

    private static boolean unlocked() {
        return LaunchActivity.isResumed && !org.telegram.messenger.SharedConfig.isWaitingForPasscodeEnter
                && !org.telegram.messenger.SharedConfig.appLocked;
    }

    static void openFromNotification() {
        pendingOpen = true;
        AndroidUtilities.runOnUIThread(CatUpdates::resume, 350);
    }

    static void resume() {
        if (!unlocked()) return;
        BaseFragment p = LaunchActivity.getSafeLastFragment();
        if (p == null || p.isPaused() || p.getParentActivity() == null) return;
        restore();
        if (pendingOpen) {
            pendingOpen = false;
            check(p, true);
        }
        if (waitingPermission && phase == Phase.READY) {
            waitingPermission = false;
            if (allowed()) install(p);
            else CatUpdateUI.show(p);
        }
        CatUpdateUI.refresh(false);
    }

    private static void restore() {
        if (initialized) return;
        initialized = true;
        try {
            Release r = new Release(new JSONObject(prefs().getString("asset", "{}")));
            if (r.code > installed()) {
                setRelease(r);
                if (target().length() == size) verifyCached();
                else state(Phase.AVAILABLE);
                return;
            }
        } catch (Exception ignored) {}
        prefs().edit().remove("asset").apply();
        CatUpdateUI.clearNotification();
        worker.execute(() -> { target().delete(); new File(dir(),"download.part.apk").delete(); });
    }

    public static void check(BaseFragment fragment, boolean manual) {
        if (fragment == null || fragment.getParentActivity() == null) return;
        restore();
        if (phase == Phase.CHECKING || phase == Phase.DOWNLOADING || phase == Phase.VERIFYING ||
                phase == Phase.READY || (manual && code > 0)) {
            if (manual) CatUpdateUI.show(fragment);
            return;
        }
        long age = System.currentTimeMillis() - prefs().getLong("lastSuccess",0);
        if (!manual && age >= 0 && age < 6*3600000L) return;
        if (!busy.compareAndSet(false,true)) return;
        state(Phase.CHECKING);
        if (manual) CatUpdateUI.show(fragment);
        worker.execute(() -> {
            try {
                Release found = latest();
                AndroidUtilities.runOnUIThread(() -> {
                    busy.set(false);
                    prefs().edit().putLong("lastSuccess",System.currentTimeMillis()).apply();
                    if (found == null) {
                        prefs().edit().remove("asset").apply();
                        version = ""; code = 0; size = received = 0;
                        state(Phase.CURRENT);
                    } else {
                        setRelease(found);
                        state(Phase.AVAILABLE);
                        if (!manual && unlocked() && prefs().getInt("shown",0) != code) {
                            BaseFragment p = LaunchActivity.getSafeLastFragment();
                            if ((p instanceof DialogsActivity || p instanceof MainTabsActivity) && !p.isPaused() && p.getVisibleDialog() == null)
                                CatUpdateUI.show(p);
                        }
                    }
                });
            } catch (Exception ex) {
                AndroidUtilities.runOnUIThread(() -> {
                    busy.set(false);
                    if (code > 0) state(Phase.AVAILABLE);
                    else if (manual || CatUpdateUI.showing()) fail(R.string.CatOtaCheckFail, ex);
                    else state(Phase.IDLE);
                });
            }
        });
    }

    private static Release latest() throws Exception {
        HttpURLConnection c = connect(API + "/releases/latest");
        try {
            if (c.getResponseCode() == 404) return null;
            if (c.getResponseCode() != 200) throw new IOException("HTTP " + c.getResponseCode());
            try (InputStream input = c.getInputStream()) {
                ByteArrayOutputStream data = new ByteArrayOutputStream();
                copy(input,data,2097152, false);
                JSONObject release = new JSONObject(data.toString("UTF-8"));
                if (release.getBoolean("draft") || release.getBoolean("prerelease")) throw new IOException();
                JSONArray assets = release.getJSONArray("assets");
                int current = installed();
                for (int i=0;i<assets.length();i++) {
                    JSONObject item = assets.getJSONObject(i);
                    if (!NAME.matcher(item.getString("name")).matches()) continue;
                    Release r = new Release(item);
                    if (r.code > current) return r;
                }
                return null;
            }
        } finally { c.disconnect(); }
    }

    private static void fail(int message, Exception e) {
        org.telegram.messenger.FileLog.e(e);
        failure = getString(message) + (e.getMessage() != null && e.getMessage().matches("HTTP [0-9]{3}")
                ? " (" + e.getMessage() + ")" : "");
        state(Phase.FAILED);
    }

    static void cancel() {
        if (phase != Phase.DOWNLOADING) return;
        cancelled = true;
        HttpURLConnection c = transfer;
        if (c != null) org.telegram.messenger.Utilities.globalQueue.postRunnable(c::disconnect);
    }

    static void download() {
        if (code == 0 || !busy.compareAndSet(false,true)) return;
        cancelled = false;
        received = 0;
        autoInstall = true;
        state(Phase.DOWNLOADING);
        worker.execute(() -> {
            File tmp = new File(dir(),"download.part.apk");
            int error = R.string.CatOtaNetwork;
            try {
                dir().mkdirs();
                tmp.delete();
                if (dir().getUsableSpace() < size + 8L*1024*1024) {
                    error = R.string.CatOtaSpace;
                    throw new IOException();
                }
                HttpURLConnection c = connect(url);
                transfer = c;
                String hash;
                try {
                    if (c.getResponseCode()!=200) throw new IOException("HTTP "+c.getResponseCode());
                    try (InputStream in=c.getInputStream(); OutputStream out=new FileOutputStream(tmp)) {
                        hash = copy(in,out,size,true);
                    }
                } finally { transfer = null; c.disconnect(); }
                if (cancelled) throw new InterruptedIOException();
                AndroidUtilities.runOnUIThread(() -> { received = size; state(Phase.VERIFYING); });
                error = R.string.CatOtaInvalid;
                if (tmp.length()!=size || !digest.equals(hash)) throw new IOException();
                verifyPackage(tmp);
                error = R.string.CatOtaSave;
                if (!tmp.renameTo(target())) throw new IOException();
                AndroidUtilities.runOnUIThread(CatUpdates::ready);
            } catch (Exception ex) {
                tmp.delete();
                int reason = error;
                AndroidUtilities.runOnUIThread(() -> {
                    busy.set(false);
                    if (cancelled) { received=0; state(Phase.AVAILABLE); }
                    else fail(reason,ex);
                });
            }
        });
    }

    private static void verifyPackage(File file) throws Exception {
        PackageManager pm=ctx().getPackageManager();
        PackageInfo installed=pm.getPackageInfo(ctx().getPackageName(),PackageManager.GET_SIGNATURES);
        PackageInfo apk=pm.getPackageArchiveInfo(file.getAbsolutePath(),PackageManager.GET_SIGNATURES);
        if (apk==null || !installed.packageName.equals(apk.packageName) || apk.versionCode!=code ||
                code<=installed.versionCode || installed.signatures==null || installed.signatures.length==0 ||
                !Arrays.equals(installed.signatures,apk.signatures) || apk.applicationInfo == null ||
                (apk.applicationInfo.flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE)!=0)
            throw new IOException("APK validation");
    }

    private static void verifyCached() {
        if (!busy.compareAndSet(false,true)) return;
        autoInstall = false;
        state(Phase.VERIFYING);
        worker.execute(() -> {
            try (InputStream in = new FileInputStream(target())) {
                if (!digest.equals(copy(in,new OutputStream() {
                    public void write(int b) {}
                    public void write(byte[] b,int off,int len) {}
                },size,false))) throw new IOException();
                verifyPackage(target());
                AndroidUtilities.runOnUIThread(CatUpdates::ready);
            } catch (Exception e) {
                target().delete();
                AndroidUtilities.runOnUIThread(() -> { busy.set(false); state(Phase.AVAILABLE); });
            }
        });
    }

    static boolean allowed() {
        return android.os.Build.VERSION.SDK_INT < 26 || ctx().getPackageManager().canRequestPackageInstalls();
    }

    private static void ready() {
        busy.set(false);
        received = size;
        state(Phase.READY);
        BaseFragment p = LaunchActivity.getSafeLastFragment();
        if (autoInstall && allowed() && unlocked() && p != null && !p.isPaused() && CatUpdateUI.showing())
            install(p);
        autoInstall = false;
    }

    static void install(BaseFragment p) {
        Activity a = p.getParentActivity();
        if (a == null || !unlocked() || phase != Phase.READY) return;
        try {
            if (!allowed()) {
                waitingPermission = true;
                a.startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        android.net.Uri.parse("package:" + ctx().getPackageName())));
                return;
            }
            if (target().length()!=size) { state(Phase.AVAILABLE); return; }
            android.net.Uri uri=FileProvider.getUriForFile(ctx(),ctx().getPackageName()+".provider",target());
            Intent intent = new Intent(Intent.ACTION_VIEW).setDataAndType(uri,"application/vnd.android.package-archive");
            intent.setClipData(android.content.ClipData.newRawUri("Catogram",uri));
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            a.startActivity(intent);
        } catch (Exception ex) {
            waitingPermission = false;
            org.telegram.messenger.FileLog.e(ex);
            CatUpdateUI.installError();
        }
    }
}

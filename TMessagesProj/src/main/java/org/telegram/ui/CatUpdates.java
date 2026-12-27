package org.telegram.ui;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.widget.Toast;
import androidx.core.content.FileProvider;
import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.AlertDialog;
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

    private static void notice(int message) {
        AndroidUtilities.runOnUIThread(() -> Toast.makeText(ApplicationLoader.applicationContext,
                getString(message), Toast.LENGTH_LONG).show());
    }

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

    private static String copy(InputStream input, OutputStream output, long limit) throws Exception {
        MessageDigest sha = MessageDigest.getInstance("SHA-256");
        byte[] buffer = new byte[65536];
        long count = 0;
        int n;
        while ((n = input.read(buffer)) != -1) {
            if ((count += n) > limit) throw new IOException();
            sha.update(buffer, 0, n);
            output.write(buffer, 0, n);
        }
        StringBuilder hex = new StringBuilder("sha256:");
        for (byte b : sha.digest()) hex.append(Integer.toHexString((b & 255) + 256).substring(1));
        return hex.toString();
    }

    public static void check(BaseFragment fragment, boolean manual) {
        if (fragment == null || fragment.getParentActivity() == null) return;
        Context ctx = ApplicationLoader.applicationContext;
        SharedPreferences prefs = ctx.getSharedPreferences("cat_updates",0);
        long now = System.currentTimeMillis();
        long age = now - prefs.getLong("last",0);
        if (!manual && age >= 0 && age < 6*3600000L) return;
        if (!busy.compareAndSet(false,true)) {
            if (manual) notice(R.string.CatChecking);
            return;
        }
        prefs.edit().putLong("last",now).apply();
        if (manual) notice(R.string.CatChecking);
        worker.execute(() -> {
            try {
                HttpURLConnection c = connect(API + "/releases/latest");
                JSONObject release;
                try {
                    if (c.getResponseCode() == 404) {
                        if (manual) notice(R.string.CatCurrent);
                        return;
                    }
                    if (c.getResponseCode() != 200) throw new IOException();
                    try (InputStream input = c.getInputStream()) {
                        ByteArrayOutputStream data = new ByteArrayOutputStream();
                        copy(input,data,2097152);
                        release = new JSONObject(data.toString("UTF-8"));
                    }
                } finally { c.disconnect(); }
                if (release.getBoolean("draft") || release.getBoolean("prerelease")) throw new IOException();
                int current = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(),0).versionCode;
                JSONArray assets = release.getJSONArray("assets");
                for (int i=0;i<assets.length();i++) {
                    JSONObject asset = assets.getJSONObject(i);
                    Matcher m = NAME.matcher(asset.getString("name"));
                    if (!m.matches()) continue;
                    int code = Integer.parseInt(m.group(2));
                    if (code <= current) continue;
                    String digest = asset.getString("digest");
                    String url = asset.getString("browser_download_url");
                    long size = asset.getLong("size");
                    if (!digest.matches("sha256:[a-f0-9]{64}") || size <= 0 || size > 256L*1024*1024 ||
                            !url.startsWith("https://github.com/"+REPO+"/releases/download/")) throw new IOException();
                    String description = m.group(1)+" · "+AndroidUtilities.formatFileSize(size);
                    AndroidUtilities.runOnUIThread(() -> {
                        BaseFragment target = manual ? fragment : LaunchActivity.getSafeLastFragment();
                        if (target == null || target.getParentActivity() == null || target.isPaused() ||
                                org.telegram.messenger.SharedConfig.isWaitingForPasscodeEnter) return;
                        target.showDialog(new AlertDialog.Builder(target.getParentActivity())
                                .setTitle(getString(R.string.CatUpdateTitle)).setMessage(description)
                                .setNegativeButton(getString(R.string.Cancel),null)
                                .setPositiveButton(getString(R.string.AppUpdateDownloadNow),
                                        (d,w)->download(target,url,size,digest,code)).create());
                    });
                    return;
                }
                if (manual) notice(R.string.CatCurrent);
            } catch (Exception e) {
                if (manual) notice(R.string.CatUpdateError);
            } finally { busy.set(false); }
        });
    }

    private static void download(BaseFragment fragment,String url,long size,String digest,int code) {
        if (!busy.compareAndSet(false,true)) return;
        notice(R.string.CatOtaDownloading);
        worker.execute(() -> {
            Context ctx = ApplicationLoader.applicationContext;
            File dir = new File(ctx.getFilesDir(),"cache/ota");
            File tmp = new File(dir,"download.part.apk");
            try {
                dir.mkdirs();
                HttpURLConnection c = connect(url);
                try {
                    if (c.getResponseCode()!=200) throw new IOException();
                    try (InputStream in=c.getInputStream(); OutputStream out=new FileOutputStream(tmp)) {
                        if (!digest.equals(copy(in,out,size))) throw new IOException();
                    }
                } finally { c.disconnect(); }
                if (tmp.length()!=size) throw new IOException();
                PackageManager pm=ctx.getPackageManager();
                PackageInfo installed=pm.getPackageInfo(ctx.getPackageName(),PackageManager.GET_SIGNATURES);
                PackageInfo apk=pm.getPackageArchiveInfo(tmp.getAbsolutePath(),PackageManager.GET_SIGNATURES);
                if (apk==null || !installed.packageName.equals(apk.packageName) || apk.versionCode!=code ||
                        code<=installed.versionCode || installed.signatures==null || installed.signatures.length==0 ||
                        !Arrays.equals(installed.signatures,apk.signatures) ||
                        (apk.applicationInfo.flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE)!=0)
                    throw new IOException();
                File target = new File(dir,"Catogram.apk");
                if (!tmp.renameTo(target)) throw new IOException();
                AndroidUtilities.runOnUIThread(() -> {
                    Activity activity=fragment.getParentActivity();
                    try {
                        if (activity==null || fragment.isPaused()) throw new IllegalStateException();
                        activity.startActivity(new Intent(Intent.ACTION_VIEW)
                            .setDataAndType(FileProvider.getUriForFile(ctx,ctx.getPackageName()+".provider",target),
                                    "application/vnd.android.package-archive")
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
                    } catch (Exception e) { notice(R.string.CatUpdateError); }
                });
            } catch (Exception e) { notice(R.string.CatUpdateError); }
            finally { tmp.delete(); busy.set(false); }
        });
    }
}


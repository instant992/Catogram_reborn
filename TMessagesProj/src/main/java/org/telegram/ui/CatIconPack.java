package org.telegram.ui;

import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.widget.Toast;
import org.json.JSONObject;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.R;
import org.telegram.messenger.SvgHelper;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import static org.telegram.messenger.LocaleController.getString;

public final class CatIconPack {
    private static volatile CatIconPack active;
    private static boolean restoring;
    private final Map<Integer, Bitmap> icons = new HashMap<>();
    private final String label;
    private int remaining = 32 * 1024 * 1024;

    private CatIconPack(JSONObject meta) throws Exception {
        String name = meta.getString("packName").trim();
        if (name.isEmpty() || meta.getString("packId").trim().isEmpty()) throw new IOException();
        String info = name + " " + meta.optString("version") + "\n" + meta.optString("author");
        label = info.substring(0, Math.min(256, info.length())).trim();
    }

    private static File location() {
        return new File(ApplicationLoader.applicationContext.getNoBackupFilesDir(), "active.icons");
    }

    private static byte[] readEntry(ZipFile zip, ZipEntry entry, int limit) throws IOException {
        if (entry == null || entry.isDirectory() || entry.getSize() < 1 || entry.getSize() > limit)
            throw new IOException();
        byte[] bytes = new byte[(int) entry.getSize()];
        try (DataInputStream in = new DataInputStream(zip.getInputStream(entry))) {
            in.readFully(bytes);
            if (in.read() != -1) throw new IOException();
        }
        return bytes;
    }

    // Never extract archive paths. Only existing app drawable names can be replaced.
    static CatIconPack read(File file) throws Exception {
        try (ZipFile zip = new ZipFile(file)) {
            if (zip.size() > 6000) throw new IOException();
            JSONObject meta = new JSONObject(new String(readEntry(zip, zip.getEntry("metadata.json"),
                    512 * 1024), StandardCharsets.UTF_8));
            CatIconPack pack = new CatIconPack(meta);
            JSONObject mapping = meta.getJSONObject("icons");
            Resources res = ApplicationLoader.applicationContext.getResources();
            String pkg = ApplicationLoader.applicationContext.getPackageName();
            if (mapping.length() > 4000) throw new IOException();
            for (Iterator<String> it = mapping.keys(); it.hasNext();) {
                String name = it.next();
                if (!name.matches("[a-z][a-z0-9_]{0,127}") || name.startsWith("catogram_icon")) continue;
                int id = res.getIdentifier(name, "drawable", pkg);
                if (id == 0) continue;
                String path = mapping.getString(name);
                if (path.startsWith("/") || path.contains("..") || path.contains("\\")) throw new IOException();
                ZipEntry entry = zip.getEntry(path);
                if (entry == null) continue;
                byte[] bytes = readEntry(zip, entry, Math.min(1024 * 1024, pack.remaining));
                pack.remaining -= bytes.length;
                Bitmap result = decode(path, bytes);
                if (result != null) pack.icons.put(id, result);
                if (pack.icons.size() > 3000) throw new IOException();
            }
            if (pack.icons.isEmpty()) throw new IOException();
            return pack;
        }
    }

    private static Bitmap decode(String path, byte[] bytes) throws IOException {
        final int side = 48;
        Bitmap image;
        if (path.toLowerCase(Locale.ROOT).endsWith(".svg")) {
            String xml = new String(bytes, StandardCharsets.UTF_8);
            if (xml.contains("<!DOCTYPE") || xml.contains("<!ENTITY") || xml.indexOf('\0') >= 0)
                throw new IOException();
            image = SvgHelper.getBitmap(xml, side, side, true);
        } else {
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(bytes, 0, bytes.length, opts);
            if (opts.outWidth < 1 || opts.outHeight < 1 || opts.outWidth > 2048 || opts.outHeight > 2048)
                return null;
            opts.inJustDecodeBounds = false;
            opts.inSampleSize = 1;
            while (Math.max(opts.outWidth, opts.outHeight) / opts.inSampleSize > 96) opts.inSampleSize *= 2;
            image = BitmapFactory.decodeByteArray(bytes, 0, bytes.length, opts);
        }
        if (image == null) return null;
        Bitmap icon = Bitmap.createScaledBitmap(image, side, side, true);
        icon.setDensity(320);
        return icon;
    }

    String description() { return label + "\n\n" + getString(R.string.CatIconPacks) + " · " + icons.size(); }
    static boolean enabled() { return active != null; }

    static void restore() {
        if (restoring || enabled()) return;
        restoring = true;
        CatPlugins.worker.execute(() -> {
            try {
                if (location().isFile()) publish(read(location()));
            } catch (Exception e) { FileLog.e(e); }
        });
    }

    static void invalid() {
        AndroidUtilities.runOnUIThread(() -> Toast.makeText(ApplicationLoader.applicationContext,
                getString(R.string.CatInvalidPack), Toast.LENGTH_LONG).show());
    }

    void apply(File file) {
        if (file.renameTo(location())) publish(this);
        else invalid();
    }

    private static void publish(CatIconPack pack) {
        AndroidUtilities.runOnUIThread(() -> {
            active = pack;
            LaunchActivity a = LaunchActivity.instance;
            if (a != null && !a.isFinishing() && !a.isDestroyed() && a.getActionBarLayout() != null) a.rebuildAllFragments(true);
        }, 200);
    }

    public static void settings(BaseFragment p) {
        CatIconPack pack = active;
        AlertDialog.Builder b = new AlertDialog.Builder(p.getParentActivity())
                .setTitle(getString(R.string.CatIconPacks))
                .setMessage((pack == null ? getString(R.string.CatDefaultIcons) : pack.description())
                        + "\n\n" + getString(R.string.CatIconsHint))
                .setNegativeButton(getString(R.string.Cancel), null);
        if (pack != null) b.setPositiveButton(getString(R.string.Reset), (d, w) ->
                CatPlugins.worker.execute(() -> {
                    if (!location().exists() || location().delete()) publish(null);
                    else invalid();
                }));
        p.showDialog(b.create());
    }

    static final class IconResources extends Resources {
        final Resources base;
        IconResources(Resources base) {
            super(base.getAssets(), base.getDisplayMetrics(), base.getConfiguration());
            this.base = base;
        }
        @Override public Drawable getDrawableForDensity(int id, int density, Theme theme) {
            CatIconPack pack = active;
            Bitmap icon = pack == null ? null : pack.icons.get(id);
            if (icon == null) return base.getDrawableForDensity(id, density, theme);
            return new BitmapDrawable(base, icon);
        }
    }
}

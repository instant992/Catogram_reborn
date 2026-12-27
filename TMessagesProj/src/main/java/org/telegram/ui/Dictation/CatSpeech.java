package org.telegram.ui.Dictation;

import android.widget.Toast;
import org.json.JSONObject;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.vosk.Model;
import org.vosk.Recognizer;
import tw.nekomimi.nekogram.NekoConfig;
import java.io.*;
import java.net.URL;
import java.security.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.*;
import static org.telegram.messenger.LocaleController.getString;

public final class CatSpeech {
    private static final String NAME = "vosk-model-small-ru-0.22";
    private static final String HASH = "961D5FF98A17F4AA6DE69864D0AA71FA5BAC682301D2B5D17A3F24C5C99A46D4";
    private static final ExecutorService worker = Executors.newSingleThreadExecutor();
    private static volatile boolean loading;
    private static File model() { return new File(ApplicationLoader.applicationContext.getNoBackupFilesDir(), NAME); }
    public static boolean selected() { return NekoConfig.transcribeProvider == NekoConfig.TRANSCRIBE_VOSK; }
    public static boolean ready() { return new File(model(), "am/final.mdl").isFile(); }
    private static void notice(int id) {
        AndroidUtilities.runOnUIThread(() -> Toast.makeText(ApplicationLoader.applicationContext, getString(id), Toast.LENGTH_LONG).show());
    }
    public static void offer(BaseFragment parent) {
        if (parent == null || parent.getParentActivity() == null || ready()) return;
        if (loading) { notice(R.string.CatDownloading); return; }
        parent.showDialog(new AlertDialog.Builder(parent.getParentActivity()).setTitle(getString(R.string.CatOffline))
                .setMessage(getString(R.string.CatModelInfo))
                .setNegativeButton(getString(R.string.Cancel), null)
                .setPositiveButton(getString(R.string.OK), (dialog, which) -> {
                    if (loading || ready()) return;
                    loading = true;
                    notice(R.string.CatDownloading);
                    worker.execute(() -> {
                        try { install(); notice(R.string.CatReady); }
                        catch (Exception e) { notice(R.string.CatModelError); }
                        finally { loading = false; }
                    });
                }).create());
    }
    private static void install() throws Exception {
        File archive = File.createTempFile("speech", ".zip", ApplicationLoader.applicationContext.getCacheDir());
        File stage = new File(model().getParentFile(), NAME + ".partial");
        try {
            var connection = new URL("https://alphacephei.com/vosk/models/" + NAME + ".zip").openConnection();
            connection.setConnectTimeout(15000);
            connection.setReadTimeout(30000);
            byte[] buf = new byte[65536];
            MessageDigest hash = MessageDigest.getInstance("SHA-256");
            try (InputStream in = connection.getInputStream(); OutputStream out = new FileOutputStream(archive)) {
                for (int n; (n = in.read(buf)) != -1;) {
                    if (archive.length() + n > 46236750L) throw new IOException();
                    hash.update(buf, 0, n);
                    out.write(buf, 0, n);
                }
            }
            if (!HASH.equalsIgnoreCase(org.telegram.messenger.Utilities.bytesToHex(hash.digest()))) throw new IOException();
            try (ZipInputStream zip = new ZipInputStream(new BufferedInputStream(new FileInputStream(archive)))) {
                for (ZipEntry entry; (entry = zip.getNextEntry()) != null;) {
                    if (entry.isDirectory()) continue;
                    if (!entry.getName().startsWith(NAME + "/")) throw new IOException();
                    File dest = new File(stage, entry.getName().substring(NAME.length()+1));
                    if (!dest.getCanonicalPath().startsWith(stage.getCanonicalPath() + "/")) throw new IOException();
                    dest.getParentFile().mkdirs();
                    try (OutputStream out = new FileOutputStream(dest)) {
                        for (int n; (n = zip.read(buf)) != -1;) out.write(buf, 0, n);
                    }
                }
            }
            if (!new File(stage, "am/final.mdl").isFile() || !stage.renameTo(model())) throw new IOException();
        } finally { archive.delete(); }
    }

    public static Runnable transcribe(String path, double duration, DictationAsr.FileListener listener) {
        AtomicBoolean cancelled = new AtomicBoolean();
        worker.execute(() -> {
            String result = null;
            try {
                if (cancelled.get()) return;
                if (!ready() || !DictationAsr.fitsLocalTranscription(duration)) throw new IOException();
                float[] pcm = DictationAsr.decodeSafely(path);
                if (pcm == null || pcm.length == 0) throw new IOException();
                try (Model m = new Model(model().getPath()); Recognizer r = new Recognizer(m, 16000f)) {
                    StringBuilder text = new StringBuilder();
                    short[] frame = new short[4000];
                    for (int i=0; i<pcm.length; i+=frame.length) {
                        if (cancelled.get()) return;
                        int n = Math.min(frame.length, pcm.length-i);
                        for (int k=0;k<n;k++) frame[k]=(short)Math.max(-32768, Math.min(32767, Math.round(pcm[i+k]*32768)));
                        if (r.acceptWaveForm(frame,n)) text.append(new JSONObject(r.getResult()).optString("text")).append(' ');
                    }
                    result = text.append(new JSONObject(r.getFinalResult()).optString("text")).toString().trim();
                }
            } catch (Exception | LinkageError | OutOfMemoryError error) { notice(R.string.CatSpeechError); }
            String value = result;
            AndroidUtilities.runOnUIThread(() -> {
                if (!cancelled.get()) {
                    if (value != null && value.isEmpty()) listener.onUnknownLanguage();
                    else listener.onText(value, new int[0], true);
                }
            });
        });
        return () -> cancelled.set(true);
    }
}

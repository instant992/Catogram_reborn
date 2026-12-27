package org.telegram.ui;

import android.content.*;
import android.graphics.Bitmap;
import android.graphics.Matrix;
import android.os.Bundle;
import android.os.IBinder;
import android.os.ParcelFileDescriptor;
import android.view.*;
import android.widget.*;
import org.telegram.messenger.*;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import java.io.File;
import java.util.Locale;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

public final class CatPdfViewer extends BaseFragment implements ServiceConnection {
    private final File file;
    private final String title;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private Context app;
    private ICatPdf renderer;
    private PageView pageView;
    private TextView previous, next, status;
    private int index, count, generation;
    private boolean bound, destroyed;

    public static boolean open(BaseFragment parent, MessageObject message) {
        if (parent == null || message == null || message.getDocument() == null) return false;
        String name = message.getDocumentName();
        if (!"application/pdf".equalsIgnoreCase(message.getDocument().mime_type)
                && (name == null || !name.toLowerCase(Locale.ROOT).endsWith(".pdf"))) return false;
        File file = new File(message.messageOwner.attachPath == null ? "" : message.messageOwner.attachPath);
        if (!file.isFile()) file = FileLoader.getInstance(message.currentAccount).getPathToMessage(message.messageOwner);
        return file != null && file.isFile() && parent.presentFragment(new CatPdfViewer(file, name));
    }

    private CatPdfViewer(File file, String name) {
        this.file = file;
        title = name == null || name.isEmpty() ? "PDF" : name;
    }

    @Override public boolean isSwipeBackEnabled(MotionEvent event) { return false; }

    @Override public View createView(Context context) {
        actionBar.setTitle(title);
        actionBar.setBackButtonImage(R.drawable.ic_ab_back);
        actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override public void onItemClick(int id) { if (id == -1) finishFragment(); }
        });
        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        pageView = new PageView(context);
        pageView.setBackgroundColor(0xff303238);
        root.addView(pageView, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout controls = new LinearLayout(context);
        previous = label(controls, "‹", 1);
        status = label(controls, "…", 4);
        next = label(controls, "›", 1);
        previous.setContentDescription(getString(R.string.CatPrevPage));
        next.setContentDescription(getString(R.string.Next));
        previous.setOnClickListener(v -> load(index - 1));
        next.setOnClickListener(v -> load(index + 1));
        root.addView(controls, -1, dp(60));
        fragmentView = root;
        app = context.getApplicationContext();
        if (!bound) {
            try {
                bound = app.bindService(new Intent(app, CatPdfService.class), this, Context.BIND_AUTO_CREATE);
            } catch (RuntimeException ignored) {}
        }
        if (!bound) fail();
        else if (renderer != null) load(index);
        return root;
    }

    private TextView label(LinearLayout parent, String text, int weight) {
        TextView view = new TextView(parent.getContext());
        view.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
        view.setTextSize(weight == 1 ? 32 : 15);
        view.setGravity(Gravity.CENTER);
        view.setText(text);
        view.setEnabled(false);
        parent.addView(view, new LinearLayout.LayoutParams(0, -1, weight));
        return view;
    }

    @Override public void onServiceConnected(ComponentName name, IBinder binder) {
        if (destroyed) return;
        renderer = ICatPdf.Stub.asInterface(binder);
        load(index);
    }
    @Override public void onServiceDisconnected(ComponentName name) {
        renderer = null;
        if (!destroyed) {
            if (bound) app.unbindService(this);
            bound = false;
            fail();
        }
    }
    private void fail() {
        generation++;
        status.setText(getString(R.string.CatPdfError));
        previous.setEnabled(false);
        next.setEnabled(false);
    }
    private void load(int number) {
        if (destroyed || renderer == null || number < 0 || count > 0 && number >= count) return;
        int ticket = ++generation;
        ICatPdf service = renderer;
        status.setText("…");
        previous.setEnabled(false);
        next.setEnabled(false);
        worker.execute(() -> {
            Bundle result = null;
            try (ParcelFileDescriptor fd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)) {
                result = service.render(fd, number);
            } catch (Exception ignored) {}
            Bundle reply = result;
            AndroidUtilities.runOnUIThread(() -> {
                if (ticket != generation || destroyed) return;
                Bitmap image = reply == null ? null : reply.getParcelable("image");
                if (image == null) { fail(); return; }
                count = reply.getInt("count");
                index = number;
                pageView.show(image);
                status.setText((index + 1) + " / " + count);
                previous.setEnabled(index > 0);
                next.setEnabled(index + 1 < count);
                previous.setAlpha(index > 0 ? 1f : .3f);
                next.setAlpha(index + 1 < count ? 1f : .3f);
            });
        });
    }
    @Override public void onFragmentDestroy() {
        destroyed = true;
        generation++;
        if (bound) app.unbindService(this);
        bound = false;
        worker.shutdownNow();
        if (pageView != null) pageView.setImageDrawable(null);
        super.onFragmentDestroy();
    }

    private static final class PageView extends ImageView {
        private final Matrix transform = new Matrix();
        private final ScaleGestureDetector pinch;
        private final GestureDetector gestures;
        private float zoom = 1, x, y;
        PageView(Context context) {
            super(context);
            setScaleType(ScaleType.MATRIX);
            pinch = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                @Override public boolean onScale(ScaleGestureDetector d) {
                    magnify(zoom * d.getScaleFactor(), d.getFocusX(), d.getFocusY());
                    return true;
                }
            });
            gestures = new GestureDetector(context, new GestureDetector.SimpleOnGestureListener() {
                @Override public boolean onDown(MotionEvent e) { return true; }
                @Override public boolean onDoubleTap(MotionEvent e) {
                    magnify(zoom > 1 ? 1 : 2.5f, e.getX(), e.getY());
                    return true;
                }
                @Override public boolean onScroll(MotionEvent a, MotionEvent b, float dx, float dy) {
                    if (!pinch.isInProgress()) { x -= dx; y -= dy; fit(); }
                    return true;
                }
            });
        }
        void show(Bitmap image) {
            setImageBitmap(image);
            zoom = 1;
            x = y = 0;
            fit();
        }
        private void magnify(float value, float fx, float fy) {
            float target = Math.max(1, Math.min(5, value));
            x = fx - (fx - x) * target / zoom;
            y = fy - (fy - y) * target / zoom;
            zoom = target;
            fit();
        }
        @Override public boolean onTouchEvent(MotionEvent event) {
            pinch.onTouchEvent(event);
            gestures.onTouchEvent(event);
            return true;
        }
        @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
            super.onSizeChanged(w, h, oldW, oldH);
            fit();
        }
        private void fit() {
            if (getDrawable() == null || getWidth() == 0 || getHeight() == 0) return;
            float w = getDrawable().getIntrinsicWidth(), h = getDrawable().getIntrinsicHeight();
            float s = zoom * Math.min(getWidth() / w, getHeight() / h);
            float dx = getWidth() - w*s, dy = getHeight() - h*s;
            x = dx >= 0 ? dx/2 : Math.max(dx, Math.min(x, 0));
            y = dy >= 0 ? dy/2 : Math.max(dy, Math.min(y, 0));
            transform.setScale(s, s);
            transform.postTranslate(x, y);
            setImageMatrix(transform);
        }
    }
}

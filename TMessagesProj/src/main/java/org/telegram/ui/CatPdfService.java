package org.telegram.ui;

import android.app.Service;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.pdf.PdfRenderer;
import android.os.Bundle;
import android.os.IBinder;
import android.os.ParcelFileDescriptor;

public final class CatPdfService extends Service {
    private final ICatPdf.Stub binder = new ICatPdf.Stub() {
        @Override public synchronized Bundle render(ParcelFileDescriptor file, int index) {
            // The renderer owns the descriptor on successful construction.
            PdfRenderer renderer;
            try {
                renderer = new PdfRenderer(file);
            } catch (Exception e) {
                try { file.close(); } catch (Exception ignored) {}
                return null;
            }
            try (PdfRenderer pdf = renderer; PdfRenderer.Page page = pdf.openPage(index)) {
                int w = page.getWidth(), h = page.getHeight();
                if (w <= 0 || h <= 0) return null;
                double scale = Math.min(2400.0 / Math.max(w, h), Math.sqrt(3200000.0 / w / h));
                Bitmap image = Bitmap.createBitmap(Math.max(1, (int)(w * scale)), Math.max(1, (int)(h * scale)), Bitmap.Config.ARGB_8888);
                image.eraseColor(Color.WHITE);
                page.render(image, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                Bundle result = new Bundle();
                result.putInt("count", pdf.getPageCount());
                result.putParcelable("image", image);
                return result;
            } catch (Exception | OutOfMemoryError e) {
                return null;
            }
        }
    };
    @Override public IBinder onBind(Intent intent) { return binder; }
}

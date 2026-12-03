package com.simplecraft.pdfcraft.bench;

import android.graphics.Bitmap;
import android.graphics.Matrix;
import android.graphics.pdf.LoadParams;
import android.graphics.pdf.PdfRenderer;
import android.os.Build;
import android.os.ParcelFileDescriptor;
import java.io.File;
import java.io.IOException;

final class PlatformPdf implements RenderDocument {
    private final PdfRenderer renderer;

    PlatformPdf(File file, boolean encrypted) throws IOException {
        ParcelFileDescriptor fd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
        try {
            renderer = encrypted ? openEncrypted(fd) : new PdfRenderer(fd);
        } catch (IOException | RuntimeException failure) {
            fd.close();
            throw failure;
        }
    }

    private static PdfRenderer openEncrypted(ParcelFileDescriptor fd) throws IOException {
        if (Build.VERSION.SDK_INT < 35) throw new IOException("Fixture password requires the API 35 adapter");
        return new PdfRenderer(fd, new LoadParams.Builder().setPassword("stage3a-demo").build());
    }

    @Override public int pageCount() { return renderer.getPageCount(); }

    @Override public float[] pagePoints(int page) {
        try (PdfRenderer.Page selected = renderer.openPage(page)) {
            return new float[]{selected.getWidth(), selected.getHeight()};
        }
    }

    @Override public void draw(int page, Bitmap bitmap, Frame frame) {
        try (PdfRenderer.Page selected = renderer.openPage(page)) {
            Matrix transform = new Matrix();
            transform.setValues(new float[]{
                    (float) frame.width() / selected.getWidth(), 0, -frame.x(),
                    0, (float) frame.height() / selected.getHeight(), -frame.y(),
                    0, 0, 1,
            });
            selected.render(bitmap, null, transform, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
        }
    }

    @Override public void close() { renderer.close(); }
}

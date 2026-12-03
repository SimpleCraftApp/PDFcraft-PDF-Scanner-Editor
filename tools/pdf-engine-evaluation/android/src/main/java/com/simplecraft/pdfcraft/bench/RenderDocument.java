package com.simplecraft.pdfcraft.bench;

import android.graphics.Bitmap;
import android.graphics.Color;
import java.io.File;
import java.io.IOException;

/** Evaluation-only adapter. Geometry and bitmap ownership stay outside either engine. */
interface RenderDocument extends AutoCloseable {
    interface Opener { RenderDocument open(File fixture, boolean encrypted) throws IOException; }
    int pageCount();
    float[] pagePoints(int page) throws IOException;
    void draw(int page, Bitmap bitmap, Frame frame) throws IOException;
    @Override void close() throws IOException;

    record Frame(int width, int height, int x, int y, int outputWidth, int outputHeight) {
        static Frame fit(float[] points, int edge, boolean tile) {
            if (points.length != 2 || !Float.isFinite(points[0]) || !Float.isFinite(points[1])
                    || points[0] <= 0 || points[1] <= 0 || edge < 1 || edge > 4096) {
                throw new IllegalArgumentException("Unsafe render geometry");
            }
            float scale = edge / Math.max(points[0], points[1]);
            int w = Math.max(1, Math.round(points[0] * scale));
            int h = Math.max(1, Math.round(points[1] * scale));
            int x = tile ? w / 4 : 0;
            int y = tile ? h / 4 : 0;
            int outWidth = tile ? Math.min(512, w - x) : w;
            int outHeight = tile ? Math.min(512, h - y) : h;
            return new Frame(w, h, x, y, outWidth, outHeight);
        }
        Bitmap allocate() {
            Bitmap bitmap = Bitmap.createBitmap(outputWidth, outputHeight, Bitmap.Config.ARGB_8888);
            bitmap.eraseColor(Color.WHITE);
            return bitmap;
        }
    }
}

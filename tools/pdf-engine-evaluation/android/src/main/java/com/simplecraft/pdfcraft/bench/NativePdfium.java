package com.simplecraft.pdfcraft.bench;

import android.graphics.Bitmap;
import android.os.ParcelFileDescriptor;
import java.io.File;
import java.io.IOException;

final class NativePdfium implements RenderDocument {
    private static native void initialize();
    private static native void shutdown();
    private static native long openFd(int fd, boolean withPassword) throws IOException;
    private static native void closeHandle(long handle);
    private static native int count(long handle);
    private static native float[] pageSize(long handle, int page) throws IOException;
    private static native void renderPixels(long handle, int page, Bitmap bitmap, int w, int h, int x, int y) throws IOException;
    private long handle;

    static void start() { System.loadLibrary("pdfium_bridge"); initialize(); }
    static void stop() { shutdown(); }

    NativePdfium(File file, boolean encrypted) throws IOException {
        try (ParcelFileDescriptor fd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)) {
            // Native duplicates the descriptor and individually owns the duplicate.
            handle = openFd(fd.getFd(), encrypted);
        }
    }

    @Override public int pageCount() { return count(handle); }
    @Override public float[] pagePoints(int page) throws IOException { return pageSize(handle, page); }
    @Override public void draw(int page, Bitmap bitmap, Frame frame) throws IOException {
        renderPixels(handle, page, bitmap, frame.width(), frame.height(), frame.x(), frame.y());
    }
    @Override public void close() {
        if (handle != 0) { closeHandle(handle); handle = 0; }
    }
}

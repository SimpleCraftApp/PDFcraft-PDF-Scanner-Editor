package com.simplecraft.pdfcraft.ocr;

import android.os.ParcelFileDescriptor;

interface IOcrWorker {
    byte[] recognize(in ParcelFileDescriptor image, String languages, int orientation, boolean contrast);
    oneway void cancel();
}

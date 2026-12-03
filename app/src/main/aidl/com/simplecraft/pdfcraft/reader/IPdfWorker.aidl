package com.simplecraft.pdfcraft.reader;

import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.os.SharedMemory;

interface IPdfWorker {
    Bundle openDocument(in ParcelFileDescriptor source, @nullable String password);
    Bundle geometry(int page);
    Bundle render(int page, int fullWidth, int fullHeight, int left, int top,
        int width, int height, in SharedMemory output);
    Bundle closeDocument();
}

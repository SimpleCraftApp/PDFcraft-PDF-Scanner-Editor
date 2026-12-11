package com.simplecraft.pdfcraft.reader;

import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.os.SharedMemory;

interface IPdfWorker {
    Bundle openDocument(in ParcelFileDescriptor source, @nullable String password);
    Bundle geometry(int page);
    Bundle render(int page, int fullWidth, int fullHeight, int left, int top,
        int width, int height, int background, in SharedMemory output);
    Bundle closeDocument();
    Bundle textChunk(int page, int offset);
    Bundle find(int page, String query, boolean matchCase, boolean wholeWord);
    Bundle select(int page, in Bundle start, in Bundle end);
    Bundle links(int page);
    Bundle positionedWords(int page);
}

package com.simplecraft.pdfcraft.structural;

import android.os.ParcelFileDescriptor;

interface IStructuralWorker {
    int[] run(in ParcelFileDescriptor[] sources, in @nullable ParcelFileDescriptor output,
        int mode, in int[] mapping, int angle, in byte[] password, int deadlineSeconds);
    int[] geometry(in ParcelFileDescriptor source, in int[] samples);
    byte[] rasterSignature(in ParcelFileDescriptor source, in int[] samples);
    byte[] editingInfo(in ParcelFileDescriptor source, int page, int deadlineSeconds);
    byte[] contentInfo(in ParcelFileDescriptor source, int page, int deadlineSeconds);
    oneway void cancel();
}

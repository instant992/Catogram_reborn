package org.telegram.ui;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;

interface ICatPdf {
    Bundle render(in ParcelFileDescriptor document, int page);
}

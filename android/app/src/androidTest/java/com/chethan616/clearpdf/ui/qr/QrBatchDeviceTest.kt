package com.chethan616.clearpdf.ui.qr

import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class QrBatchDeviceTest {
    @Test fun printableSheetChecksEveryLabelAcrossPageBreak() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val rows = (1..13).map { QrRow("Desk $it", "https://example.org/desk/$it") }
        val file = File.createTempFile("qr-label-test-", ".pdf", context.cacheDir)
        try {
            batchExport(context, rows, QrStyle(rounded = true, frame = true), file, true)
            PdfRenderer(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)).use {
                assertEquals(2, it.pageCount)
            }
        } finally { file.delete() }
    }
}

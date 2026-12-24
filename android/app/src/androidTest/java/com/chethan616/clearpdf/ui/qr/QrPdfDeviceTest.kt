package com.chethan616.clearpdf.ui.qr

import android.graphics.pdf.PdfDocument
import android.net.Uri
import androidx.test.platform.app.InstrumentationRegistry
import com.chethan616.clearpdf.engine.Engine
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class QrPdfDeviceTest {
    @Test fun printableAndStampedCopiesDecodeAtTheirActualPositions() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val content = "https://example.org/class"
        val bitmap = artwork(context, content, QrStyle(rounded = true, caption = "Class notes"), 768)
        val folder = File(context.cacheDir, "qr-test-" + System.nanoTime()).apply { mkdirs() }
        try {
            val output = File(folder, "output.pdf")
            val width = 40f * 72 / 25.4f
            val printed = printQr(output, bitmap, width)
            assertEquals(40f, printed.width() * 25.4f / 72, .01f)
            assertTrue(checkPdf(output, 1, printed, content))

            val original = File(folder, "original.pdf")
            val source = PdfDocument()
            try {
                for (page in 1..2) source.finishPage(source.startPage(PdfDocument.PageInfo.Builder(595, 842, page).create()))
                original.outputStream().use(source::writeTo)
            } finally { source.close() }
            val before = original.readBytes()
            val engine = Engine.open()
            val placed = stampQr(context, engine, Uri.fromFile(original), output, bitmap, 2, width, .25f, .8f)
            assertTrue(checkPdf(output, 2, placed, content))
            assertFalse(checkPdf(output, 1, placed, content))
            assertArrayEquals(before, original.readBytes())
        } finally { folder.deleteRecursively(); bitmap.recycle() }
    }
}

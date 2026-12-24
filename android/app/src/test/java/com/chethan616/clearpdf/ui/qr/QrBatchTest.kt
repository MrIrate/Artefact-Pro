package com.chethan616.clearpdf.ui.qr

import android.graphics.BitmapFactory
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.zip.ZipFile

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class QrBatchTest {
    private val context get() = RuntimeEnvironment.getApplication()
    @Test fun quotedCsvAndIndividualPngExports() {
        val rows = csvRows("\uFEFFLabel,URL\r\n\"Class, A\",https://example.org/a\r\n\"Room \"\"B\"\"\",https://example.org/b")
        assertEquals(listOf("Class, A", "Room \"B\""), rows.map { it.label })
        val file = File.createTempFile("batch-", ".out", context.cacheDir)
        try {
            batchExport(context, rows, QrStyle(rounded = true), file, false)
            ZipFile(file).use { zip ->
                assertEquals(2, zip.size())
                zip.entries().asSequence().forEachIndexed { i, entry ->
                    zip.getInputStream(entry).use { assertTrue(readsAs(BitmapFactory.decodeStream(it), rows[i].url)) }
                }
            }
        } finally { file.delete() }
    }
    @Test fun invalidRowsRejectWholeBatch() {
        for (csv in listOf("Label,URL\na,not-a-link", "Label,URL\n\"oops,url", "Label,Other\na,https://a.com"))
            assertTrue(runCatching { csvRows(csv) }.isFailure)
    }
    @Test fun manualSaveFavoritesDesignsAndOptionalHistory() = runBlocking {
        val db = QrLibrary.get(context)
        val content = "example"
        recordScan(context, content)
        assertTrue(db.history().isEmpty())
        context.getSharedPreferences("qr-library-settings", 0).edit().putBoolean("history", true).commit()
        recordScan(context, content)
        recordScan(context, content)
        assertEquals(listOf(content), db.history())
        val style = QrStyle(frame = true, caption = "Study")
        db.save("Class", content, style)
        db.favorite(db.codes().single())
        db.saveDesign("Paper", style)
        db.clearHistory()
        assertEquals(style, db.codes().single().style)
        assertTrue(db.codes().single().favorite)
        assertEquals(style, db.designs().single().style)
        db.remove(db.codes().single().id)
        assertTrue(db.codes().isEmpty())
    }
}

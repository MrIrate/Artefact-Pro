package com.chethan616.clearpdf.engine

import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class SerbianOcrDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun invalidImportLeavesNoModelOrPartialFile() = inSandbox { dir, store ->
        val file = File(dir, "srp.traineddata").apply { writeText("invalid model") }
        assertThrows(IllegalArgumentException::class.java) { store.import(Uri.fromFile(file)) }
        assertTrue(store.installed().isEmpty())
        assertTrue(File(dir, "ocr/tessdata").listFiles().orEmpty().isEmpty())
    }

    @Test fun recognizesCyrillic() = roundTrip(SerbianModel.Cyrillic, "Љубав, Ђорђе и Његош.")
    @Test fun recognizesLatin() = roundTrip(SerbianModel.Latin, "Čačak, Đorđe i Željko.")

    private fun roundTrip(model: SerbianModel, sentence: String) = inSandbox { dir, store ->
        val fixture = File(context.filesDir, "ocr-test-input/${model.code}.traineddata")
        assumeTrue("Supply the official model as described in docs/serbian-ocr.md", fixture.isFile)
        assertEquals(model, store.import(Uri.fromFile(fixture)))
        assertEquals(listOf(model), store.installed())
        // Reject a damaged replacement without losing the working model.
        val damaged = File(dir, fixture.name).apply { writeText("truncated") }
        assertThrows(IllegalArgumentException::class.java) { store.import(Uri.fromFile(damaged)) }
        assertEquals(listOf(model), store.installed())

        val image = File(dir, "scan.png")
        val bitmap = Bitmap.createBitmap(1100, 160, Bitmap.Config.ARGB_8888)
        try {
            Canvas(bitmap).apply {
                drawColor(Color.WHITE)
                drawText(sentence, 30f, 104f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; textSize = 60f })
            }
            image.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        } finally { bitmap.recycle() }

        runBlocking {
            val engine = Engine.open()
            val id = engine.tool("doc_create", mapOf("from" to "images", "paths" to listOf(image.path))).getLong("doc").toULong()
            val pdf = File(dir, "result.pdf")
            try {
                assertTrue(engine.command { pagePlainText(id, 0u) }.isBlank())
                assertTrue(store.recognize(engine, id, model) > 0uL)
                assertEquals(0uL, store.recognize(engine, id, model))
                engine.tool("doc_save", mapOf("doc" to id, "path" to pdf.path, "full" to true))
            } finally { engine.command { close(id, true) } }
            assertTrue(store.remove(model))
            val reopened = engine.command { open(pdf.path, null).id }
            try {
                assertEquals(sentence, engine.command { pagePlainText(reopened, 0u) }.trim().replace(Regex("\\s+"), " "))
                val query = sentence.split(' ')[1]
                assertTrue(engine.command { findInPage(reopened, 0u, query, true, true) }.isNotEmpty())
            } finally { engine.command { close(reopened, true) }; engine.session.close() }
        }
    }

    private fun inSandbox(block: (File, ImportedOcr) -> Unit) {
        val dir = java.nio.file.Files.createTempDirectory(context.cacheDir.toPath(), "ocr-test").toFile()
        try {
            val isolated = object : ContextWrapper(context) { override fun getNoBackupFilesDir(): File = dir }
            block(dir, ImportedOcr(isolated))
        } finally { dir.deleteRecursively() }
    }
}

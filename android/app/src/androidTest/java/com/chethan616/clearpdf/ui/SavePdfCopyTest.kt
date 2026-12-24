package com.chethan616.clearpdf.ui

import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.SavedStateHandle
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class SavePdfCopyTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun createdOriginal() = verify(true)
    @Test fun externalOriginal() = verify(false)

    @Test fun downloadOriginal() = verify(false, download = true)

    private fun verify(created: Boolean, download: Boolean = false) {
        val vm = ui.runOnUiThread { AppViewModel(ui.activity.application, SavedStateHandle()) }
        val dir = if (created) vm.files.createdDir else ui.activity.cacheDir
        val original = File.createTempFile("original", ".pdf", dir)
        val copy = File(ui.activity.cacheDir, "edited-" + original.name)
        var downloadUri: Uri? = null
        try {
            val pdf = PdfDocument()
            try {
                pdf.finishPage(pdf.startPage(PdfDocument.PageInfo.Builder(320, 480, 1).create()))
                original.outputStream().use(pdf::writeTo)
            } finally { pdf.close() }
            val bytes = original.readBytes()
            val source = if (download) vm.files.saveToDownloads(original, original.name).also { downloadUri = it } else Uri.fromFile(original)
            ui.runOnIdle { vm.open(source) }
            ui.waitUntil(30000) { vm.document != null }
            val doc = vm.document!!
            ui.runOnIdle { vm.runTool(doc, "page_rotate", mapOf("pages" to listOf(1), "degrees" to 90)) }
            ui.waitUntil(10000) { doc.info.dirty }
            ui.runOnIdle {
                vm.saveCopyAs(doc)
                vm.onPause()
            }
            ui.runOnIdle {
                vm.copyTo(null)
                assertTrue(doc.info.dirty)
                vm.saveCopyAs(doc)
                vm.onPause()
            }
            ui.runOnIdle {
                vm.copyTo(Uri.fromFile(copy))
            }
            ui.waitUntil(10000) { copy.length() > 0 && !doc.info.dirty }
            ui.runOnIdle { vm.closeDocument() }
            ui.waitUntil(10000) { vm.document == null }
            assertArrayEquals(bytes, ui.activity.contentResolver.openInputStream(source)!!.use { it.readBytes() })
            PdfRenderer(ParcelFileDescriptor.open(copy, ParcelFileDescriptor.MODE_READ_ONLY)).use {
                it.openPage(0).use { page -> assertEquals(480, page.width) }
            }
        } finally { downloadUri?.let { ui.activity.contentResolver.delete(it, null, null) }; original.delete(); copy.delete() }
    }
}

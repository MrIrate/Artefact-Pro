package com.chethan616.clearpdf.ui

import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import com.chethan616.clearpdf.ui.viewer.PageMode
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.SavedStateHandle
import com.chethan616.clearpdf.R
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class PdfTabSwitcherTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun clean() = switchBetweenEditedPdfs(clean = true)
    @Test fun liquidGlass() = switchBetweenEditedPdfs(clean = false)

    private val fixtureDir by lazy { File(ui.activity.filesDir, "pdf-tabs-" + java.util.UUID.randomUUID()).apply { mkdirs() } }

    @org.junit.After fun removeFixtures() { fixtureDir.deleteRecursively() }

    private fun fixture(name: String): File {
        val file = File(fixtureDir, name)
        val pdf = PdfDocument()
        try {
            for (i in 1..6) {
                val page = pdf.startPage(PdfDocument.PageInfo.Builder(400, 600, i).create())
                page.canvas.drawText("$name, page $i", 40f, 80f, Paint())
                pdf.finishPage(page)
            }
            file.outputStream().use(pdf::writeTo)
        } finally {
            pdf.close()
        }
        return file
    }

    private fun switchBetweenEditedPdfs(clean: Boolean) {
        val a = fixture("Lecture.pdf")
        val b = fixture("Workbook.pdf")
        val original = a.readBytes()
        val vm = ui.runOnUiThread {
            AppViewModel(ui.activity.application, SavedStateHandle()).also {
                it.finishOnboarding()
                it.updateCleanAppearance(clean)
                it.open(Uri.fromFile(a))
            }
        }
        ui.setContent { ClearApp(vm, {}, {}) }
        fun ready(name: String) = ui.waitUntil(30_000) {
            vm.document?.name == name && !vm.opening && vm.document!!.viewer.viewW > 0f
        }
        fun tabs() {
            ui.onNodeWithContentDescription(ui.activity.getString(R.string.pdf_tabs)).performClick()
        }
        ready(a.name)
        val first = vm.document!!
        ui.runOnIdle { vm.runTool(first, "page_rotate", mapOf("pages" to listOf(1), "degrees" to 90)) }
        ui.waitUntil(10_000) { first.info.dirty && first.info.undo != null }
        fun position(doc: OpenDocument, page: Int, zoom: Float) {
            vm.setPageMode(doc, if (clean) PageMode.Continuous else PageMode.SinglePage)
            doc.viewer.goToPage(page)
            doc.viewer.zoomTo(zoom, Offset(doc.viewer.viewW / 2f, doc.viewer.viewH / 2f))
        }
        ui.runOnIdle { position(first, 3, 2f) }
        val page = first.viewer.currentPage
        val zoom = first.viewer.zoom
        assertTrue(page > 0 && zoom > 1)
        tabs()
        ui.onNodeWithText(ui.activity.getString(R.string.pdf_open_tab)).performClick()
        ui.runOnIdle {
            assertEquals(FilePickKind.PdfTab, vm.filePicks.tryReceive().getOrNull())
            vm.onFilesPicked(FilePickKind.PdfTab, emptyList())
            assertSame(first, vm.document)
            assertTrue(first.info.dirty)
            vm.onFilesPicked(FilePickKind.PdfTab, listOf(Uri.fromFile(File(fixtureDir, "missing.pdf"))))
        }
        ui.waitUntil(10_000) { !vm.opening }
        ui.runOnIdle {
            assertSame(first, vm.document)
            assertTrue(first.info.dirty)
            vm.onFilesPicked(FilePickKind.PdfTab, listOf(Uri.fromFile(b)))
        }
        ready(b.name)
        val second = vm.document!!
        ui.runOnIdle { position(second, 1, 1.5f) }
        val secondPage = second.viewer.currentPage
        tabs()
        ui.onNodeWithText(b.name).assertIsDisplayed()
        ui.onNodeWithText(a.name).performClick()
        ready(a.name)
        ui.runOnIdle {
            assertSame(first, vm.document)
            assertEquals(page, first.viewer.currentPage)
            assertEquals(zoom, first.viewer.zoom, 0f)
            assertTrue(first.info.dirty)
            assertArrayEquals(original, a.readBytes())
            vm.undo(first)
        }
        ui.waitUntil(10_000) { first.info.redo != null }
        ui.runOnIdle { vm.onFilesPicked(FilePickKind.PdfTab, listOf(Uri.fromFile(b))) }
        ready(b.name)
        ui.runOnIdle {
            assertSame(second, vm.document)
            assertEquals(secondPage, second.viewer.currentPage)
            assertEquals(1.5f, second.viewer.zoom, 0f)
            assertEquals(2, vm.openDocuments.size)
            vm.closeDocument()
        }
        ready(a.name)
        ui.runOnIdle { vm.closeDocument() }
        ui.waitUntil(10_000) { vm.openDocuments.isEmpty() }
    }
}

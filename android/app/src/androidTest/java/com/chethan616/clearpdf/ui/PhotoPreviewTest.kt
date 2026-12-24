package com.chethan616.clearpdf.ui

import android.content.ContentUris
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.SavedStateHandle
import com.chethan616.clearpdf.R
import com.chethan616.clearpdf.notes.Note
import com.chethan616.clearpdf.notes.NoteKind
import java.io.File
import java.util.UUID
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class PhotoPreviewTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun cleanPreviewAndFilesExport() = previewAndSave(clean = true, attached = false)
    @Test fun liquidGlassPreviewAndNoteSave() = previewAndSave(clean = false, attached = true)

    private fun previewAndSave(clean: Boolean, attached: Boolean) {
        val activity = ui.activity
        val vm = ui.runOnUiThread {
            AppViewModel(activity.application, SavedStateHandle()).apply {
                finishOnboarding()
                closeWhatsNew()
                updateCleanAppearance(clean)
            }
        }
        val id = UUID.randomUUID().toString()
        val original = if (attached) vm.notes.newMedia("png") else File(activity.cacheDir, "photo-$id.png")
        val pixels = IntArray(800 * 600) { index ->
            val x = index % 800
            val y = index / 800
            val shade = if ((x / 5 + y / 20) % 2 == 0) 100 else 155
            android.graphics.Color.rgb(shade, shade, shade)
        }
        val bitmap = Bitmap.createBitmap(pixels, 800, 600, Bitmap.Config.ARGB_8888)
        original.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        bitmap.recycle()
        val originalBytes = original.readBytes()
        val resolver = activity.contentResolver
        val downloads = MediaStore.Downloads.EXTERNAL_CONTENT_URI
        fun exportedUri(): Uri? {
            val column = MediaStore.MediaColumns._ID
            val name = "${original.nameWithoutExtension} edited.jpg"
            return resolver.query(downloads, arrayOf(column), "${MediaStore.MediaColumns.DISPLAY_NAME} = ?", arrayOf(name), null)?.use {
                if (it.moveToFirst()) ContentUris.withAppendedId(downloads, it.getLong(0)) else null
            }
        }
        ui.setContent { ClearApp(vm, {}, {}) }
        try {
            ui.waitUntil(15_000) { vm.notes.loaded }
            ui.runOnIdle {
                if (attached) {
                    vm.notes.add(Note(id, NoteKind.Text, images = listOf(original.name)))
                    vm.editingPhoto = id to original.name
                } else {
                    vm.open(Uri.fromFile(original))
                }
            }
            val label = activity.getString(R.string.photo_preview)
            ui.waitUntil(30_000) {
                ui.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty()
            }
            val exposure = activity.getString(R.string.photo_exposure)
            val rowId = ui.onNode(hasScrollToNodeAction() and hasAnyDescendant(hasText(exposure)))
                .fetchSemanticsNode().id
            val adjustments = ui.onNode(SemanticsMatcher("photo adjustment row") { it.id == rowId })
            for (setting in listOf(R.string.photo_clarity, R.string.photo_sharpen)) {
                val name = activity.getString(setting)
                val tab = hasText(name) and hasClickAction()
                adjustments.performScrollToNode(tab)
                ui.onNode(tab).performClick()
                ui.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress))
                    .performSemanticsAction(SemanticsActions.SetProgress) { it(70f) }
            }
            ui.onNodeWithText(label).performClick()
            val imageMatcher = hasContentDescription(label) and SemanticsMatcher.keyIsDefined(SemanticsProperties.StateDescription)
            ui.waitUntil(20_000) { ui.onAllNodes(imageMatcher).fetchSemanticsNodes().isNotEmpty() }
            val image = ui.onNode(imageMatcher)
            val initialZoom = image.fetchSemanticsNode().config[SemanticsProperties.StateDescription]
            ui.onNodeWithContentDescription(activity.getString(R.string.common_done)).assertDoesNotExist()
            image.performTouchInput {
                down(0, center - Offset(35f, 0f))
                down(1, center + Offset(35f, 0f))
                for (step in 1..8) {
                    val dx = 35f + 12f * step
                    updatePointerTo(0, center - Offset(dx, 0f))
                    updatePointerTo(1, center + Offset(dx, 0f))
                    move()
                }
                up(1)
                up(0)
            }
            image.assert(!SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, initialZoom))
            ui.onNodeWithContentDescription(activity.getString(R.string.common_back)).performClick()
            ui.onNodeWithContentDescription(activity.getString(R.string.common_done)).performClick()
            if (attached) {
                ui.waitUntil(20_000) { vm.editingPhoto == null }
                val edited = ui.runOnIdle { vm.notes.get(id)!!.images.single() }
                assertTrue(edited != original.name)
                assertEdited(BitmapFactory.decodeFile(vm.notes.file(edited).path), pixels)
            } else {
                ui.waitUntil(20_000) { vm.editingImage == null && exportedUri() != null }
                resolver.openInputStream(exportedUri()!!)!!.use { input ->
                    assertEdited(BitmapFactory.decodeStream(input), pixels)
                }
            }
            assertArrayEquals(originalBytes, original.readBytes())
        } finally {
            if (attached) ui.runOnUiThread { vm.notes.delete(id) }
            else exportedUri()?.let { resolver.delete(it, null, null) }
            original.delete()
        }
    }

    private fun assertEdited(image: Bitmap, pixels: IntArray) {
        try {
            assertTrue(image.width == 800 && image.height == 600)
            val totalChange = (100 until 160).sumOf { x ->
                val saved = android.graphics.Color.red(image.getPixel(x, 100))
                val original = android.graphics.Color.red(pixels[100 * 800 + x])
                kotlin.math.abs(saved - original)
            }
            assertTrue("Expected Sharpen and Clarity to change the saved pixels", totalChange > 60 * 3)
        } finally {
            image.recycle()
        }
    }
}

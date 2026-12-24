package com.chethan616.clearpdf.ui

import android.content.ContentUris
import android.graphics.Bitmap
import android.net.Uri
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.lifecycle.SavedStateHandle
import com.chethan616.clearpdf.R
import com.chethan616.clearpdf.ui.glass.ProvideGlassHaptics
import com.chethan616.clearpdf.ui.notes.PhotoEditScreen
import com.chethan616.clearpdf.ui.theme.ClearTheme
import java.io.File
import java.io.IOException
import java.util.UUID
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class PhotoSaveRetryTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun clean() = retryExport(clean = true)
    @Test fun liquidGlass() = retryExport(clean = false)

    private fun retryExport(clean: Boolean) {
        val activity = ui.activity
        val source = File(activity.cacheDir, "retry-${UUID.randomUUID()}.png")
        val pixels = IntArray(480 * 320) { i ->
            val shade = if ((i % 480 / 5 + i / 480 / 20) % 2 == 0) 100 else 155
            android.graphics.Color.rgb(shade, shade, shade)
        }
        val bitmap = Bitmap.createBitmap(pixels, 480, 320, Bitmap.Config.ARGB_8888)
        source.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        bitmap.recycle()
        val original = source.readBytes()
        val image = OpenedImage(Uri.fromFile(source), source, fromOtherApp = false)
        val vm = ui.runOnUiThread { AppViewModel(activity.application, SavedStateHandle()) }
        val open = mutableStateOf(true)
        var attempts = 0
        var failedOutput: File? = null
        var firstBytes: ByteArray? = null
        val resolver = activity.contentResolver
        val downloads = MediaStore.Downloads.EXTERNAL_CONTENT_URI
        val name = "${source.nameWithoutExtension} edited.jpg"
        fun savedUri(): Uri? {
            val id = MediaStore.MediaColumns._ID
            return resolver.query(downloads, arrayOf(id), "${MediaStore.MediaColumns.DISPLAY_NAME} = ?", arrayOf(name), null)?.use {
                if (it.moveToFirst()) ContentUris.withAppendedId(downloads, it.getLong(0)) else null
            }
        }

        ui.setContent {
            ClearTheme(vm.theme, clean) {
                PdfcraftTheme(vm.theme) {
                    ProvideGlassHaptics {
                        if (open.value) {
                            PhotoEditScreen(vm, image, save = { output ->
                                attempts++
                                if (attempts == 1) {
                                    failedOutput = output
                                    firstBytes = output.readBytes()
                                    throw IOException("Forced download failure")
                                }
                                assertArrayEquals(firstBytes, output.readBytes())
                                vm.saveEditedImage(image, output)
                            }) { open.value = false }
                        }
                    }
                }
            }
        }

        try {
            val adjustments = ui.onNode(hasScrollToNodeAction())
            val slider = ui.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress))
            fun select(setting: Int) {
                val tab = hasText(activity.getString(setting)) and hasClickAction()
                adjustments.performScrollToNode(tab)
                ui.onNode(tab).performClick()
            }
            val clarity = 55f
            val sharpen = 70f
            select(R.string.photo_clarity)
            slider.performSemanticsAction(SemanticsActions.SetProgress) { it(clarity) }
            select(R.string.photo_sharpen)
            slider.performSemanticsAction(SemanticsActions.SetProgress) { it(sharpen) }

            val done = ui.onNodeWithContentDescription(activity.getString(R.string.common_done))
            done.performClick()
            var error: Message? = null
            ui.waitUntil(20_000) {
                error = vm.messages.tryReceive().getOrNull()
                error != null
            }
            assertEquals(activity.getString(R.string.photo_not_saved), error?.text)
            done.assertIsDisplayed()
            ui.runOnIdle {
                assertTrue(open.value)
                assertFalse(checkNotNull(failedOutput).exists())
            }
            assertEquals(sharpen, slider.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current, 0.01f)
            select(R.string.photo_clarity)
            assertEquals(clarity, slider.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current, 0.01f)

            done.performClick()
            ui.waitUntil(20_000) { !open.value }
            assertEquals(2, ui.runOnIdle { attempts })
            val saved = checkNotNull(savedUri())
            resolver.openInputStream(saved)!!.use { assertArrayEquals(firstBytes, it.readBytes()) }
            assertArrayEquals(original, source.readBytes())
        } finally {
            savedUri()?.let { resolver.delete(it, null, null) }
            source.delete()
        }
    }
}

package com.chethan616.clearpdf.ui

import android.graphics.pdf.PdfDocument
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.SavedStateHandle
import com.chethan616.clearpdf.R
import com.chethan616.clearpdf.ui.viewer.QuickToolbarPrefs
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class ReaderDockVisibilityTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun clean() = exerciseDock(clean = true)
    @Test fun liquidGlass() = exerciseDock(clean = false)

    private fun exerciseDock(clean: Boolean) {
        val activity = ui.activity
        val file = File.createTempFile("dock", ".pdf", activity.cacheDir)
        try {
            val pdf = PdfDocument()
            try {
                pdf.finishPage(pdf.startPage(PdfDocument.PageInfo.Builder(400, 600, 1).create()))
                file.outputStream().use(pdf::writeTo)
            } finally {
                pdf.close()
            }
            val vm = ui.runOnUiThread {
                AppViewModel(activity.application, SavedStateHandle()).apply {
                    finishOnboarding()
                    updateCleanAppearance(clean)
                    updateToolbarLabels(true)
                    settingsOpen = true
                }
            }
            val original = vm.quickToolbar.bar
            ui.setContent { ClearApp(vm, {}, {}) }
            fun change(save: Boolean) {
                ui.onNodeWithText(activity.getString(R.string.settings_customize_dock)).performScrollTo().performClick()
                ui.onNodeWithContentDescription(activity.getString(R.string.reader_show_dock)).performClick()
                ui.onNodeWithContentDescription(activity.getString(if (save) R.string.toolbar_save else R.string.common_cancel)).performClick()
            }
            change(save = false)
            assertEquals(true, QuickToolbarPrefs(activity).readerDockVisible)
            for (visible in listOf(false, true)) {
                change(save = true)
                assertEquals(visible, QuickToolbarPrefs(activity).readerDockVisible)
                assertEquals(original, QuickToolbarPrefs(activity).bar)
                ui.runOnIdle {
                    vm.settingsOpen = false
                    vm.open(Uri.fromFile(file))
                }
                ui.waitUntil(30_000) { vm.document?.viewer?.viewW?.let { it > 0f } == true }
                val more = activity.getString(R.string.common_tool_more)
                val dock = if (clean) ui.onNodeWithText(more) else ui.onNodeWithContentDescription(more)
                if (visible) dock.assertIsDisplayed() else dock.assertDoesNotExist()
                ui.runOnIdle {
                    vm.closeDocument()
                    vm.settingsOpen = true
                }
            }
        } finally {
            file.delete()
        }
    }
}

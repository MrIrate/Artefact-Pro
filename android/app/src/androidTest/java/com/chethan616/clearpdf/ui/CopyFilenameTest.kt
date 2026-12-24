package com.chethan616.clearpdf.ui

import android.content.ClipboardManager
import android.graphics.pdf.PdfDocument
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.SavedStateHandle
import com.chethan616.clearpdf.R
import com.chethan616.clearpdf.ui.home.HomeTab
import java.io.File
import org.junit.Rule
import org.junit.Test

class CopyFilenameTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun clean() = copiesFromFiles(clean = true)
    @Test fun liquidGlass() = copiesFromFiles(clean = false)

    private fun copiesFromFiles(clean: Boolean) {
        val activity = ui.activity
        val filename = "Week 4 – Éléments.pdf"
        val file = File(activity.cacheDir, filename)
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
                closeWhatsNew()
                updateCleanAppearance(clean)
                open(Uri.fromFile(file))
            }
        }
        ui.setContent { ClearApp(vm, {}, {}) }
        try {
            ui.waitUntil(30_000) { vm.document?.name == filename && !vm.opening }
            ui.runOnIdle {
                vm.closeDocument()
                vm.homeTab = HomeTab.Files
                vm.filesShowRecent = true
            }
            ui.waitUntil(15_000) { vm.document == null }
            ui.onNodeWithContentDescription(activity.getString(R.string.home_more_options_for, filename)).performClick()
            ui.onNodeWithText(activity.getString(R.string.common_rename)).assertIsDisplayed()
            val clipboard = activity.getSystemService(ClipboardManager::class.java)
            ui.runOnIdle { clipboard.clearPrimaryClip() }
            ui.onNodeWithText(activity.getString(R.string.home_copy_filename)).performClick()
            ui.waitUntil(5_000) {
                ui.runOnUiThread { clipboard.primaryClip?.getItemAt(0)?.text?.toString() == filename }
            }
        } finally {
            file.delete()
        }
    }
}

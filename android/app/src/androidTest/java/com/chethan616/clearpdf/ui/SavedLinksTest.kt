package com.chethan616.clearpdf.ui

import android.app.Activity
import android.app.Instrumentation
import android.content.ClipboardManager
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.printToString
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.SavedStateHandle
import androidx.test.platform.app.InstrumentationRegistry
import com.chethan616.clearpdf.R
import com.chethan616.clearpdf.notes.SavedLinks
import java.io.File
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class SavedLinksTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun clean() = organizeLink(clean = true)
    @Test fun liquidGlass() = organizeLink(clean = false)

    private fun organizeLink(clean: Boolean) {
        val activity = ui.activity
        val suffix = if (clean) "Clean" else "Glass"
        val name = "Lecture notes - $suffix"
        val folder = "Study - $suffix"
        val url = "https://example.org/lecture_(1)"
        val vm = ui.runOnUiThread {
            AppViewModel(activity.application, SavedStateHandle()).also {
                it.finishOnboarding()
                it.updateCleanAppearance(clean)
                it.setThemeChoice(if (clean) ThemeChoice.Light else ThemeChoice.Dark)
            }
        }

        fun text(id: Int) = activity.getString(id)
        fun click(id: Int) = ui.onNodeWithText(text(id)).performClick()
        fun visible(value: String) {
            ui.waitUntil(10_000) { ui.onAllNodes(hasText(value)).fetchSemanticsNodes().isNotEmpty() }
            ui.onNodeWithText(value).assertIsDisplayed()
        }
        fun field(index: Int, value: String) = ui.onAllNodes(hasSetTextAction())[index].performTextInput(value)
        fun menuFor(title: String) = ui.onNodeWithText(title).performTouchInput { longClick() }

        ui.setContent { ClearApp(vm, {}, {}) }
        try {
            ui.onNodeWithContentDescription(text(R.string.common_more_options)).performClick()
            click(R.string.saved_links)
            visible(text(R.string.saved_links))
            click(R.string.edit_add_link)
            field(0, url)
            field(1, name)
            click(R.string.common_save)
            visible(name)

            ui.onNodeWithContentDescription(text(R.string.folder_new)).performClick()
            field(0, folder)
            click(R.string.common_save)
            visible(folder)
            menuFor(name)
            click(R.string.folder_move)
            ui.onNode(hasText(folder) and !SemanticsMatcher.keyIsDefined(SemanticsActions.OnLongClick)).performClick()

            ui.waitUntil(10_000) {
                val data = vm.savedLinks.data
                data?.links?.any { it.title == name && it.folder == data.folders.single { f -> f.name == folder }.id } == true
            }
            ui.onNodeWithText(name).assertDoesNotExist()
            ui.onNodeWithText(folder).performClick()
            visible(name)

            val opened = AtomicReference<Intent>()
            val instrumentation = InstrumentationRegistry.getInstrumentation()
            val browser = object : Instrumentation.ActivityMonitor() {
                override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult? {
                    if (intent.action != Intent.ACTION_VIEW) return null
                    opened.set(intent)
                    return Instrumentation.ActivityResult(Activity.RESULT_CANCELED, null)
                }
            }
            instrumentation.addMonitor(browser)
            try {
                menuFor(name)
                click(R.string.web_preview)
                visible(url)
                click(R.string.web_copy)
                ui.runOnIdle {
                    val clipboard = activity.getSystemService(ClipboardManager::class.java)
                    assertEquals(url, clipboard.primaryClip?.getItemAt(0)?.text)
                    assertEquals(null, opened.get())
                }
                ui.onNodeWithText(name).performClick()
                ui.waitUntil(10_000) { opened.get() != null }
                assertEquals(url, opened.get().dataString)
            } finally {
                instrumentation.removeMonitor(browser)
            }

            val reloaded = SavedLinks(File(activity.filesDir, "saved-links.json"))
            runBlocking(Dispatchers.Main) { reloaded.load() }
            val data = checkNotNull(reloaded.data)
            assertEquals(data.folders.single { it.name == folder }.id, data.links.single { it.title == name }.folder)

            ui.onNodeWithContentDescription(text(R.string.common_back)).performSemanticsAction(SemanticsActions.OnClick)
            ui.waitUntil(10_000) {
                ui.onAllNodes(hasContentDescription(text(R.string.folder_new))).fetchSemanticsNodes().isNotEmpty()
            }
            visible(folder)
            menuFor(folder)
            click(R.string.folder_delete)
            click(R.string.common_delete)
            visible(name)
            ui.runOnIdle { assertEquals(null, vm.savedLinks.data?.links?.single { it.title == name }?.folder) }
        } catch (error: Throwable) {
            throw AssertionError(ui.onRoot().printToString(), error)
        } finally {
            runBlocking(Dispatchers.Main) {
                vm.savedLinks.update { data ->
                    data.copy(links = data.links.filterNot { it.title == name }, folders = data.folders.filterNot { it.name == folder })
                }
            }
        }
    }
}

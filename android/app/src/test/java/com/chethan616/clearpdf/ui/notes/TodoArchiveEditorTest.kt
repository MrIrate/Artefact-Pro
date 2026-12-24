package com.chethan616.clearpdf.ui.notes

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.SavedStateHandle
import com.chethan616.clearpdf.ArtefactApplication
import com.chethan616.clearpdf.R
import com.chethan616.clearpdf.notes.NoteKind
import com.chethan616.clearpdf.notes.checkItem
import com.chethan616.clearpdf.ui.AppViewModel
import com.chethan616.clearpdf.ui.ThemeChoice
import com.chethan616.clearpdf.ui.glass.GlassToast
import com.chethan616.clearpdf.ui.theme.ClearTheme
import kotlinx.coroutines.flow.receiveAsFlow
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp")
class TodoArchiveEditorTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun clean() = archiveAndUndo(clean = true)
    @Test fun liquidGlass() = archiveAndUndo(clean = false)

    private fun archiveAndUndo(clean: Boolean) {
        val app = RuntimeEnvironment.getApplication() as ArtefactApplication
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        val vm = AppViewModel(app, SavedStateHandle())
        compose.waitUntil(10000) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            vm.notes.loaded
        }
        val task = checkItem("Read chapter one")
        val list = vm.notes.create(NoteKind.List, title = "Study", items = listOf(task, checkItem("Take notes")))
        val messages = vm.messages.receiveAsFlow()
        activity.setContent {
            ClearTheme(ThemeChoice.Light, cleanAppearance = clean) {
                Box {
                    NoteEditor(vm, list.id)
                    val message by messages.collectAsState(initial = null)
                    message?.let { GlassToast(it.text, it.actionLabel, { it.action?.invoke() }, Modifier.align(Alignment.BottomCenter)) }
                }
            }
        }
        compose.onNodeWithContentDescription(task.text).performClick()
        val checked = vm.notes.get(list.id)!!.items
        assertNotNull(checked.first().completedAt)
        compose.onNodeWithContentDescription(app.getString(R.string.notes_clear_done)).performClick()
        val header = compose.onNodeWithText(app.getString(R.string.notes_archive_count, 1))
        compose.onNodeWithText(task.text).assertDoesNotExist()
        header.performClick()
        compose.onNodeWithText(task.text).assertExists()
        val timestamp = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT)
            .format(java.util.Date(checked.first().completedAt!!))
        compose.onNodeWithText(app.getString(R.string.notes_completed_at, timestamp)).assertExists()
        header.performClick()
        compose.onNodeWithText(task.text).assertDoesNotExist()
        compose.onNodeWithText(app.getString(R.string.common_undo)).performClick()
        header.assertDoesNotExist()
        compose.onNodeWithText(task.text).assertExists()
        assertEquals(checked, vm.notes.get(list.id)?.items)
    }
}

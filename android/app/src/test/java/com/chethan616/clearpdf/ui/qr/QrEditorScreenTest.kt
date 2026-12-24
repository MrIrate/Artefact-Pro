package com.chethan616.clearpdf.ui.qr

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.lifecycle.SavedStateHandle
import com.chethan616.clearpdf.ui.AppViewModel
import com.chethan616.clearpdf.ui.ThemeChoice
import com.chethan616.clearpdf.ui.glass.*
import com.chethan616.clearpdf.ui.theme.ClearTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "en-w411dp-h891dp-xhdpi")
class QrEditorScreenTest {
    @get:Rule val ui = createEmptyComposeRule()
    @Test fun clean() = createAndTest(true)
    @Test fun liquidGlass() = createAndTest(false)

    private fun createAndTest(clean: Boolean) {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        val vm = AppViewModel(activity.application, SavedStateHandle())
        activity.setContent {
            ClearTheme(if (clean) ThemeChoice.Dark else ThemeChoice.Light, cleanAppearance = clean) {
                GlassStage(wallpaper = { Aurora(AuroraMoods.Note) }, screens = { CodeToolkit(vm) }, chrome = {})
            }
        }
        ui.onNodeWithText("Link").performScrollTo().performClick()
        ui.onNode(hasSetTextAction()).performTextInput("https://example.org/notes")
        ui.onNodeWithText("Create QR code").performScrollTo().performClick()
        ui.waitUntil(15000) { ui.onAllNodesWithContentDescription("QR code preview").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("Test scan").performScrollTo().performClick()
        ui.waitUntil(15000) { ui.onAllNodesWithText("Reads correctly").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("Save PNG").assertExists()
        ui.onNodeWithText("Save printable PDF").assertExists()
    }
}

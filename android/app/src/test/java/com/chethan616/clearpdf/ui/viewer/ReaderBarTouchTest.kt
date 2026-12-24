package com.chethan616.clearpdf.ui.viewer

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import com.chethan616.clearpdf.ui.ThemeChoice
import com.chethan616.clearpdf.ui.theme.ClearTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp")
class ReaderBarTouchTest {
    @get:Rule val ui = createEmptyComposeRule()
    @Test fun clean() = tapHiddenTitle(true)
    @Test fun liquidGlass() = tapHiddenTitle(false)

    private fun tapHiddenTitle(clean: Boolean) {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        val controller = ViewerController()
        var scrolled = 0f
        var titleTaps = 0
        var pageTaps = 0
        activity.setContent {
            ClearTheme(ThemeChoice.Light, cleanAppearance = clean) {
                Box {
                    Box(Modifier.fillMaxSize()
                        .draggable(rememberDraggableState { scrolled += it }, Orientation.Vertical)
                        .clickable { pageTaps++ })

                    GlassBars(controller.barsVisible, fromTop = true) {
                        ViewerTopBar("Example.pdf", null, null, false, false, false, false,
                            {}, {}, {}, { titleTaps++ }, null, {}, {}, tabCount = 1, onTabs = null)
                    }
                }
            }
        }
        val position = ui.onNodeWithText("Example.pdf").fetchSemanticsNode().boundsInRoot.center
        fun tap() = ui.onRoot().performTouchInput { click(position) }
        tap()
        assertEquals(1, titleTaps)
        ui.mainClock.autoAdvance = false
        ui.runOnIdle { controller.toggleBars() }
        ui.mainClock.advanceTimeByFrame()
        ui.mainClock.advanceTimeBy(200)
        tap()
        ui.mainClock.advanceTimeBy(1000)
        tap()
        assertEquals(1, titleTaps)
        assertEquals(2, pageTaps)
        ui.onNodeWithText("Example.pdf").assertDoesNotExist()
        ui.onRoot().performTouchInput { swipe(position, position + Offset(0f, 150f)) }
        assertTrue(scrolled > 0f)
        ui.mainClock.autoAdvance = true
        ui.runOnIdle { controller.toggleBars() }
        tap()
        assertEquals(2, titleTaps)
    }
}

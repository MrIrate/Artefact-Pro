package com.chethan616.clearpdf.ui.sheets

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import com.chethan616.clearpdf.core.*
import com.chethan616.clearpdf.engine.Engine
import com.chethan616.clearpdf.ui.PdfcraftTheme
import com.chethan616.clearpdf.ui.theme.ClearTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h700dp-mdpi", application = android.app.Application::class)
class SheetResizeTest {
    @get:Rule val ui = createEmptyComposeRule()

    @Test fun hiddenAndScrolledDividersDoNotCoverFrozenHeaders() {
        val edges = floatArrayOf(0f, 20f, 20f, 40f, 80f)
        fun hit(x: Float) = dividerAt(true, x, edges, 1, -50f, 2f, 5f)?.index
        assertEquals(0, hit(40f))
        assertEquals(null, hit(30f))
        assertEquals(3, hit(110f))
    }

    @Test fun headerDragsResizeWhileBodyAndCrossAxisDragsScroll() {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        val session = object : MobileSession(NoHandle) {
            override fun sheetCells(doc: ULong, sheet: UInt, row0: UInt, rows: UInt, col0: UInt, cols: UInt): List<CellView> = emptyList()
        }
        val engine = Engine::class.java.getDeclaredConstructor(MobileSession::class.java).apply { isAccessible = true }.newInstance(session)
        val grid = SheetGridState(engine, 1u)
        val info = SheetInfo("Sheet1", 100u, 20u, 0u, 0u, true, false, null)
        grid.layout = SheetLayout(info, FloatArray(21) { it * 80f }, FloatArray(101) { it * 32f }, emptyList())
        val edits = mutableListOf<Triple<Boolean, Int, Float>>()
        activity.setContent { ClearTheme(com.chethan616.clearpdf.ui.ThemeChoice.Light) { PdfcraftTheme { SheetGrid(grid, onResize = { col, index, extent -> edits += Triple(col, index, extent) }) } } }
        fun drag(x: Float, y: Float, dx: Float, dy: Float) {
            ui.onRoot().performTouchInput { swipe(Offset(x, y), Offset(x + dx, y + dy), 250) }
            ui.waitForIdle()
        }
        drag(116f, 10f, 48f, 0f)
        drag(12f, 84f, 0f, 24f)
        assertEquals(listOf(Triple(true, 0, 128f), Triple(false, 1, 56f)), edits)
        assertEquals(Offset.Zero, grid.pan)
        drag(240f, 250f, -100f, -100f)
        assertTrue(grid.pan.x < 0 && grid.pan.y < 0)
        ui.runOnIdle { grid.pan = Offset.Zero }
        drag(34f, 84f, -32f, 0f)
        assertTrue(grid.pan.x < 0)
        assertEquals(2, edits.size)
    }
}

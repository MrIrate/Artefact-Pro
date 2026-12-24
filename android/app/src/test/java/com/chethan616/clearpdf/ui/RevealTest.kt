package com.chethan616.clearpdf.ui

import com.chethan616.clearpdf.ui.viewer.REVEAL_GAP
import com.chethan616.clearpdf.ui.viewer.revealScroll
import org.junit.Assert.assertEquals
import org.junit.Test

/** Bringing a box typed in low on the page above the keyboard and the bar (#197). */
class RevealTest {

    private val viewH = 2000f

    @Test
    fun aBoxAlreadyClearDoesNotMoveThePage() {
        assertEquals(0f, revealScroll(bottom = 900f, viewH = viewH, ime = 600f, bar = 120f, room = 5000f), 0.01f)
    }

    @Test
    fun aBoxUnderTheKeyboardScrollsTheLeastThatClearsIt() {
        // clear line: 2000 - 600 - 120 - 10
        val clear = viewH - 600f - 120f - REVEAL_GAP
        assertEquals(150f, revealScroll(bottom = clear + 150f, viewH = viewH, ime = 600f, bar = 120f, room = 5000f), 0.01f)
    }

    @Test
    fun thePageMovesNoFurtherThanThereIsPage() {
        assertEquals(80f, revealScroll(bottom = 1900f, viewH = viewH, ime = 600f, bar = 120f, room = 80f), 0.01f)
    }

    @Test
    fun aKeyboardTallerThanTheScreenLeavesThePageAlone() {
        assertEquals(0f, revealScroll(bottom = 1900f, viewH = viewH, ime = 1800f, bar = 300f, room = 5000f), 0.01f)
    }

    @Test
    fun noKeyboardNoBarIsJustTheGap() {
        val dy = revealScroll(bottom = viewH, viewH = viewH, ime = 0f, bar = 0f, room = 5000f)
        assertEquals(REVEAL_GAP, dy, 0.01f)
    }
}

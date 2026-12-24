package com.chethan616.clearpdf.ui.viewer

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DrawInkHistoryTest {
    @Test
    fun oneUndoRestoresDraftAndSavedInkAndRedoReappliesBoth() {
        val history = DrawInkHistory<String>()
        val draft = mutableListOf("new stroke")
        var savedInkPresent = true
        history.recordAdded("new stroke")

        val before = draft.toList()
        val after = emptyList<String>()
        draft.clear()
        savedInkPresent = false
        history.recordErase(before, after, documentEdit = true)

        history.undo(draft) { savedInkPresent = true }
        assertEquals(listOf("new stroke"), draft)
        assertTrue(savedInkPresent)
        assertTrue(history.canUndo)
        assertTrue(history.canRedo)

        history.redo(draft) { savedInkPresent = false }
        assertTrue(draft.isEmpty())
        assertFalse(savedInkPresent)
        assertTrue(history.canUndo)
        assertFalse(history.canRedo)
    }

    @Test
    fun eraseWithoutChangesDoesNotCreateAnUndoStep() {
        val stroke = InkStroke(page = 0, color = Color.Red, opacity = 1f, width = 2f)
        stroke.points.addAll(listOf(Offset(10f, 10f), Offset(40f, 10f)))
        val before = listOf(stroke)
        val after = eraseDraftInk(before, page = 0, path = listOf(Offset(100f, 100f), Offset(120f, 120f)), radius = 8f)
        assertEquals(before, after)

        val history = DrawInkHistory<InkStroke>()
        history.recordAdded(stroke)
        history.recordErase(before, after, documentEdit = false)
        assertTrue(history.canUndo)
        val current = before.toMutableList()
        history.undo(current) {}
        assertTrue(current.isEmpty())
        assertFalse(history.canUndo)
    }
}

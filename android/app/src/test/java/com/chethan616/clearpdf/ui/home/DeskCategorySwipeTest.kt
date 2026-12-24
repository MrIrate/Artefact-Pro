package com.chethan616.clearpdf.ui.home

import androidx.compose.ui.unit.LayoutDirection
import org.junit.Assert.assertEquals
import org.junit.Test

class DeskCategorySwipeTest {
    private val chips = listOf(DeskFilter.All, DeskFilter.Pdfs, DeskFilter.Todo)

    @Test fun swipesUseVisibleChipOrderAndStopAtEitherEnd() {
        assertEquals(DeskFilter.Pdfs, deskCategoryAfterSwipe(chips, DeskFilter.All, -90f, LayoutDirection.Ltr))
        assertEquals(DeskFilter.All, deskCategoryAfterSwipe(chips, DeskFilter.Pdfs, 90f, LayoutDirection.Ltr))
        assertEquals(DeskFilter.All, deskCategoryAfterSwipe(chips, DeskFilter.All, 90f, LayoutDirection.Ltr))
        assertEquals(DeskFilter.Todo, deskCategoryAfterSwipe(chips, DeskFilter.Todo, -90f, LayoutDirection.Ltr))
    }

    @Test fun swipesReverseInRightToLeftLayouts() {
        assertEquals(DeskFilter.Pdfs, deskCategoryAfterSwipe(chips, DeskFilter.All, 90f, LayoutDirection.Rtl))
        assertEquals(DeskFilter.All, deskCategoryAfterSwipe(chips, DeskFilter.Pdfs, -90f, LayoutDirection.Rtl))
    }
}

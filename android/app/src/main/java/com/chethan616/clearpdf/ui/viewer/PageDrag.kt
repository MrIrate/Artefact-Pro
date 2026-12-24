package com.chethan616.clearpdf.ui.viewer

import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex

/**
 * A page being carried across the Organize grid: which one, where the finger holds it and is, and the
 * order the pages take as it passes over them — as the desk's cards do on Home ([DeskDrag]).
 *
 * While [live] is set the grid shows that order, so the pages make room under the finger and the drop
 * slot is a real gap rather than a highlight. Let go and the order is the move to make.
 */
@Stable
class PageDragState {
    /** The page being carried, null when none is. */
    var id by mutableStateOf<Long?>(null)
        private set

    /** The page order while a page is carried (null otherwise): the grid shows this. */
    var live by mutableStateOf<List<Long>?>(null)
        private set

    /** Where the finger is, in the grid's coordinates. */
    var pointer by mutableStateOf(Offset.Zero)
        internal set

    /** Where on the card the finger took hold of it. */
    var grab = Offset.Zero
        private set

    /** The page last traded places with, so a pair never flips back and forth under one finger. */
    var lastOver by mutableStateOf<Long?>(null)
        internal set

    internal fun start(page: Long, at: Offset, finger: Offset, order: List<Long>) {
        id = page
        grab = at
        pointer = finger
        live = order
        lastOver = null
    }

    /** The carried page takes [over]'s place, the pages between moving one along. */
    internal fun moveTo(over: Long) {
        val page = id ?: return
        val order = live?.toMutableList() ?: return
        val from = order.indexOf(page)
        val to = order.indexOf(over)
        if (from < 0 || to < 0 || from == to) return
        order.removeAt(from)
        order.add(to, page)
        live = order
        lastOver = over
    }

    internal fun end(): List<Long>? {
        val order = live
        id = null
        live = null
        lastOver = null
        return order
    }
}

/**
 * The carried page: above the others, a touch larger with its shadow, under the finger where it took
 * hold of it — Home's `carried`, for the pages' grid.
 */
fun Modifier.carriedPage(drag: PageDragState, page: Long, grid: LazyGridState): Modifier =
    if (drag.id != page) this else this.zIndex(1f).graphicsLayer {
        val info = grid.layoutInfo.visibleItemsInfo.firstOrNull { it.key == page }
        if (info != null) {
            translationX = drag.pointer.x - drag.grab.x - info.offset.x
            translationY = drag.pointer.y - drag.grab.y - info.offset.y
        }
        scaleX = 1.04f
        scaleY = 1.04f
        shadowElevation = 16.dp.toPx()
        shape = RoundedCornerShape(20.dp)
        clip = false
    }

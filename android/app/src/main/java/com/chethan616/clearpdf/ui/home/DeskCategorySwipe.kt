package com.chethan616.clearpdf.ui.home

import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

/** A horizontal swipe over the desk changes one visible category; child gestures take priority. */
internal fun Modifier.deskCategorySwipe(onSwipe: (Float) -> Unit): Modifier = pointerInput(Unit) {
    var distance = 0f
    detectHorizontalDragGestures(
        onDragStart = { distance = 0f },
        onDragEnd = { if (kotlin.math.abs(distance) >= 64.dp.toPx()) onSwipe(distance) },
        onHorizontalDrag = { _, dx -> distance += dx },
    )
}

/** Move one category in reading order without wrapping around. */
internal fun deskCategoryAfterSwipe(chips: List<DeskFilter>, current: DeskFilter, dx: Float, direction: LayoutDirection): DeskFilter {
    val index = chips.indexOf(current)
    if (index < 0 || dx == 0f) return current
    val next = (dx < 0f) == (direction == LayoutDirection.Ltr)
    return chips.getOrNull(index + if (next) 1 else -1) ?: current
}

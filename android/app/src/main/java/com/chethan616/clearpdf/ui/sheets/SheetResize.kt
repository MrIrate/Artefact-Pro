package com.chethan616.clearpdf.ui.sheets

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import kotlin.math.abs

internal data class HeaderDivider(val column: Boolean, val index: Int, val edge: Float, val extent: Float) {
    fun delta(offset: Offset) = if (column) offset.x else offset.y
    fun extentAfter(distance: Float, scale: Float) =
        (extent + distance / scale).coerceIn(4f, if (column) 1350f else 409.5f)
}

/** Edges are in points; hit-test visible header dividers in screen pixels, including frozen panes. */
internal fun dividerAt(column: Boolean, position: Float, edges: FloatArray, frozen: Int, pan: Float, scale: Float, reach: Float): HeaderDivider? {
    var best: HeaderDivider? = null
    var distance = reach
    val seam = edges[frozen] * scale
    for (i in 1 until edges.size) {
        if (edges[i] == edges[i - 1]) continue
        val edge = edges[i] * scale + if (i <= frozen) 0f else pan
        if (edge <= 0f || (i > frozen && edge <= seam)) continue
        if (edge > position + reach && i >= frozen) break
        val d = abs(edge - position)
        if (d <= distance) {
            best = HeaderDivider(column, i - 1, edge, edges[i] - edges[i - 1])
            distance = d
        }
    }
    return best
}

internal fun Modifier.resizeHeaders(
    key: Any, target: (Offset) -> HeaderDivider?, scale: () -> Float,
    guide: (HeaderDivider?, Float) -> Unit, commit: (HeaderDivider, Float) -> Unit,
): Modifier = pointerInput(key) {
    awaitEachGesture {
        val down = awaitFirstDown(pass = PointerEventPass.Initial)
        val divider = target(down.position) ?: return@awaitEachGesture
        val k = scale()
        var resizing = false
        try {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val touch = event.changes.singleOrNull() ?: break
                if (touch.id != down.id || touch.isConsumed) break
                val move = touch.position - down.position
                val delta = divider.delta(move)
                if (!resizing && move.getDistance() > viewConfiguration.touchSlop) {
                    val cross = if (divider.column) move.y else move.x
                    if (abs(delta) <= abs(cross)) break
                    resizing = true
                }
                if (resizing) {
                    touch.consume()
                    val extent = divider.extentAfter(delta, k)
                    guide(divider, (extent - divider.extent) * k)
                    if (!touch.pressed && extent != divider.extent) commit(divider, extent)
                }
                if (!touch.pressed) break
            }
        } finally {
            if (resizing) guide(null, 0f)
        }
    }
}

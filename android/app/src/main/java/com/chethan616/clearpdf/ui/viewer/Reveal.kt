package com.chethan616.clearpdf.ui.viewer

/** The gap kept between a box being typed in and the tool bar above it, in pixels. */
const val REVEAL_GAP = 10f

/**
 * How far to scroll (screen pixels, further into the document) so that a box ending at [bottom]
 * clears the keyboard ([ime] high) and the tool bar ([bar] high), keeping [REVEAL_GAP] between them.
 *
 * The page moves the least that does it, and never more than [room] pixels are left to scroll, so a
 * box near the end of a short document stays where it is rather than jerking the page to nowhere.
 * Zero when the box is already clear.
 */
fun revealScroll(bottom: Float, viewH: Float, ime: Float, bar: Float, room: Float): Float {
    if (viewH <= 0f) return 0f
    val clear = viewH - ime - bar - REVEAL_GAP
    if (clear <= 0f) return 0f
    return (bottom - clear).coerceIn(0f, room.coerceAtLeast(0f))
}

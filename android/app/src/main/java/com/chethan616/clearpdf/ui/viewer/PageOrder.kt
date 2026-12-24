package com.chethan616.clearpdf.ui.viewer

/**
 * The `to` that `page_move` takes for a page dropped on slot [to] of the grid before the move.
 *
 * The engine counts insertion positions before the moved pages are taken out: 1-based, `1..=n + 1`
 * (`automation::position`), and `organize::move_pages` removes the pages first and then splices them
 * in at that position. Dropping a page onto slot [to] is therefore insertion position `to + 1`,
 * whichever way the drag went — a forward drag included. (This replaced
 * `if (to > from) to + 2 else to + 1`, which landed every forward drag one slot too far.)
 */
fun pageMovePosition(to: Int): Int = to + 1

/**
 * Where the page at [index] sits after the page at [from] is dropped on slot [to] (both 0-based
 * indices of the grid before the move). The moved page takes the slot it was dropped on, the pages
 * it passed move one slot back towards the hole it left.
 */
fun pageIndexAfterMove(index: Int, from: Int, to: Int): Int = when {
    index == from -> to
    from < to && index in (from + 1)..to -> index - 1
    to < from && index in to until from -> index + 1
    else -> index
}

/**
 * A key for each page of the grid, kept across edits so a moved page is the same item to Compose
 * (it glides to its new place) instead of a new one (which could only jump).
 *
 * The engine's document summary has no per-page identity to key on, so the grid keeps its own: one
 * key per page, in page order, handed out when a page is first seen. Every structural change the
 * grid makes itself tells it the new order ([moved]) or which pages went ([removed]); a change of
 * page count from anywhere else (an insert, an undo) appends keys or drops the tail, which is
 * enough to keep the grid working and only costs a key on an insert's animation.
 */
class PageKeys {
    private var ids: List<Long> = emptyList()
    private var next = 0L

    /** The keys for [count] pages, in page order. */
    fun of(count: Int): List<Long> {
        if (ids.size != count) {
            ids = if (count > ids.size) ids + List(count - ids.size) { next++ } else ids.take(count)
        }
        return ids
    }

    /** The pages now in [order] (the same keys, rearranged). */
    fun moved(order: List<Long>) {
        ids = order
    }

    /** The pages at [indices] are gone. */
    fun removed(indices: Collection<Int>) {
        if (indices.isEmpty()) return
        ids = ids.filterIndexed { i, _ -> i !in indices }
    }

}

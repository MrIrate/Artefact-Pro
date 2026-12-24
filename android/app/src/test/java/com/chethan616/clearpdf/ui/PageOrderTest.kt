package com.chethan616.clearpdf.ui

import com.chethan616.clearpdf.ui.viewer.PageKeys
import com.chethan616.clearpdf.ui.viewer.pageIndexAfterMove
import com.chethan616.clearpdf.ui.viewer.pageMovePosition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Organize grid's reorder arithmetic, checked against what the engine does with `page_move`:
 * `automation::position` reads a 1-based insertion position in `1..=n + 1` and `organize::move_pages`
 * takes the moved pages out first, then splices them in at that position.
 */
class PageOrderTest {

    /** The engine's `page_move` on 0-based indices: remove [from], splice at [pageMovePosition]. */
    private fun move(order: List<String>, from: Int, to: Int): List<String> {
        val rest = order.toMutableList().also { it.removeAt(from) }
        rest.add((pageMovePosition(to) - 1).coerceIn(0, rest.size), order[from])
        return rest
    }

    /** What the eye expects of a drop: the page takes the slot it was dropped on, the rest close up. */
    private fun drop(order: List<String>, from: Int, to: Int): List<String> =
        order.toMutableList().also {
            val page = it.removeAt(from)
            it.add(to, page)
        }

    @Test
    fun everyDropLandsOnTheSlotItWasDroppedOn() {
        for (n in 1..6) {
            val order = ('A'..'Z').take(n).map { it.toString() }
            for (from in 0 until n) for (to in 0 until n) {
                if (from == to) continue
                assertEquals(
                    "drop $from on $to of ${order.joinToString("")}",
                    drop(order, from, to),
                    move(order, from, to),
                )
            }
        }
    }

    /** A B C D, the drags the report worked through. */
    @Test
    fun theReportsTableNowGoesWhereItWasPut() {
        val abcd = listOf("A", "B", "C", "D")
        assertEquals(listOf("B", "A", "C", "D"), move(abcd, 0, 1))
        assertEquals(listOf("B", "C", "A", "D"), move(abcd, 0, 2))
        assertEquals(listOf("A", "C", "D", "B"), move(abcd, 1, 3))
        assertEquals(listOf("A", "D", "B", "C"), move(abcd, 3, 1))
    }

    @Test
    fun thePageFollowsItsSlot() {
        for (n in 1..6) {
            val order = ('A'..'Z').take(n).map { it.toString() }
            for (from in 0 until n) for (to in 0 until n) {
                if (from == to) continue
                val moved = move(order, from, to)
                for (i in 0 until n) {
                    assertEquals(
                        "page $i of ${order.joinToString("")} after $from -> $to",
                        moved.indexOf(order[i]),
                        pageIndexAfterMove(i, from, to),
                    )
                }
            }
        }
    }

    @Test
    fun keysFollowThePagesTheyWereGivenTo() {
        val keys = PageKeys()
        val ids = keys.of(4)
        assertEquals(4, ids.toSet().size)

        keys.moved(listOf(ids[2], ids[0], ids[1], ids[3]))
        assertEquals(listOf(ids[2], ids[0], ids[1], ids[3]), keys.of(4))

        keys.removed(listOf(1))
        assertEquals(listOf(ids[2], ids[1], ids[3]), keys.of(3))

        // a page count no one told it about: the grid still has one key per page
        val grown = keys.of(5)
        assertEquals(5, grown.size)
        assertEquals(grown.toSet().size, grown.size)
        assertTrue(grown.take(3).containsAll(listOf(ids[2], ids[1], ids[3])))
    }
}

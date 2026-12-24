package com.chethan616.clearpdf.ui.notes

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import org.junit.Assert.assertEquals
import org.junit.Test

class NoteListContinuationTest {
    private fun enter(source: String, cursor: Int = source.length): TextFieldValue {
        val before = TextFieldValue(source, TextRange(cursor))
        val after = TextFieldValue(source.substring(0, cursor) + "\n" + source.substring(cursor), TextRange(cursor + 1))
        return continueNoteList(before, after)
    }

    @Test fun continuesBulletsNumbersAndUncheckedTasks() {
        for ((source, expected) in listOf(
            "  + apples" to "  + apples\n  + ",
            "09) apples" to "09) apples\n10) ",
            "- [X] done" to "- [X] done\n- [ ] ",
        )) {
            assertEquals(TextFieldValue(expected, TextRange(expected.length)), enter(source))
        }
    }

    @Test fun enterOnTheNewEmptyItemEndsTheList() {
        val first = enter("- one")
        val end = enter(first.text)
        assertEquals(TextFieldValue("- one\n", TextRange(6)), end)
        assertEquals(TextFieldValue("", TextRange.Zero), enter("  - [ ] "))
    }

    @Test fun ordinaryEditsAndFencedCodeAreLeftAlone() {
        assertEquals("plain\n", enter("plain").text)
        assertEquals("- o\nne", enter("- one", 3).text)
        assertEquals("~~~text\n- example\n", enter("~~~text\n- example").text)
        assertEquals("```\n- example\n```\n- item\n- ", enter("```\n- example\n```\n- item").text)
        val paste = TextFieldValue("- one\n- two", TextRange(11))
        assertEquals(paste, continueNoteList(TextFieldValue("- one", TextRange(5)), paste))
    }
}

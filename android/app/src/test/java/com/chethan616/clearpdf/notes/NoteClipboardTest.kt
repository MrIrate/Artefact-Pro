package com.chethan616.clearpdf.notes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NoteClipboardTest {
    @Test fun copiesTitleAndOriginalMarkdown() {
        val note = Note("test", NoteKind.Text, title = "Ideas", body = "**Keep** this")
        assertEquals("Ideas\n\n**Keep** this", note.clipboardText(locked = false))
        assertEquals("**Keep** this", note.copy(title = "").clipboardText(locked = false))
    }

    @Test fun doesNotOfferClipboardTextForLockedBlankOrNonTextNotes() {
        val note = Note("test", NoteKind.Text, body = "Personal")
        assertNull(note.clipboardText(locked = true))
        assertNull(note.copy(body = " ").clipboardText(locked = false))
        assertNull(note.copy(kind = NoteKind.List).clipboardText(locked = false))
    }
}

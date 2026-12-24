package com.chethan616.clearpdf.ui.notes

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class MarkdownSaveTest {
    @get:Rule
    val dir = TemporaryFolder()

    private val ticked = "﻿# Plan\r\n\r\n- [x] Read chapter 3\r\n- [ ] Past paper ✓\r\n"

    private fun note(text: String = "# Plan\r\n\r\n- [ ] Read chapter 3\r\n- [ ] Past paper ✓\r\n"): File =
        dir.newFile("plan.md").apply { writeText(text, Charsets.UTF_8) }

    @Test
    fun aWritableNoteReachesTheOriginalByteForByte() {
        val copy = note()
        val original = dir.newFile("original.md")
        val saved = MarkdownSave.save(copy, ticked, writable = true) { it.copyTo(original, overwrite = true) }
        assertTrue(saved)
        assertArrayEquals(ticked.toByteArray(Charsets.UTF_8), original.readBytes())
        assertArrayEquals(ticked.toByteArray(Charsets.UTF_8), copy.readBytes())
    }

    @Test
    fun aReadOnlyNoteKeepsTheChangeInItsWorkingCopy() {
        val copy = note()
        var asked = false
        val saved = MarkdownSave.save(copy, ticked, writable = false) { asked = true }
        assertFalse(saved)
        assertFalse(asked)
        assertEquals(ticked, copy.readText(Charsets.UTF_8))
    }

    @Test
    fun aFailedWriteBackSaysSoAndKeepsTheWorkingCopy() {
        val copy = note()
        val saved = MarkdownSave.save(copy, ticked, writable = true) { error("read-only file system") }
        assertFalse(saved)
        assertEquals(ticked, copy.readText(Charsets.UTF_8))
    }

    @Test
    fun noScratchFilesAreLeftBehind() {
        val copy = note()
        repeat(3) { MarkdownSave.writeWhole(copy, "take $it\n") }
        assertEquals("take 2\n", copy.readText())
        assertEquals(listOf("plan.md"), dir.root.list()!!.sorted())
    }
}

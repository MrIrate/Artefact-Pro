package com.chethan616.clearpdf.ui.home

import com.chethan616.clearpdf.notes.Folder
import com.chethan616.clearpdf.notes.FolderFile
import com.chethan616.clearpdf.notes.Note
import com.chethan616.clearpdf.notes.NoteKind
import org.junit.Assert.assertEquals
import org.junit.Test

class FolderShelfTest {
    private val study = Folder("study", "Study", files = listOf(FolderFile("doc", "Timetable.pdf")))
    private val work = Folder("work", "Work")
    private val folders = listOf(work, study)
    private val notes = listOf(Note("lecture", NoteKind.Text, folder = study.id), Note("loose", NoteKind.List))
    private val recents = listOf(FileRow("recent", "Essay.pdf", null, "", 0, 0, false) {})

    @Test fun shelfShowsOnlyFoldersIncludingEmptyOnes() {
        val expected = listOf(DeskItem.Folder(work, 0), DeskItem.Folder(study, 2))
        assertEquals(expected, deskItems(DeskFilter.Folders, notes, recents, folders))
        assertEquals(expected, deskItems(DeskFilter.All, notes, recents, folders).filterIsInstance<DeskItem.Folder>())
    }

    @Test fun shelfIsEmptyWhenThereAreOnlyLooseItems() {
        assertEquals(emptyList<DeskItem>(), deskItems(DeskFilter.Folders, notes, recents))
    }

    @Test fun movingANoteUpdatesBothCounts() {
        val moved = listOf(notes.first().copy(folder = work.id), notes.last())
        val expected = listOf(DeskItem.Folder(work, 1), DeskItem.Folder(study, 1))
        assertEquals(expected, deskItems(DeskFilter.Folders, moved, recents, folders))
    }
}

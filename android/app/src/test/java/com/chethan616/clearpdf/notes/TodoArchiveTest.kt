package com.chethan616.clearpdf.notes

import java.io.File
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class TodoArchiveTest {
    @Test fun legacyListRoundTripsAfterClearingWithoutInventingATime() {
        val legacy = JSONObject("""{"id":"list","kind":"List","items":[{"id":"old","text":"Read","done":true}]}""").toNote()
        val archived = legacy.archiveCompleted()
        assertFalse(archived.isEmpty)
        assertNull(archived.archived.single().completedAt)
        assertTrue(archived.lockedFace("Locked").archived.isEmpty())
        assertEquals(archived, JSONObject(archived.toJson().toString()).toNote())
    }

    @Test fun widgetCompletionSurvivesReopeningAndKeepsBothListsArchives() {
        val context = RuntimeEnvironment.getApplication()
        val history = checkItem("Earlier task").toggled(10)
        val active = checkItem("Take notes")
        val list = Note("study", NoteKind.List, items = listOf(active), archived = listOf(history))
        val other = Note("work", NoteKind.List, archived = listOf(checkItem("Meeting").toggled(20)))
        val dir = File(context.filesDir, "notes").apply { mkdirs() }
        File(dir, "notes.json").writeText(JSONArray().put(list.toJson()).put(other.toJson()).toString())
        assertTrue(NoteFile.toggle(context, list.id, active.id))
        val saved = NoteFile.read(context)
        assertTrue(saved.first().items.single().done)
        assertNotNull(saved.first().items.single().completedAt)
        assertEquals(list.archived, saved.first().archived)
        assertEquals(other, saved.last())
        assertTrue(NoteFile.toggle(context, list.id, active.id))
        assertEquals(list.items, NoteFile.read(context).first().items)
    }

    @Test fun undoRestoresOnlyTheLastBatchAndKeepsLaterEdits() {
        val first = checkItem("Monday").toggled(100)
        val second = checkItem("Tuesday").toggled(200)
        val active = checkItem("Read")
        val last = checkItem("Submit").toggled(300)
        val list = Note("id", NoteKind.List, items = listOf(second, active, last), archived = listOf(first))
        val cleared = list.archiveCompleted()
        val added = checkItem("Email")
        val edited = active.copy(text = "Read again")
        val restored = cleared.copy(items = listOf(edited, added)).undoArchive(list.items)
        assertEquals(listOf(second, edited, last, added), restored.items)
        assertEquals(listOf(first), restored.archived)
        assertEquals(restored, restored.undoArchive(list.items))
        assertNull(second.toggled(500).completedAt)
        assertEquals(600L, second.toggled(500).toggled(600).completedAt)
    }
}

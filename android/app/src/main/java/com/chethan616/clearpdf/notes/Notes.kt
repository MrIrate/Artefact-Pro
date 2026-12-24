package com.chethan616.clearpdf.notes

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** What a note is: words, a checklist, a voice memo, or a mind map. */
enum class NoteKind { Text, List, Voice, Map }

@Immutable
data class CheckItem(val id: String, val text: String, val done: Boolean, val completedAt: Long? = null) {
    fun toggled(now: Long = System.currentTimeMillis()) =
        copy(done = !done, completedAt = if (done) null else now)
}

/**
 * A note on the desk. Text notes have a [title] and a [body] (light Markdown: `**bold**`, `# `),
 * lists their [items], voice notes their [audio] with a [wave] to draw. Any of them can hold
 * [images]. Media files live in the notes folder under their own names.
 */
@Immutable
data class Note(
    val id: String,
    val kind: NoteKind,
    val title: String = "",
    val body: String = "",
    val items: List<CheckItem> = emptyList(),
    val images: List<String> = emptyList(),
    val audio: String? = null,
    val durationMs: Long = 0,
    val wave: List<Float> = emptyList(),
    val created: Long = System.currentTimeMillis(),
    val updated: Long = created,
    val pinned: Boolean = false,
    /** The epoch day this is the "Thought of the day" for, or 0 for an ordinary note. */
    val thought: Long = 0,
    /** A mind map's ideas (JSON, see ui/notes/MindMap.kt); its [title] is the centre, its [body] the outline. */
    val map: String = "",
    /** The folder it is kept in (#192: a [Folder]'s id), or "" when it lies on the desk. */
    val folder: String = "",
    val archived: List<CheckItem> = emptyList(),
) {
    fun archiveCompleted(): Note = copy(
        items = items.filterNot { it.done },
        archived = items.filter { it.done } + archived,
    )

    /** Restore only this clear, keeping edits and additions made since. */
    fun undoArchive(previousItems: List<CheckItem>): Note {
        val active = items.mapTo(HashSet()) { it.id }
        val byId = archived.associateBy { it.id }
        val after = mutableMapOf<String?, MutableList<CheckItem>>()
        val restored = mutableSetOf<String>()
        var anchor: String? = null
        for (item in previousItems) {
            if (item.id in active) anchor = item.id
            else if (item.done) byId[item.id]?.let {
                after.getOrPut(anchor) { mutableListOf() }.add(it)
                restored.add(it.id)
            }
        }
        if (restored.isEmpty()) return this
        val merged = buildList {
            addAll(after[null].orEmpty())
            for (item in items) {
                add(item)
                addAll(after[item.id].orEmpty())
            }
        }
        return copy(items = merged, archived = archived.filterNot { it.id in restored })
    }

    val isEmpty: Boolean get() = archived.isEmpty() && title.isBlank() && body.isBlank() && items.none { it.text.isNotBlank() } && images.isEmpty() && audio == null

    /** Plain-text clipboard contents, keeping the note's Markdown intact. */
    internal fun clipboardText(locked: Boolean): String? {
        if (locked || kind != NoteKind.Text) return null
        return listOf(title, body).filter { it.isNotBlank() }.joinToString("\n\n").ifEmpty { null }
    }

    /** What a locked note shows outside itself (#187): its title, and [label] for what's in it. */
    fun lockedFace(label: String): Note = copy(kind = NoteKind.Text, body = label, items = emptyList(), archived = emptyList(), images = emptyList(), map = "")
}

/**
 * The notes, kept in memory as Compose state and written to `files/notes/notes.json` (a moment
 * after each change, atomically). Media sits beside it in `files/notes/media`.
 */
class Notes private constructor(private val context: Context, private val scope: CoroutineScope) {
    companion object {
        /** The app's notes once loaded: widget ticks go through them. */
        @Volatile
        var live: Notes? = null
            private set

        private var shared: Notes? = null

        /**
         * The notes, one list for the whole app (#152): every window has a view model of its own, and
         * two lists in memory would each write over the other's changes. They live with the process,
         * not a window, so a save still waiting when a window closes is still written.
         */
        fun shared(context: Context): Notes = synchronized(this) {
            shared ?: Notes(context.applicationContext, CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)).also { shared = it }
        }
    }

    private val dir = File(context.filesDir, "notes").apply { mkdirs() }
    private val media = File(dir, "media").apply { mkdirs() }
    private val store = File(dir, "notes.json")

    var all by mutableStateOf<List<Note>>(emptyList())
        private set
    var loaded by mutableStateOf(false)
        private set

    private var saveJob: Job? = null

    init {
        live = this
        scope.launch {
            val list = withContext(Dispatchers.IO) { runCatching { read() }.getOrDefault(emptyList()) }
            all = list
            loaded = true
        }
    }

    /** True when the notes were never written (a fresh install): the welcome notes go in. */
    val isFresh: Boolean get() = !store.exists()

    fun get(id: String): Note? = all.firstOrNull { it.id == id }

    fun file(name: String): File = File(media, name)

    /** A new file name in the media folder. */
    fun newMedia(ext: String): File = File(media, "${UUID.randomUUID()}.$ext")

    fun create(kind: NoteKind, title: String = "", body: String = "", items: List<CheckItem> = emptyList(), thought: Long = 0, folder: String = ""): Note {
        val n = Note(UUID.randomUUID().toString(), kind, title, body, items, thought = thought, folder = folder)
        all = listOf(n) + all
        save()
        return n
    }

    fun put(note: Note) {
        all = all.map { if (it.id == note.id) note.copy(updated = System.currentTimeMillis()) else it }
        save()
    }

    fun add(note: Note) {
        all = listOf(note) + all.filter { it.id != note.id }
        save()
    }

    fun toggle(noteId: String, itemId: String) {
        val n = get(noteId) ?: return
        put(n.copy(items = n.items.map { if (it.id == itemId) it.toggled() else it }))
        // the home screen's list widgets tick it too, at once (their pill flipped, nothing redrawn)
        runCatching { com.chethan616.clearpdf.widget.TodoWidget.flipNow(context, noteId, itemId) }
    }

    fun delete(id: String) {
        val n = get(id) ?: return
        all = all.filter { it.id != id }
        save()
        scope.launch(Dispatchers.IO) {
            n.images.forEach { file(it).delete() }
            n.audio?.let { file(it).delete() }
        }
    }

    /**
     * Puts note [id] in [folder] (a folder's id, or "" for the desk). When it was last changed stays as
     * it was: moving a note is not writing in it.
     */
    fun moveToFolder(id: String, folder: String) {
        val n = get(id) ?: return
        if (n.folder == folder) return
        all = all.map { if (it.id == id) it.copy(folder = folder) else it }
        save()
    }

    /** Every note in [folder] back on the desk (the folder is going), each changed when it was before. */
    fun emptyFolder(folder: String) {
        if (folder.isEmpty() || all.none { it.folder == folder }) return
        all = all.map { if (it.folder == folder) it.copy(folder = "") else it }
        save()
    }

    /** Drops notes left empty (a new note closed without a word in it). */
    fun prune(id: String) {
        if (get(id)?.isEmpty == true) delete(id)
    }

    /** Copy a picked picture into the notes folder; its file name, or null when it couldn't be read. */
    suspend fun importImage(uri: Uri): String? = withContext(Dispatchers.IO) {
        runCatching {
            val out = newMedia("jpg")
            context.contentResolver.openInputStream(uri)!!.use { input -> out.outputStream().use { input.copyTo(it) } }
            out.name
        }.getOrNull()
    }

    private fun save() {
        saveJob?.cancel()
        val snapshot = all
        saveJob = scope.launch(Dispatchers.IO) {
            delay(250)
            runCatching { write(snapshot) }
            // the home screen widgets show these notes too
            runCatching { com.chethan616.clearpdf.widget.Widgets.refreshSoon(context) }
        }
    }

    /** Whether these notes still belong to a living view model (its scope not cancelled). */
    val isActive: Boolean get() = scope.coroutineContext[Job]?.isActive != false

    /** Read the file again (a home screen widget may have ticked an item while the app was away). */
    fun reload() {
        if (saveJob?.isActive == true) return
        scope.launch {
            val list = withContext(Dispatchers.IO) { runCatching { read() }.getOrNull() } ?: return@launch
            if (saveJob?.isActive != true && list != all) all = list
        }
    }

    private fun write(list: List<Note>) {
        val arr = JSONArray()
        list.forEach { arr.put(it.toJson()) }
        val tmp = File(dir, "notes.json.tmp")
        tmp.writeText(arr.toString())
        if (!tmp.renameTo(store)) {
            store.delete()
            tmp.renameTo(store)
        }
    }

    private fun read(): List<Note> {
        if (!store.exists()) return emptyList()
        val arr = JSONArray(store.readText())
        return (0 until arr.length()).mapNotNull { i -> runCatching { arr.getJSONObject(i).toNote() }.getOrNull() }
    }
}

internal fun Note.toJson() = JSONObject().apply {
    put("id", id)
    put("kind", kind.name)
    put("title", title)
    put("body", body)
    put("items", items.toItemArray())
    if (archived.isNotEmpty()) put("archived", archived.toItemArray())
    put("images", JSONArray(images))
    audio?.let { put("audio", it) }
    put("duration", durationMs)
    put("wave", JSONArray().apply { wave.forEach { put(it.toDouble()) } })
    put("created", created)
    put("updated", updated)
    put("pinned", pinned)
    if (thought != 0L) put("thought", thought)
    if (map.isNotEmpty()) put("map", map)
    if (folder.isNotEmpty()) put("folder", folder)
}

private fun List<CheckItem>.toItemArray() = JSONArray().also { array ->
    for (item in this) array.put(JSONObject().apply {
        put("id", item.id)
        put("text", item.text)
        put("done", item.done)
        item.completedAt?.let { put("completedAt", it) }
    })
}

private fun JSONObject.readItems(key: String): List<CheckItem> {
    val array = optJSONArray(key) ?: return emptyList()
    return (0 until array.length()).map { index ->
        val row = array.getJSONObject(index)
        CheckItem(row.optString("id", UUID.randomUUID().toString()), row.optString("text"),
            row.optBoolean("done"), row.optLong("completedAt").takeIf { it > 0 })
    }
}

internal fun JSONObject.toNote(): Note {
    val images = optJSONArray("images")?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty()
    val wave = optJSONArray("wave")?.let { a -> (0 until a.length()).map { a.getDouble(it).toFloat() } }.orEmpty()
    return Note(
        id = getString("id"),
        kind = runCatching { NoteKind.valueOf(optString("kind")) }.getOrDefault(NoteKind.Text),
        title = optString("title"),
        body = optString("body"),
        items = readItems("items"),
        archived = readItems("archived"),
        images = images,
        audio = optString("audio").takeIf { it.isNotEmpty() },
        durationMs = optLong("duration"),
        wave = wave,
        created = optLong("created", System.currentTimeMillis()),
        updated = optLong("updated", System.currentTimeMillis()),
        pinned = optBoolean("pinned"),
        thought = optLong("thought"),
        map = optString("map"),
        folder = optString("folder"),
    )
}

/** A new checklist item. */
fun checkItem(text: String, done: Boolean = false) = CheckItem(UUID.randomUUID().toString(), text, done, if (done) System.currentTimeMillis() else null)

/** [levels] (one per 50 ms) squeezed to [bars] for a card's waveform, each 0.12..1. */
fun waveOf(levels: List<Float>, bars: Int = 48): List<Float> {
    if (levels.isEmpty()) return List(bars) { 0.2f }
    val peak = levels.max().coerceAtLeast(0.02f)
    return List(bars) { i ->
        val from = i * levels.size / bars
        val to = ((i + 1) * levels.size / bars).coerceAtLeast(from + 1).coerceAtMost(levels.size)
        val v = levels.subList(from.coerceAtMost(levels.size - 1), to).max() / peak
        (0.12f + 0.88f * v).coerceIn(0.12f, 1f)
    }
}

/** The notes file read and changed without the app running: what the home screen widgets use. */
object NoteFile {
    /** Tick [itemId] through the app's notes when they are loaded (so the app never writes over it), else in the file. */
    fun toggleLive(c: Context, noteId: String, itemId: String) {
        val notes = Notes.live
        if (notes != null && notes.loaded) {
            android.os.Handler(android.os.Looper.getMainLooper()).post { notes.toggle(noteId, itemId) }
        } else {
            toggle(c, noteId, itemId)
        }
    }

    private fun store(c: Context) = File(File(c.filesDir, "notes"), "notes.json")

    fun read(c: Context): List<Note> {
        val f = store(c)
        if (!f.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(f.readText())
            (0 until arr.length()).mapNotNull { i -> runCatching { arr.getJSONObject(i).toNote() }.getOrNull() }
        }.getOrDefault(emptyList())
    }

    /** Tick or untick [itemId] of [noteId]; false when either is gone. */
    @Synchronized
    fun toggle(c: Context, noteId: String, itemId: String): Boolean {
        val all = read(c)
        val n = all.firstOrNull { it.id == noteId } ?: return false
        if (n.items.none { it.id == itemId }) return false
        val changed = n.copy(items = n.items.map { if (it.id == itemId) it.toggled() else it }, updated = System.currentTimeMillis())
        val arr = JSONArray()
        (all.map { if (it.id == noteId) changed else it }).forEach { arr.put(it.toJson()) }
        val dir = File(c.filesDir, "notes")
        val tmp = File(dir, "notes.json.tmp")
        tmp.writeText(arr.toString())
        if (!tmp.renameTo(store(c))) {
            store(c).delete()
            tmp.renameTo(store(c))
        }
        return true
    }
}

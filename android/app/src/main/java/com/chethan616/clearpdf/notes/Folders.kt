package com.chethan616.clearpdf.notes

import android.content.Context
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

/**
 * A document in a folder: its address (a `content://` or `file://` URI, as Recent knows it), and its
 * name and size when it went in, so it still shows once Recent has let it go.
 */
@Immutable
data class FolderFile(val uri: String, val name: String, val size: Long = 0L, val added: Long = System.currentTimeMillis())

/**
 * A folder on the desk (#192): notes, pictures, mind maps and documents kept together under a [name].
 * Its [icon] is an emoji, or a picture of the owner's own in the notes' media folder (its file name).
 * A note says which folder it is in ([Note.folder]); the documents are listed here, the newest first.
 */
@Immutable
data class Folder(
    val id: String,
    val name: String,
    val icon: String = FolderIcons.Default,
    val created: Long = System.currentTimeMillis(),
    val files: List<FolderFile> = emptyList(),
) {
    /** The picture [icon] names (a file in the notes' media folder), or null when it is an emoji. */
    val picture: String? get() = icon.takeIf { '.' in it }
}

/** The emoji a folder can wear: a student's and an organiser's. */
object FolderIcons {
    const val Default = "📁"

    val All = listOf("📁", "📚", "📝", "🎓", "🔬", "🧪", "📐", "🧮", "🧠", "💡", "🎨", "🎵", "💼", "🏠", "✈️", "❤️")
}

/**
 * The folders, kept in memory as Compose state and written to `files/notes/folders.json` (a moment
 * after each change, atomically): a file of their own, so the home screen widgets, which rewrite
 * notes.json, never touch them. A folder's picture lives with the notes' pictures.
 */
class Folders private constructor(context: Context, private val scope: CoroutineScope) {
    companion object {
        private var shared: Folders? = null

        /** The folders, one list for the whole app (every window has a view model of its own, as with [Notes.shared]). */
        fun shared(context: Context): Folders = synchronized(this) {
            shared ?: Folders(context.applicationContext, CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)).also { shared = it }
        }
    }

    private val dir = File(context.filesDir, "notes").apply { mkdirs() }
    private val media = File(dir, "media")
    private val store = File(dir, "folders.json")

    /** Newest first. */
    var all by mutableStateOf<List<Folder>>(emptyList())
        private set
    var loaded by mutableStateOf(false)
        private set

    private var saveJob: Job? = null

    init {
        scope.launch {
            val list = withContext(Dispatchers.IO) { runCatching { read() }.getOrDefault(emptyList()) }
            // one made before the file was read (hardly ever) is kept, ahead of the others
            all = all + list.filter { f -> all.none { it.id == f.id } }
            loaded = true
        }
    }

    fun get(id: String): Folder? = all.firstOrNull { it.id == id }

    /** The folder document [uri] is in, if it is in one. */
    fun holding(uri: String): Folder? = all.firstOrNull { f -> f.files.any { it.uri == uri } }

    fun create(name: String, icon: String = FolderIcons.Default): Folder {
        val f = Folder(UUID.randomUUID().toString(), name.trim(), icon)
        all = listOf(f) + all
        save()
        return f
    }

    fun rename(id: String, name: String) {
        val clean = name.trim()
        if (clean.isEmpty() || get(id)?.name == clean) return
        change(id) { it.copy(name = clean) }
    }

    /** A new icon for folder [id]: an emoji, or a picture's file name. A picture it wore before is deleted. */
    fun setIcon(id: String, icon: String) {
        val old = get(id) ?: return
        if (old.icon == icon) return
        change(id) { it.copy(icon = icon) }
        old.picture?.let(::dropPicture)
    }

    /** Folder [id] gone, with its picture. What was in it is the caller's to put back on the desk. */
    fun delete(id: String) {
        val f = get(id) ?: return
        all = all.filter { it.id != id }
        save()
        f.picture?.let(::dropPicture)
    }

    /** Document [file] into folder [id], and out of any other (a document is in one folder at most). */
    fun add(id: String, file: FolderFile) {
        if (get(id) == null) return
        all = all.map { f ->
            val rest = f.files.filter { it.uri != file.uri }
            when {
                f.id == id -> f.copy(files = listOf(file) + rest)
                rest.size != f.files.size -> f.copy(files = rest)
                else -> f
            }
        }
        save()
    }

    /** Document [uri] out of its folder (deleted, or taken out). */
    fun remove(uri: String) {
        if (holding(uri) == null) return
        all = all.map { f -> if (f.files.any { it.uri == uri }) f.copy(files = f.files.filter { it.uri != uri }) else f }
        save()
    }

    /** Document [from] renamed: it is known by [to] and called [name] now, in whichever folder it is in. */
    fun renamed(from: String, to: String, name: String) {
        if (holding(from) == null) return
        all = all.map { f ->
            if (f.files.none { it.uri == from }) f
            else f.copy(files = f.files.map { if (it.uri == from) it.copy(uri = to, name = name) else it })
        }
        save()
    }

    /**
     * The address of every document in a folder (their working copies are kept, as Recent's are). Read
     * from the file when the folders haven't loaded yet; safe off the main thread.
     */
    fun keptUris(): Set<String> =
        (if (loaded) all else runCatching { read() }.getOrDefault(emptyList())).flatMapTo(HashSet()) { f -> f.files.map { it.uri } }

    private inline fun change(id: String, f: (Folder) -> Folder) {
        all = all.map { if (it.id == id) f(it) else it }
        save()
    }

    private fun dropPicture(name: String) {
        scope.launch(Dispatchers.IO) { runCatching { File(media, name).delete() } }
    }

    private fun save() {
        saveJob?.cancel()
        saveJob = scope.launch {
            delay(250)
            // never over the file before it has been read: what it holds would be lost
            while (!loaded) delay(50)
            val snapshot = all
            withContext(Dispatchers.IO) { runCatching { write(snapshot) } }
        }
    }

    private fun write(list: List<Folder>) {
        val arr = JSONArray()
        list.forEach { arr.put(it.toJson()) }
        val tmp = File(dir, "folders.json.tmp")
        tmp.writeText(arr.toString())
        if (!tmp.renameTo(store)) {
            store.delete()
            tmp.renameTo(store)
        }
    }

    private fun read(): List<Folder> {
        if (!store.exists()) return emptyList()
        val arr = JSONArray(store.readText())
        return (0 until arr.length()).mapNotNull { i ->
            runCatching {
                val o = arr.getJSONObject(i)
                val files = o.optJSONArray("files")?.let { a ->
                    (0 until a.length()).mapNotNull { j ->
                        val d = a.optJSONObject(j) ?: return@mapNotNull null
                        val uri = d.optString("uri").ifEmpty { return@mapNotNull null }
                        FolderFile(uri, d.optString("name"), d.optLong("size"), d.optLong("added"))
                    }
                }.orEmpty()
                Folder(o.getString("id"), o.optString("name"), o.optString("icon").ifEmpty { FolderIcons.Default }, o.optLong("created"), files)
            }.getOrNull()
        }
    }
}

/** The folder record shared by disk storage and library export. */
internal fun Folder.toJson(): JSONObject {
    val documents = JSONArray()
    files.forEach { file ->
        documents.put(JSONObject().put("uri", file.uri).put("name", file.name)
            .put("size", file.size).put("added", file.added))
    }
    return JSONObject().put("id", id).put("name", name).put("icon", icon)
        .put("created", created).put("files", documents)
}

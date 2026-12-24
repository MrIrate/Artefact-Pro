package com.chethan616.clearpdf.notes

import android.content.Context
import android.util.AtomicFile
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

internal data class SavedLink(val id: String, val url: String, val title: String, val folder: String?)
internal data class LinkFolder(val id: String, val name: String)
internal data class LinkLibrary(
    val links: List<SavedLink> = emptyList(),
    val folders: List<LinkFolder> = emptyList(),
)

/** One on-device link library shared by the app's windows. */
internal class SavedLinks(file: File) {
    companion object {
        private var library: SavedLinks? = null

        fun shared(context: Context): SavedLinks = synchronized(this) {
            library ?: SavedLinks(File(context.filesDir, "saved-links.json")).also { library = it }
        }
    }

    private val file = AtomicFile(file)
    private val mutex = Mutex()

    var data by mutableStateOf<LinkLibrary?>(null)
        private set

    suspend fun load() = mutex.withLock {
        if (data == null) data = withContext(Dispatchers.IO) { read() }
    }

    /** Keep concurrent window edits in order and publish only after the file is written. */
    suspend fun update(change: (LinkLibrary) -> LinkLibrary) = mutex.withLock {
        val current = data ?: withContext(Dispatchers.IO) { read() }
        val updated = change(current)
        withContext(NonCancellable) {
            if (updated != current) withContext(Dispatchers.IO) { write(updated) }
            data = updated
        }
    }

    private fun read(): LinkLibrary {
        if (!file.baseFile.exists() && !File(file.baseFile.path + ".bak").exists()) return LinkLibrary()
        val root = JSONObject(file.readFully().decodeToString())
        val folders = root.getJSONArray("folders")
        val links = root.getJSONArray("links")
        return LinkLibrary(
            links = List(links.length()) { i ->
                val link = links.getJSONObject(i)
                SavedLink(link.getString("id"), link.getString("url"), link.getString("title"), link.optString("folder").ifEmpty { null })
            },
            folders = List(folders.length()) { i ->
                val folder = folders.getJSONObject(i)
                LinkFolder(folder.getString("id"), folder.getString("name"))
            },
        )
    }

    private fun write(library: LinkLibrary) {
        val root = JSONObject().apply {
            put("folders", JSONArray().apply {
                for (folder in library.folders) put(JSONObject().put("id", folder.id).put("name", folder.name))
            })
            put("links", JSONArray().apply {
                for (link in library.links) {
                    put(JSONObject().put("id", link.id).put("url", link.url).put("title", link.title).put("folder", link.folder))
                }
            })
        }
        val stream = file.startWrite()
        try {
            stream.write(root.toString().encodeToByteArray())
            file.finishWrite(stream)
        } catch (error: Exception) {
            file.failWrite(stream)
            throw error
        }
    }
}

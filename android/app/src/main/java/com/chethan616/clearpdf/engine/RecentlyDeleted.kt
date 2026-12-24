package com.chethan616.clearpdf.engine

import android.content.ContentResolver
import android.content.ContentValues
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.net.Uri
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit

/** Each entry is a small manifest and an atomically moved payload on the same filesystem. */
class RecentlyDeleted(private val created: File, private val root: File, private val resolver: ContentResolver? = null, private val now: () -> Long = System::currentTimeMillis) {
    data class Entry(val id: String, val name: String, val folder: String, val starred: Boolean, val expires: Long, val media: Uri? = null)

    fun manages(uri: Uri): Boolean = (uri.scheme == "file" && uri.path?.let { File(it).parentFile == created } == true) ||
        (Build.VERSION.SDK_INT >= 30 && resolver != null && uri.authority == MediaStore.AUTHORITY)

    fun move(uri: Uri, folder: String?, starred: Boolean, displayName: String? = null): Entry = synchronized(lock) {
        require(manages(uri))
        val media = uri.takeIf { it.authority == MediaStore.AUTHORITY }
        val original = File(requireNotNull(uri.path))
        if (media == null) require(original.isFile && original.canonicalFile.parentFile == created.canonicalFile)
        val entry = Entry(UUID.randomUUID().toString(), displayName ?: original.name, folder.orEmpty(), starred, now() + retention, media)
        val dir = File(root, entry.id)
        if (!dir.mkdirs()) throw IOException("Could not create trash entry")
        val manifest = JSONObject().put("name", entry.name).put("folder", entry.folder)
            .put("starred", starred).put("expires", entry.expires)
        if (media != null) manifest.put("media", media.toString())
        val draft = File(dir, "metadata.tmp")
        draft.outputStream().use { stream ->
            stream.write(manifest.toString().toByteArray(Charsets.UTF_8))
            stream.fd.sync()
        }
        check(draft.renameTo(File(dir, "entry.json")))
        if (media != null) {
            setMediaTrashed(media, true)
        } else if (!original.renameTo(File(dir, "payload"))) throw IOException("Could not move file to trash")
        entry
    }

    fun entries(): List<Entry> = synchronized(lock) {
        root.listFiles().orEmpty().mapNotNull { dir ->
            try {
                readEntry(dir)
            } catch (_: SecurityException) {
                // Access can change while a Downloads item is trashed. Keep its recovery metadata.
                null
            } catch (_: IOException) {
                null
            } catch (_: JSONException) {
                null
            } catch (_: IllegalArgumentException) {
                null
            } catch (_: IllegalStateException) {
                null
            }
        }.sortedByDescending { it.expires }
    }

    private fun readEntry(dir: File): Entry? {
        val metadata = File(dir, "entry.json")
        val payload = File(dir, "payload")
        if (!metadata.exists()) {
            if (!payload.exists()) dir.deleteRecursively()
            return null
        }

        val json = JSONObject(metadata.readText())
        val media = json.optString("media").takeIf { it.isNotEmpty() }?.let(Uri::parse)
        val entry = Entry(dir.name, json.getString("name"), json.getString("folder"), json.getBoolean("starred"), json.getLong("expires"), media)
        val recoverable = if (media == null) payload.isFile else mediaTrashed(media) ?: return null
        if (!recoverable) {
            dir.deleteRecursively()
            return null
        }
        if (entry.expires <= now()) {
            if (media != null) deleteMedia(media)
            purge(dir)
            return null
        }
        return entry
    }

    fun restore(entry: Entry): Uri = synchronized(lock) {
        require(entry.expires > now())
        val dir = File(root, entry.id)
        check(File(dir, "entry.json").isFile)
        entry.media?.let { uri ->
            setMediaTrashed(uri, false)
            purge(dir)
            return@synchronized uri
        }
        val original = File(created, entry.name)
        require(original.canonicalFile.parentFile == created.canonicalFile)
        var target = original
        var suffix = 1
        while (!target.createNewFile()) {
            val ext = original.extension.let { if (it.isEmpty()) "" else ".$it" }
            target = File(created, "${original.nameWithoutExtension} (${suffix++})$ext")
        }
        // Replace only the empty name we just reserved. The payload stays in Trash on failure.
        if (!File(dir, "payload").renameTo(target)) {
            target.delete()
            throw IOException("Could not restore file")
        }
        purge(dir)
        Uri.fromFile(target)
    }

    fun delete(entry: Entry) = synchronized(lock) {
        check(File(File(root, entry.id), "entry.json").isFile)
        entry.media?.let(::deleteMedia)
        purge(File(root, entry.id))
    }

    private fun setMediaTrashed(uri: Uri, trashed: Boolean) {
        val values = ContentValues().apply { put(MediaStore.MediaColumns.IS_TRASHED, if (trashed) 1 else 0) }
        check(requireNotNull(resolver).update(uri, values, mediaArgs()) == 1)
    }

    private fun mediaArgs() = Bundle().apply {
        putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_INCLUDE)
    }

    // An absent row may be hidden by the provider. Leave its manifest available to retry later.
    private fun mediaTrashed(uri: Uri): Boolean? =
        requireNotNull(resolver).query(uri, arrayOf(MediaStore.MediaColumns.IS_TRASHED), mediaArgs(), null)?.use {
            if (it.moveToFirst()) it.getInt(0) == 1 else null
        }

    private fun deleteMedia(uri: Uri) {
        val args = mediaArgs().apply {
            putString(ContentResolver.QUERY_ARG_SQL_SELECTION, MediaStore.MediaColumns.IS_TRASHED + " = 1")
        }
        check(requireNotNull(resolver).delete(uri, args) == 1 || mediaTrashed(uri) == false)
    }

    private fun purge(dir: File) {
        val payload = File(dir, "payload")
        if (payload.exists() && !payload.delete()) throw IOException("Could not remove trash file")
        dir.deleteRecursively()
    }

    companion object {
        private val lock = Any()
        private val retention = TimeUnit.DAYS.toMillis(30)
    }
}

package com.chethan616.clearpdf.notes

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Save a versioned desk export through Android's document provider. */
internal suspend fun exportLibrary(
    context: Context,
    destination: Uri,
    notes: List<Note>,
    folders: List<Folder>,
    lockedIds: Set<String>,
) {
    val archive = File.createTempFile("artefact-library-", ".zip", context.cacheDir)
    try {
        archive.outputStream().buffered().use { output ->
            writeLibraryZip(output, File(context.filesDir, "notes/media"), notes, folders, lockedIds)
        }
        val resolver = context.contentResolver
        val output = resolver.openOutputStream(destination, "wt") ?: throw IOException("No export output stream")
        output.use { stream -> archive.inputStream().buffered().use { it.copyWhileActive(stream) } }
    } catch (error: Exception) {
        runCatching { android.provider.DocumentsContract.deleteDocument(context.contentResolver, destination) }
        throw error
    } finally {
        archive.delete()
    }
}

/** Write library records and only the app-owned media they reference. */
internal suspend fun writeLibraryZip(
    output: OutputStream,
    media: File,
    notes: List<Note>,
    folders: List<Folder>,
    lockedIds: Set<String>,
) {
    val unlocked = notes.filterNot { it.id in lockedIds }
    val mediaNames = buildSet {
        unlocked.forEach { note ->
            addAll(note.images)
            note.audio?.let(::add)
        }
        folders.forEach { folder -> folder.picture?.let(::add) }
    }
    val protectedMedia = notes.asSequence().filter { it.id in lockedIds }
        .flatMap { (it.images + listOfNotNull(it.audio)).asSequence() }.toSet()
    val folderRecords = folders.map { folder ->
        if (folder.picture?.let(protectedMedia::contains) == true) folder.copy(icon = FolderIcons.Default, files = emptyList())
        else folder.copy(files = emptyList())
    }
    val missing = JSONArray()
    ZipOutputStream(output).use { zip ->
        zip.json("notes.json", JSONArray().apply { unlocked.forEach { put(it.toJson()) } }.toString())
        zip.json("folders.json", JSONArray().apply { folderRecords.forEach { put(it.toJson()) } }.toString())
        val root = media.canonicalFile
        for (name in mediaNames.sorted()) {
            currentCoroutineContext().ensureActive()
            val file = File(root, name)
            if (name.isEmpty() || '/' in name || '\\' in name || name == "." || name == ".." ||
                name in protectedMedia || file.canonicalFile != file.absoluteFile || !file.isFile
            ) {
                missing.put(name)
                continue
            }
            file.inputStream().buffered().use { input ->
                zip.putNextEntry(ZipEntry("media/$name"))
                input.copyWhileActive(zip)
                zip.closeEntry()
            }
        }
        zip.json("manifest.json", JSONObject()
            .put("format", "artefact-library")
            .put("version", 1)
            .put("excludedLockedNotes", notes.size - unlocked.size)
            .put("excludedLinkedDocuments", folders.sumOf { it.files.size })
            .put("missingMedia", missing)
            .toString())
    }
}

private fun ZipOutputStream.json(name: String, body: String) {
    putNextEntry(ZipEntry(name))
    write(body.toByteArray(Charsets.UTF_8))
    closeEntry()
}

private suspend fun InputStream.copyWhileActive(output: OutputStream) {
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    while (true) {
        currentCoroutineContext().ensureActive()
        val read = read(buffer)
        if (read < 0) break
        output.write(buffer, 0, read)
    }
}

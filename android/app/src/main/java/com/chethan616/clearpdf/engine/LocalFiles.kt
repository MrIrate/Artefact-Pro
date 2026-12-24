package com.chethan616.clearpdf.engine

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.content.ContentUris
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import com.chethan616.clearpdf.R
import com.chethan616.clearpdf.core.fileThumbnail
import com.chethan616.clearpdf.ui.notes.plainText
import java.io.File
import java.security.MessageDigest

/** A PDF on the phone: where it is, its name, folder, size and when it was last changed. */
data class LocalPdf(val uri: Uri, val path: String?, val name: String, val folder: String, val size: Long, val modified: Long)

/**
 * The PDFs in the folders the user has chosen for "On this device", and the ones PdfCraft saved
 * itself (copies, scans, combined files in Downloads, which the media store shows an app without
 * any permission), newest first. Folders are picked with the system's folder picker (no access to
 * all files): the app keeps a lasting grant for each one and reads, saves, renames and deletes its
 * files through the document provider.
 */
object LocalFiles {
    /** At most this many entries are looked at in all, and folders this deep, so a huge tree can't stall the list. */
    private const val MAX_ENTRIES = 20_000
    private const val MAX_DEPTH = 8

    /** The folders the user has added (the lasting grants that are folders). */
    fun folders(context: Context): List<Uri> =
        runCatching { context.contentResolver.persistedUriPermissions }.getOrDefault(emptyList())
            .filter { it.isReadPermission && runCatching { DocumentsContract.isTreeUri(it.uri) }.getOrDefault(false) }
            .map { it.uri }

    /** Whether any folder has been added. */
    fun hasAccess(context: Context): Boolean = folders(context).isNotEmpty()

    /** Keep [tree] (from the folder picker) for good: with writing when the provider allows it. */
    fun addFolder(context: Context, tree: Uri) {
        val resolver = context.contentResolver
        runCatching { resolver.takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
            .recoverCatching { resolver.takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
    }

    /** Stop listing [tree] and give its grant back. */
    fun removeFolder(context: Context, tree: Uri) {
        val resolver = context.contentResolver
        runCatching { resolver.releasePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
            .recoverCatching { resolver.releasePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
    }

    /** A folder's name as its provider gives it ("Download", "Documents"). */
    fun folderName(context: Context, tree: Uri): String = runCatching {
        val doc = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        context.contentResolver.query(doc, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull() ?: tree.lastPathSegment?.substringAfterLast(':')?.ifEmpty { null } ?: context.getString(R.string.files_folder_unnamed)

    fun scan(context: Context): List<LocalPdf> {
        val resolver = context.contentResolver
        val out = ArrayList<LocalPdf>()
        val seen = HashSet<String>()
        var looked = 0
        val cols = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
        )
        for (tree in folders(context)) {
            val rootId = runCatching { DocumentsContract.getTreeDocumentId(tree) }.getOrNull() ?: continue
            // breadth first: (folder id, its name, depth)
            val queue = ArrayDeque<Triple<String, String, Int>>()
            queue.add(Triple(rootId, folderName(context, tree), 0))
            while (queue.isNotEmpty() && looked < MAX_ENTRIES) {
                val (dirId, dirName, depth) = queue.removeFirst()
                val children = runCatching { DocumentsContract.buildChildDocumentsUriUsingTree(tree, dirId) }.getOrNull() ?: continue
                runCatching {
                    resolver.query(children, cols, null, null, null)?.use { c ->
                        while (c.moveToNext() && looked < MAX_ENTRIES) {
                            looked++
                            val id = c.getString(0) ?: continue
                            val name = c.getString(1) ?: continue
                            if (name.startsWith(".")) continue
                            val mime = c.getString(2)
                            if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                                if (depth + 1 <= MAX_DEPTH) queue.add(Triple(id, name, depth + 1))
                                continue
                            }
                            if (!DocumentTypes.isOpenable(mime, name)) continue
                            // a folder added twice (or inside another) lists its files once
                            if (!seen.add(id)) continue
                            val uri = DocumentsContract.buildDocumentUriUsingTree(tree, id)
                            val size = if (c.isNull(3)) 0L else c.getLong(3)
                            val modified = if (c.isNull(4)) 0L else c.getLong(4)
                            out.add(LocalPdf(uri, null, name, dirName, size, modified))
                        }
                    }
                }
            }
        }
        out.addAll(ownFiles(context))
        out.sortByDescending { it.modified }
        return out
    }

    /** The PDFs this app put in shared storage itself (the media store lists only those to it). */
    private fun ownFiles(context: Context): List<LocalPdf> {
        val out = ArrayList<LocalPdf>()
        val collection = MediaStore.Files.getContentUri("external")
        val projection = arrayOf(
            MediaStore.Files.FileColumns._ID,
            MediaStore.Files.FileColumns.DISPLAY_NAME,
            MediaStore.Files.FileColumns.SIZE,
            MediaStore.Files.FileColumns.DATE_MODIFIED,
            MediaStore.Files.FileColumns.RELATIVE_PATH,
        )
        val selection = "${MediaStore.Files.FileColumns.MIME_TYPE} = ? OR ${MediaStore.Files.FileColumns.DISPLAY_NAME} LIKE ?"
        runCatching {
            context.contentResolver.query(collection, projection, selection, arrayOf("application/pdf", "%.pdf"), null)?.use { c ->
                while (c.moveToNext()) {
                    val name = c.getString(1) ?: continue
                    if (name.startsWith(".")) continue
                    val folder = c.getString(4)?.trimEnd('/')?.substringAfterLast('/') ?: ""
                    out.add(LocalPdf(ContentUris.withAppendedId(collection, c.getLong(0)), null, name, folder, c.getLong(2), c.getLong(3) * 1000))
                }
            }
        }
        return out
    }
}

/**
 * Small pictures of documents' first pages for file lists, rendered by the engine and kept on
 * disk (keyed by the file and its last change), so a list scrolls without re-rendering. A file is
 * given by its path, or by its content address (a document in a chosen folder), which is copied
 * to a scratch file just long enough to draw it.
 */
class Thumbnails(private val context: Context) {
    private val dir = File(context.cacheDir, "thumbs").apply { mkdirs() }
    private val memory = object : android.util.LruCache<String, Bitmap>(12 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    /** The thumbnail of the PDF at [path] or content address (null when it can't be drawn: protected, damaged). Blocking. */
    fun of(path: String, maxSide: Int = 160): Bitmap? {
        if (path.startsWith("content:")) return ofContent(Uri.parse(path), maxSide)
        val f = File(path)
        if (!f.isFile) return null
        // a note's look for Markdown (#136): its key changed, so pages drawn before are not reused
        val look = if (DocumentTypes.isMarkdownName(path)) "|note" else ""
        return cached(sha("$path|${f.lastModified()}|${f.length()}|$maxSide$look")) {
            when {
                DocumentTypes.isMarkdownName(path) -> markdownThumbnail(path, maxSide)
                DocumentTypes.isImageName(path) -> pictureThumbnail(path, maxSide)
                DocumentTypes.isMindMapName(path) -> mapThumbnail(path, maxSide)
                else -> fileThumbnail(path, maxSide.toUInt()).toBitmap()
            }
        }
    }

    /** A mind map (.opml) drawn small on a page of paper, so it reads as a map in a list. */
    private fun mapThumbnail(path: String, maxSide: Int): Bitmap {
        val file = File(path)
        require(file.length() < 8L shl 20) { "too large" }
        val doc = com.chethan616.clearpdf.ui.notes.mindFromFile(file.readText()) ?: error("not a mind map")
        com.chethan616.clearpdf.ui.notes.MapType.load(context)
        val layout = com.chethan616.clearpdf.ui.notes.layoutMind(
            doc, 1.5f, context.getString(com.chethan616.clearpdf.R.string.mindmap_root_hint), context.getString(com.chethan616.clearpdf.R.string.mindmap_node_hint),
        )
        val h = maxSide * 2
        val w = h * 3 / 4
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bmp)
        canvas.drawColor(android.graphics.Color.rgb(248, 249, 252))
        val b = layout.bounds
        val pad = w * 0.08f
        val k = minOf((w - 2 * pad) / b.width().coerceAtLeast(1f), (h - 2 * pad) / b.height().coerceAtLeast(1f), 1f)
        canvas.translate(w / 2f - b.centerX() * k, h / 2f - b.centerY() * k)
        canvas.scale(k, k)
        com.chethan616.clearpdf.ui.notes.drawMind(canvas, layout, dark = false)
        return bmp
    }

    /**
     * A Markdown file drawn small as its note: its headings big and bold, its words with their bold
     * and italics, its tasks with round ticks, on a page of paper. Words that don't fit are left off.
     */
    private fun markdownThumbnail(path: String, maxSide: Int): Bitmap {
        val file = File(path)
        require(file.length() < 8L shl 20) { "too large" }
        val doc = com.chethan616.clearpdf.core.markdownOpen(file.readText())
        val h = maxSide * 2
        val w = h * 3 / 4
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bmp)
        canvas.drawColor(android.graphics.Color.rgb(248, 249, 252))
        val ink = android.graphics.Color.rgb(28, 36, 51)
        val pad = w * 0.09f
        val unit = w / 22f
        var y = pad
        val dot = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        for (b in doc.blocks) {
            if (y > h - pad - unit) break
            val paint = android.text.TextPaint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = ink; textSize = unit }
            var x = pad + b.depth.toInt().coerceAtMost(6) * unit * 1.1f
            when (b.kind) {
                com.chethan616.clearpdf.core.MdKind.HEADING -> {
                    paint.textSize = unit * (if (b.level <= 1u) 1.6f else if (b.level == 2u) 1.35f else 1.15f)
                    paint.typeface = android.graphics.Typeface.DEFAULT_BOLD
                    y += unit * 0.3f
                }
                com.chethan616.clearpdf.core.MdKind.ITEM -> {
                    val cx = x + unit * 0.45f
                    val cy = y + unit * 0.62f
                    if (b.checked == true) {
                        dot.style = android.graphics.Paint.Style.FILL
                        dot.color = android.graphics.Color.rgb(52, 199, 139)
                        canvas.drawCircle(cx, cy, unit * 0.45f, dot)
                        paint.color = android.graphics.Color.argb(120, 28, 36, 51)
                        paint.isStrikeThruText = true
                    } else if (b.checked == false) {
                        dot.style = android.graphics.Paint.Style.STROKE
                        dot.strokeWidth = unit * 0.12f
                        dot.color = android.graphics.Color.argb(130, 28, 36, 51)
                        canvas.drawCircle(cx, cy, unit * 0.42f, dot)
                    } else {
                        dot.style = android.graphics.Paint.Style.FILL
                        dot.color = android.graphics.Color.argb(190, 28, 36, 51)
                        canvas.drawCircle(cx, cy, unit * 0.16f, dot)
                    }
                    x += unit * 1.4f
                }
                com.chethan616.clearpdf.core.MdKind.RULE -> {
                    dot.style = android.graphics.Paint.Style.FILL
                    dot.color = android.graphics.Color.argb(50, 28, 36, 51)
                    canvas.drawRect(pad, y + unit * 0.4f, w - pad, y + unit * 0.4f + unit * 0.08f, dot)
                    y += unit
                    continue
                }
                com.chethan616.clearpdf.core.MdKind.CODE, com.chethan616.clearpdf.core.MdKind.RAW, com.chethan616.clearpdf.core.MdKind.TABLE -> {
                    paint.typeface = android.graphics.Typeface.MONOSPACE
                    paint.textSize = unit * 0.85f
                    paint.color = android.graphics.Color.argb(200, 28, 36, 51)
                }
                com.chethan616.clearpdf.core.MdKind.QUOTE -> {
                    dot.style = android.graphics.Paint.Style.FILL
                    dot.color = android.graphics.Color.rgb(90, 160, 240)
                    canvas.drawRect(x, y, x + unit * 0.15f, y + unit * 1.3f, dot)
                    x += unit * 0.6f
                    paint.textSkewX = -0.2f
                }
                else -> {}
            }
            val text = android.text.SpannableStringBuilder()
            if (b.kind == com.chethan616.clearpdf.core.MdKind.TABLE || b.kind == com.chethan616.clearpdf.core.MdKind.IMAGE) {
                text.append(b.plainText())
            } else {
                b.spans.forEach { sp ->
                    val start = text.length
                    text.append(sp.text)
                    val style = when {
                        sp.bold && sp.italic -> android.graphics.Typeface.BOLD_ITALIC
                        sp.bold -> android.graphics.Typeface.BOLD
                        sp.italic -> android.graphics.Typeface.ITALIC
                        else -> null
                    }
                    if (style != null) text.setSpan(android.text.style.StyleSpan(style), start, text.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
            }
            if (text.isBlank()) continue
            val room = (w - pad - x).toInt().coerceAtLeast(1)
            val lines = ((h - pad - y) / (paint.textSize * 1.3f)).toInt().coerceIn(1, 6)
            val layout = android.text.StaticLayout.Builder.obtain(text, 0, text.length, paint, room)
                .setMaxLines(lines).setEllipsize(android.text.TextUtils.TruncateAt.END).setLineSpacing(0f, 1.15f).build()
            canvas.save()
            canvas.translate(x, y)
            layout.draw(canvas)
            canvas.restore()
            y += layout.height + unit * 0.55f
        }
        return bmp
    }

    /** A picture made small: decoded at a fraction of its size, turned as its camera recorded it. */
    private fun pictureThumbnail(path: String, maxSide: Int): Bitmap {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide * 2) sample *= 2
        val bmp = BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: error("not a picture")
        val turn = runCatching {
            when (androidx.exifinterface.media.ExifInterface(path).getAttributeInt(androidx.exifinterface.media.ExifInterface.TAG_ORIENTATION, 1)) {
                6 -> 90f
                3 -> 180f
                8 -> 270f
                else -> 0f
            }
        }.getOrDefault(0f)
        val k = maxSide.toFloat() * 2 / maxOf(bmp.width, bmp.height)
        val m = android.graphics.Matrix().apply {
            if (k < 1f) postScale(k, k)
            if (turn != 0f) postRotate(turn)
        }
        return Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
    }

    private fun ofContent(uri: Uri, maxSide: Int): Bitmap? {
        val resolver = context.contentResolver
        val (size, modified) = runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.SIZE, DocumentsContract.Document.COLUMN_LAST_MODIFIED), null, null, null)?.use { c ->
                if (!c.moveToFirst()) null
                else (if (c.isNull(0)) 0L else c.getLong(0)) to (if (c.columnCount > 1 && !c.isNull(1)) c.getLong(1) else 0L)
            }
        }.getOrNull() ?: return null
        // a very large file isn't copied just for its first page
        if (size > MAX_COPY) return null
        // The copy keeps the document's own extension. The engine tells most files by their bytes,
        // but a table of plain text (.csv, .tsv), a text file and a password-protected Office file
        // are known by name alone: copied as "thumb.pdf" they could not be read, so they got no
        // picture and were shown as a blank page with a PDF badge.
        val extension = runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst() && !c.isNull(0)) c.getString(0) else null
            }
        }.getOrNull()?.substringAfterLast('.', "")?.lowercase()?.takeIf { it.length in 1..8 && it.all(Char::isLetterOrDigit) }
            ?: when (runCatching { resolver.getType(uri) }.getOrNull()) {
                "text/csv", "text/comma-separated-values" -> "csv"
                "text/tab-separated-values" -> "tsv"
                "text/plain" -> "txt"
                "text/markdown", "text/x-markdown" -> "md"
                "image/jpeg" -> "jpg"
                "image/png" -> "png"
                "text/x-opml", "application/x-opml" -> "opml"
                else -> "pdf"
            }
        return cached(sha("$uri|$modified|$size|$maxSide|$extension" + if (extension == "md" || extension == "markdown") "|note" else "")) {
            val tmp = File.createTempFile("thumb", ".$extension", context.cacheDir)
            try {
                resolver.openInputStream(uri)?.use { input -> tmp.outputStream().use { input.copyTo(it) } } ?: error("unreadable")
                when {
                    DocumentTypes.isMarkdownName(tmp.name) -> markdownThumbnail(tmp.absolutePath, maxSide)
                    DocumentTypes.isImageName(tmp.name) -> pictureThumbnail(tmp.absolutePath, maxSide)
                    DocumentTypes.isMindMapName(tmp.name) -> mapThumbnail(tmp.absolutePath, maxSide)
                    else -> fileThumbnail(tmp.absolutePath, maxSide.toUInt()).toBitmap()
                }
            } finally {
                tmp.delete()
            }
        }
    }

    private fun cached(key: String, draw: () -> Bitmap): Bitmap? {
        memory.get(key)?.let { return it }
        val file = File(dir, "$key.png")
        if (file.isFile) {
            BitmapFactory.decodeFile(file.absolutePath)?.let {
                memory.put(key, it)
                return it
            }
        }
        val bmp = runCatching(draw).getOrNull() ?: return null
        runCatching { file.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 90, it) } }
        memory.put(key, bmp)
        return bmp
    }

    private fun sha(s: String) = MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

    private companion object {
        const val MAX_COPY = 100L * 1024 * 1024
    }
}

package com.chethan616.clearpdf.ui.qr

import android.content.Context
import android.graphics.*
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import com.chethan616.clearpdf.engine.Engine
import java.io.File

internal fun printQr(output: File, image: Bitmap, widthPt: Float): RectF {
    val rect = RectF(24f, 24f, 24f + widthPt, 24f + widthPt * image.height / image.width)
    val pdf = PdfDocument()
    try {
        val page = pdf.startPage(PdfDocument.PageInfo.Builder(595, 842, 1).create())
        page.canvas.drawBitmap(image, null, rect, null)
        pdf.finishPage(page)
        output.outputStream().use(pdf::writeTo)
    } finally { pdf.close() }
    return rect
}

internal suspend fun stampQr(context: Context, engine: Engine, uri: Uri, output: File, image: Bitmap,
    page: Int, width: Float, horizontal: Float, vertical: Float): RectF {
    val source = File.createTempFile("qr-source-", ".pdf", context.cacheDir)
    val png = File.createTempFile("qr-stamp-", ".png", context.cacheDir)
    try {
        requireNotNull(context.contentResolver.openInputStream(uri)).use { input -> source.outputStream().use { input.copyTo(it) } }
        png.outputStream().use { check(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        val info = engine.command { open(source.path, null) }
        try {
            require(info.readOnlyReason == null) { info.readOnlyReason.orEmpty() }
            val bounds = requireNotNull(info.pages.getOrNull(page - 1))
            val height = width * image.height / image.width
            require(width <= bounds.width && height <= bounds.height)
            val x = (bounds.width - width) * horizontal
            val y = (bounds.height - height) * vertical
            val rect = RectF(x, y, x + width, y + height)
            engine.tool("page_add_image", mapOf("doc" to info.id, "page" to page, "path" to png.path,
                "rect" to listOf(x, y, rect.right, rect.bottom)))
            engine.tool("doc_save", mapOf("doc" to info.id, "path" to output.path, "full" to true))
            return rect
        } finally { engine.command { close(info.id, true) } }
    } finally { source.delete(); png.delete() }
}

internal fun checkPdf(file: File, page: Int, rect: RectF, content: String): Boolean =
    ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
        PdfRenderer(fd).use { renderer -> renderer.openPage(page - 1).use { p ->
            val scale = 720f / rect.width()
            val crop = Bitmap.createBitmap(720, kotlin.math.ceil(rect.height() * scale).toInt(), Bitmap.Config.ARGB_8888)
            try {
                crop.eraseColor(Color.WHITE)
                val transform = Matrix().apply { setScale(scale, scale); postTranslate(-rect.left * scale, -rect.top * scale) }
                p.render(crop, null, transform, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                readsAs(crop, content)
            } finally { crop.recycle() }
        } }
    }

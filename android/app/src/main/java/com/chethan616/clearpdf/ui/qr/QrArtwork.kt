package com.chethan616.clearpdf.ui.qr

import android.content.Context
import android.graphics.*
import android.net.Uri
import androidx.core.graphics.ColorUtils
import com.google.zxing.*
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.google.zxing.qrcode.encoder.Encoder

internal data class QrStyle(val ink: String = "17212B", val paper: String = "FFFFFF", val rounded: Boolean = false,
    val logo: String = "", val caption: String = "", val frame: Boolean = false)

internal fun artwork(context: Context, value: String, style: QrStyle, size: Int): Bitmap {
    val ink = Color.parseColor("#" + style.ink)
    val paper = Color.parseColor("#" + style.paper)
    require(Color.luminance(ink) < Color.luminance(paper) && ColorUtils.calculateContrast(ink, paper) >= 4.5)
    val matrix = Encoder.encode(value, ErrorCorrectionLevel.H, mapOf(EncodeHintType.CHARACTER_SET to "UTF-8")).matrix
    val n = matrix.width
    val cell = size / (n + if (style.frame) 12 else 8)
    require(cell >= 2)
    val offset = (size - n * cell) / 2
    val captionHeight = if (style.caption.isBlank()) 0 else size / 9
    val bitmap = Bitmap.createBitmap(size, size + captionHeight, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    canvas.drawColor(paper)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ink }
    for (y in 0 until n) for (x in 0 until n) {
        if (matrix[x, y].toInt() != 1) continue
        val left = (offset + x * cell).toFloat()
        val top = (offset + y * cell).toFloat()
        val finder = (x < 8 && y < 8) || (x >= n - 8 && y < 8) || (x < 8 && y >= n - 8)
        val radius = if (style.rounded && !finder) cell * 0.22f else 0f
        canvas.drawRoundRect(left, top, left + cell, top + cell, radius, radius, paint)
    }
    if (style.logo.isNotEmpty()) {
        val logo = ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, Uri.parse(style.logo))) { d, info, _ ->
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            d.setTargetSampleSize(maxOf(1, maxOf(info.size.width, info.size.height) / 192))
        }
        val scale = n * cell * .15f / maxOf(logo.width, logo.height)
        val cx = size / 2f
        val rect = RectF(cx - logo.width * scale / 2, cx - logo.height * scale / 2,
            cx + logo.width * scale / 2, cx + logo.height * scale / 2)
        paint.color = paper
        canvas.drawRect(rect, paint)
        canvas.drawBitmap(logo, null, rect, Paint(Paint.FILTER_BITMAP_FLAG))
        logo.recycle()
    }
    paint.color = ink
    if (captionHeight > 0) {
        paint.textAlign = Paint.Align.CENTER
        paint.textSize = captionHeight * .53f
        val measured = paint.measureText(style.caption)
        if (measured > size * .9f) paint.textSize *= size * .9f / measured
        canvas.drawText(style.caption, size / 2f, size + captionHeight * .61f, paint)
    }
    if (style.frame) {
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = cell / 2f
        canvas.drawRect(cell.toFloat(), cell.toFloat(), (size-cell).toFloat(), (bitmap.height-cell).toFloat(), paint)
    }
    return bitmap
}

internal fun readsAs(bitmap: Bitmap, expected: String): Boolean {
    val pixels = IntArray(bitmap.width * bitmap.height)
    bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
    val input = BinaryBitmap(HybridBinarizer(RGBLuminanceSource(bitmap.width, bitmap.height, pixels)))
    return try { com.google.zxing.qrcode.QRCodeReader().decode(input).text == expected } catch (_: ReaderException) { false }
}

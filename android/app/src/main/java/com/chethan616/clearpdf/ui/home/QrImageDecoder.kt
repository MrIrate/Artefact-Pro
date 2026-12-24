package com.chethan616.clearpdf.ui.home

import android.content.ContentResolver
import android.graphics.ImageDecoder
import android.net.Uri
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader

internal fun decodeQrImage(resolver: ContentResolver, uri: Uri): String? {
    val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { decoder, info, _ ->
        val largest = maxOf(info.size.width, info.size.height)
        decoder.setTargetSampleSize(((largest.toLong() + 2047) / 2048).toInt())
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
    }
    val source = try {
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        RGBLuminanceSource(bitmap.width, bitmap.height, pixels)
    } finally {
        bitmap.recycle()
    }
    val reader = QRCodeReader()
    val hints = mapOf(DecodeHintType.TRY_HARDER to true)
    for (luminance in listOf(source, source.invert())) {
        try {
            return reader.decode(BinaryBitmap(HybridBinarizer(luminance)), hints).text
        } catch (_: ReaderException) {
            // A light QR on a dark background needs the opposite polarity.
        }
    }
    return null
}

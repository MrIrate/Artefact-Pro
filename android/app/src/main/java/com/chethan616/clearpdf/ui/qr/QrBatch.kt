package com.chethan616.clearpdf.ui.qr

import android.content.Context
import android.graphics.*
import android.graphics.pdf.PdfDocument
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

internal data class QrRow(val label: String, val url: String)

internal fun csvRows(input: String): List<QrRow> {
    require(input.length <= 1048576)
    val csv = input.removePrefix("\uFEFF").replace("\r\n", "\n").replace('\r', '\n')
    val rows = mutableListOf<List<String>>()
    val row = mutableListOf<String>()
    val field = StringBuilder()
    var quoted = false
    var closed = false
    var i = 0
    fun finishField() { row.add(field.toString()); field.clear(); closed = false }
    fun finishRow() {
        finishField()
        if (row.any { it.isNotBlank() }) { require(row.size == 2 && rows.size < 301); rows.add(row.toList()) }
        row.clear()
    }
    while (i < csv.length) {
        val c = csv[i++]
        when {
            quoted && c == '"' -> {
                if (i < csv.length && csv[i] == '"') { field.append('"'); i++ }
                else { quoted = false; closed = true }
            }
            quoted -> field.append(c)
            c == ',' -> { require(row.isEmpty()); finishField() }
            c == '\n' -> finishRow()
            closed -> require(c == ' ' || c == '\t')
            c == '"' -> { require(field.isEmpty()); quoted = true }
            else -> field.append(c)
        }
    }
    require(!quoted)
    finishRow()
    require(rows.size > 1 && rows.first().map { it.trim().lowercase() } == listOf("label", "url"))
    return rows.drop(1).map { (label, url) ->
        require(label.isNotBlank() && label.length <= 100)
        QrRow(label, QrType.Link.encode(listOf(url)))
    }
}

internal fun batchExport(context: Context, rows: List<QrRow>, style: QrStyle, output: File, sheets: Boolean) {
    fun bitmap(row: QrRow) = artwork(context, row.url, style.copy(caption = row.label), 512).also {
        check(readsAs(it, row.url))
    }
    if (!sheets) {
        ZipOutputStream(output.outputStream().buffered()).use { zip ->
            rows.forEachIndexed { i, row ->
                val image = bitmap(row)
                try {
                    val safe = row.label.replace(Regex("[^\\p{L}\\p{N} _-]"), "_").take(60)
                    zip.putNextEntry(ZipEntry("${i+1}-$safe.png"))
                    check(image.compress(Bitmap.CompressFormat.PNG, 100, zip))
                    zip.closeEntry()
                } finally { image.recycle() }
            }
        }
        return
    }
    fun position(i: Int) = RectF().apply {
        val x = 32f + (i % 3) * 181f
        val y = 30f + (i / 3) * 192f
        set(x, y, x + 154f, y + 154f * (512 + 512 / 9) / 512)
    }
    val doc = PdfDocument()
    try {
        rows.chunked(12).forEachIndexed { index, group ->
            val page = doc.startPage(PdfDocument.PageInfo.Builder(595, 842, index+1).create())
            try {
                group.forEachIndexed { i, row ->
                    val image = bitmap(row)
                    page.canvas.drawBitmap(image, null, position(i), null)
                    image.recycle()
                }
            } finally { doc.finishPage(page) }
        }
        output.outputStream().use(doc::writeTo)
    } finally { doc.close() }
    rows.forEachIndexed { i, row -> check(checkPdf(output, i / 12 + 1, position(i % 12), row.url)) }
}

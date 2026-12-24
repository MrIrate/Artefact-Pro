package com.chethan616.clearpdf.engine

import android.content.Context
import android.net.Uri
import com.chethan616.clearpdf.core.PageRecognizer
import com.chethan616.clearpdf.core.RecognizedWord
import com.googlecode.tesseract.android.TessBaseAPI
import java.io.File
import java.security.DigestInputStream
import java.security.MessageDigest

enum class SerbianModel(val code: String, val label: String, val sha256: String) {
    Cyrillic("srp", "Српски (ћирилица)", "aa41ae3d9cc705e60d398ab38a5c3cc8b772c0d420c7d4f0859beb13d0e321b6"),
    Latin("srp_latn", "Srpski (latinica)", "54b2e001bd8a336bdffc249c1487b8b7cb712f0a031f2551930ba050ebefa2a0"),
}

class ImportedOcr(private val context: Context) {
    private val root = File(context.noBackupFilesDir, "ocr")
    private val data = File(root, "tessdata")
    private fun file(model: SerbianModel) = File(data, model.code + ".traineddata")
    fun installed() = SerbianModel.entries.filter { file(it).isFile }
    fun remove(model: SerbianModel) = file(model).delete()

    fun import(uri: Uri): SerbianModel {
        data.mkdirs()
        val temp = File.createTempFile("import", ".tmp", data)
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            val input = requireNotNull(context.contentResolver.openInputStream(uri)) { context.getString(com.chethan616.clearpdf.R.string.common_file_unreadable) }
            DigestInputStream(input, digest).use { source ->
                temp.outputStream().use { out ->
                    val buffer = ByteArray(32768)
                    var total = 0
                    while (true) {
                        val n = source.read(buffer)
                        if (n < 0) break
                        total += n
                        require(total <= 4 * 1024 * 1024) { context.getString(com.chethan616.clearpdf.R.string.ocr_import_hint) }
                        out.write(buffer, 0, n)
                    }
                }
            }
            val hash = digest.digest().joinToString("") { "%02x".format(it) }
            val model = requireNotNull(SerbianModel.entries.find { it.sha256 == hash }) { context.getString(com.chethan616.clearpdf.R.string.ocr_import_hint) }
            android.system.Os.rename(temp.path, file(model).path)
            return model
        } finally {
            temp.delete()
        }
    }

    suspend fun recognize(engine: Engine, id: ULong, model: SerbianModel) = engine.command {
        val api = TessBaseAPI()
        try {
            check(api.init(root.path, model.code)) { context.getString(com.chethan616.clearpdf.R.string.common_file_unreadable) + " (" + model.label + ")" }
            recognizeWithModel(id, object : PageRecognizer {
                override fun words(rgba: ByteArray, width: UInt, height: UInt): List<RecognizedWord>? {
                    return try {
                        api.setImage(rgba, width.toInt(), height.toInt(), 4, width.toInt() * 4)
                        val recognized = api.getUTF8Text() ?: return null
                        if (recognized.isBlank()) return emptyList()
                        val iterator = api.resultIterator ?: return emptyList()
                        try {
                            buildList<RecognizedWord> {
                                iterator.begin()
                                val level = TessBaseAPI.PageIteratorLevel.RIL_WORD
                                do {
                                    val word = iterator.getUTF8Text(level)
                                    val box = iterator.getBoundingRect(level)
                                    if (!word.isNullOrBlank() && box != null) {
                                        val previous = lastOrNull()
                                        // Preserve the recognizer’s word boundaries even when PDF gap heuristics
                                        // would treat tightly spaced words as one.
                                        if (previous != null &&
                                            !iterator.isAtBeginningOf(TessBaseAPI.PageIteratorLevel.RIL_TEXTLINE)) {
                                            this[lastIndex] = previous.copy(text = previous.text + " ")
                                        }
                                        add(RecognizedWord(word, box.left, box.top, box.right, box.bottom))
                                    }
                                } while (iterator.next(level))
                            }
                        } finally {
                            iterator.delete()
                        }
                    } catch (e: RuntimeException) {
                        null
                    }
                }
            })
        } finally {
            api.recycle()
        }
    }
}

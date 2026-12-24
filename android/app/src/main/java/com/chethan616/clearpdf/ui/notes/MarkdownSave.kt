package com.chethan616.clearpdf.ui.notes

import java.io.File

/**
 * How a Markdown note's text reaches its files (#136): the working copy first, written whole, then
 * the original it came from. Plain Kotlin (no Android), so the unit tests run it as the app does.
 */
internal object MarkdownSave {
    /**
     * Write [source] over [file] as UTF-8: into a scratch file beside it, then moved into place, so
     * a failure part way never leaves half a note. Each write has its own scratch file.
     */
    fun writeWhole(file: File, source: String) {
        val tmp = File(file.parentFile, ".${file.name}.${System.nanoTime()}.part")
        try {
            tmp.writeText(source, Charsets.UTF_8)
            if (!tmp.renameTo(file)) tmp.copyTo(file, overwrite = true)
        } finally {
            tmp.delete()
        }
    }

    /**
     * Save [source]: into the working copy [file], then [writeBack] copies that over the original
     * when the app may write there ([writable]). Returns whether the original has it; when it
     * can't (read-only, or the write failed) the working copy still does.
     */
    fun save(file: File, source: String, writable: Boolean, writeBack: (File) -> Unit): Boolean {
        writeWhole(file, source)
        if (!writable) return false
        return runCatching { writeBack(file) }.isSuccess
    }
}

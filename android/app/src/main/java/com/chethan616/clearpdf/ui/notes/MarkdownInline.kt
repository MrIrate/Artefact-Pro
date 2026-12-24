package com.chethan616.clearpdf.ui.notes

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration

private val inlineMarks = Regex("""(`)([^`\n]+?)\1|(\*\*|~~)([^\n]+?)\3|(?<![*\w])(\*)(?!\*)([^*\n]+?)\5(?!\*)""")

/** A note with no explicit title uses the first nonblank line, without Markdown delimiters. */
internal fun noteCardTitle(title: String, body: String): String = title.ifBlank {
    val first = body.lineSequence().firstOrNull { it.isNotBlank() }?.trim()?.removePrefix("# ").orEmpty()
    AnnotatedString.Builder().apply { appendMarkdownInline(first) }.toAnnotatedString().text
}

/** Draw inline marks faint while editing, or leave the delimiters out of a read-only preview. */
internal fun AnnotatedString.Builder.appendMarkdownInline(text: String, delimiters: SpanStyle? = null) {
    var end = 0
    for (match in inlineMarks.findAll(text)) {
        append(text.substring(end, match.range.first))
        val mark = match.groups[1] ?: match.groups[3] ?: match.groups[5] ?: continue
        val content = match.value.substring(mark.value.length, match.value.length - mark.value.length)
        fun appendDelimiter() {
            if (delimiters != null) {
                val start = length
                append(mark.value)
                addStyle(delimiters, start, length)
            }
        }
        appendDelimiter()
        val start = length
        append(content)
        val style = when (mark.value) {
            "`" -> SpanStyle(fontFamily = FontFamily.Monospace)
            "**" -> SpanStyle(fontWeight = FontWeight.Bold)
            "~~" -> SpanStyle(textDecoration = TextDecoration.LineThrough)
            else -> SpanStyle(fontStyle = FontStyle.Italic)
        }
        addStyle(style, start, length)
        appendDelimiter()
        end = match.range.last + 1
    }
    append(text.substring(end))
}

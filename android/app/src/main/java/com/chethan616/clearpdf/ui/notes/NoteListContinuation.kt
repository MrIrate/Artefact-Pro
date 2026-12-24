package com.chethan616.clearpdf.ui.notes

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue

private val listItem = Regex("""([ \t]*)([-+*]|[0-9]{1,9}[.)])[ \t]+(\[[ xX]\][ \t]+)?(.*)""")
private val codeFence = Regex("""^ {0,3}(`{3,}|~{3,})(.*)$""")

/** Continue a Markdown list on Enter without rewriting pasted text or moving the cursor in prose. */
internal fun continueNoteList(before: TextFieldValue, after: TextFieldValue): TextFieldValue {
    val at = before.selection.end
    val text = before.text
    if (after.composition != null || !before.selection.collapsed ||
        after.selection != TextRange(at + 1) || after.text.length != text.length + 1 || after.text[at] != '\n' ||
        (at < text.length && text[at] != '\n') || after.text.removeRange(at, at + 1) != text
    ) return after

    val start = text.lastIndexOf('\n', at - 1) + 1
    val (indent, marker, task, content) = listItem.matchEntire(text.substring(start, at))?.destructured ?: return after
    var fence: String? = null
    for (line in text.substring(0, start).lineSequence()) {
        val (mark, tail) = codeFence.find(line)?.destructured ?: continue
        val open = fence
        if (open == null) fence = mark
        else if (mark.first() == open.first() && mark.length >= open.length && tail.isBlank()) fence = null
    }
    if (fence != null) return after

    if (content.isBlank()) return TextFieldValue(after.text.removeRange(start, at + 1), TextRange(start))
    val nextMarker = marker.dropLast(1).toIntOrNull()?.let { number ->
        if (number == 999_999_999) return after
        "${number + 1}${marker.last()}"
    } ?: marker
    val prefix = "$indent$nextMarker " + if (task.isEmpty()) "" else "[ ] "
    return TextFieldValue(after.text.replaceRange(at + 1, at + 1, prefix), TextRange(at + 1 + prefix.length))
}

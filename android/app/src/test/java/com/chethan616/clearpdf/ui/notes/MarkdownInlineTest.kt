package com.chethan616.clearpdf.ui.notes

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import org.junit.Assert.assertEquals
import org.junit.Test

class MarkdownInlineTest {
    @Test fun untitledCardsShowTheFirstNonblankLineWithoutDelimiters() {
        assertEquals("Important", noteCardTitle("", "**Important**\nMore text"))
        assertEquals("Important example", noteCardTitle(" ", "\n # *Important* `example`"))
        assertEquals("**Explicit**", noteCardTitle("**Explicit**", "**Ignored**"))
        assertEquals("", noteCardTitle("", "\n "))
    }

    @Test fun previewFormatsInlineMarksWithoutDisplayingThem() {
        val result = buildAnnotatedString { appendMarkdownInline("**bold** *italics* ~~gone~~ `*literal*` and *unfinished") }
        assertEquals("bold italics gone *literal* and *unfinished", result.text)
        assertEquals(listOf("bold", "italics", "gone", "*literal*"), result.spanStyles.map { result.text.substring(it.start, it.end) })
        assertEquals(FontWeight.Bold, result.spanStyles[0].item.fontWeight)
        assertEquals(FontStyle.Italic, result.spanStyles[1].item.fontStyle)
        assertEquals(TextDecoration.LineThrough, result.spanStyles[2].item.textDecoration)
        assertEquals(FontFamily.Monospace, result.spanStyles[3].item.fontFamily)
    }

    @Test fun editingKeepsEveryCharacterAtItsOriginalOffset() {
        val source = "*italics*\n~~gone~~ `code`"
        val result = buildAnnotatedString { appendMarkdownInline(source, SpanStyle(color = Color.Gray)) }
        assertEquals(source, result.text)
        val italics = result.spanStyles.single { it.item.fontStyle == FontStyle.Italic }
        assertEquals(1, italics.start)
        assertEquals(8, italics.end)
    }
}

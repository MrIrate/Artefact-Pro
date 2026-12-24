package com.chethan616.clearpdf.ui.notes

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.chethan616.clearpdf.R
import com.chethan616.clearpdf.core.MdAlign
import com.chethan616.clearpdf.core.MdBlock
import com.chethan616.clearpdf.core.MdDocument
import com.chethan616.clearpdf.core.MdKind
import com.chethan616.clearpdf.core.MdSpan
import com.chethan616.clearpdf.core.markdownAddItem
import com.chethan616.clearpdf.core.markdownInsertParagraph
import com.chethan616.clearpdf.core.markdownOpen
import com.chethan616.clearpdf.core.markdownRemove
import com.chethan616.clearpdf.core.markdownSetText
import com.chethan616.clearpdf.core.markdownToggleTask
import com.chethan616.clearpdf.engine.userMessage
import com.chethan616.clearpdf.ui.AppViewModel
import com.chethan616.clearpdf.ui.LucideIcons
import com.chethan616.clearpdf.ui.OpenedMarkdown
import com.chethan616.clearpdf.ui.glass.Capsule
import com.chethan616.clearpdf.ui.glass.GlassCircle
import com.chethan616.clearpdf.ui.glass.GlassIcon
import com.chethan616.clearpdf.ui.glass.GlassMenu
import com.chethan616.clearpdf.ui.glass.GlassMenuItem
import com.chethan616.clearpdf.ui.glass.GlassMotion
import com.chethan616.clearpdf.ui.glass.RoundedRectangle
import com.chethan616.clearpdf.ui.glass.glass
import com.chethan616.clearpdf.ui.glass.pressable
import com.chethan616.clearpdf.ui.screenColumn
import com.chethan616.clearpdf.ui.theme.Candy
import com.chethan616.clearpdf.ui.theme.ClearType
import com.chethan616.clearpdf.ui.theme.clear
import java.io.File
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** What is being written: a block of the file, or a new paragraph after one (null: at the end). */
private sealed interface Writing {
    data class Block(val index: Int) : Writing

    data class New(val after: Int?) : Writing
}

/**
 * A Markdown file (.md) open as a note (#136): one flowing page drawn from the engine's blocks
 * (headings, words with their bold and links, lists and round task ticks, quotes, code, tables,
 * pictures), on the wallpaper as the notes are. A tap on a block writes it as Markdown in place
 * (its `**` and `#` faint, as in a note); a tick ticks at once. Every change is a splice of that
 * block's own bytes, so the rest of the file stays exactly as it was, and it is saved as you go.
 */
@Composable
internal fun MarkdownScreen(vm: AppViewModel, md: OpenedMarkdown) {
    val c = clear
    var doc by remember(md) { mutableStateOf(runCatching { markdownOpen(md.text) }.getOrElse { MdDocument(md.text, emptyList(), null) }) }
    var writing by remember(md) { mutableStateOf<Writing?>(null) }
    var field by remember(md) { mutableStateOf(TextFieldValue("")) }
    var menu by remember { mutableStateOf(false) }
    var anchor by remember { mutableStateOf(Rect.Zero) }
    val focus = remember { FocusRequester() }

    /** Run one engine edit; the page follows what it gives back. */
    fun change(edit: () -> MdDocument): MdDocument? =
        runCatching(edit).onFailure { vm.tell(it.userMessage) }.getOrNull()?.also { doc = it }

    /** Write what is being written into the file. Returns how many blocks that added (or took away). */
    fun commit(): Int {
        val w = writing ?: return 0
        writing = null
        val before = doc.blocks.size
        val text = field.text
        when (w) {
            // a new paragraph with nothing in it but a heading's marks is not written
            is Writing.New -> if (text.trim().trimStart('#').isNotBlank()) change { markdownInsertParagraph(doc.source, w.after?.toUInt(), text) }
            is Writing.Block -> {
                val b = doc.blocks.getOrNull(w.index) ?: return 0
                if (text != b.edit) change { markdownSetText(doc.source, w.index.toUInt(), text) }
            }
        }
        return doc.blocks.size - before
    }

    /** Where block [index] (as the page showed it) is once what was being written is in: later blocks move by as many blocks as it became. */
    fun moved(index: Int, w: Writing?, shift: Int): Int = when {
        w is Writing.Block && index > w.index -> index + shift
        w is Writing.New && w.after != null && index > w.after -> index + shift
        else -> index
    }

    fun write(index: Int, atEnd: Boolean = true) {
        val w = writing
        val shift = commit()
        val i = moved(index, w, shift)
        val b = doc.blocks.getOrNull(i) ?: return
        field = TextFieldValue(b.edit, TextRange(if (atEnd) b.edit.length else 0))
        writing = Writing.Block(i)
    }

    fun writeNew(after: Int?, text: String = "") {
        commit()
        field = TextFieldValue(text, TextRange(text.length))
        writing = Writing.New(after)
    }

    fun tick(index: Int) {
        val w = writing
        val shift = commit()
        val i = moved(index, w, shift)
        if (doc.blocks.getOrNull(i)?.checked == null) return
        change { markdownToggleTask(doc.source, i.toUInt()) }
    }

    fun close() {
        commit()
        vm.closeMarkdown(md, doc.source)
    }

    BackHandler { if (writing != null) commit() else close() }
    // saved as you go, a moment after the last change
    LaunchedEffect(doc.source) {
        if (doc.source == md.text) return@LaunchedEffect
        delay(700)
        vm.saveMarkdown(md, doc.source)
    }
    LaunchedEffect(writing) { if (writing != null) runCatching { focus.requestFocus() } }

    /** Enter in an item makes the next item (on an empty one it ends the list); in a heading it starts a paragraph. */
    fun typed(b: MdBlock, i: Int, v: TextFieldValue) {
        val cut = v.text.indexOf('\n')
        if (cut < 0 || (b.kind != MdKind.ITEM && b.kind != MdKind.HEADING)) {
            field = v
            return
        }
        val head = v.text.substring(0, cut)
        val tail = v.text.substring(cut + 1).replace('\n', ' ')
        writing = null
        if (b.kind == MdKind.HEADING) {
            if (head != b.edit) change { markdownSetText(doc.source, i.toUInt(), head) } ?: return
            writeNew(i, tail)
            return
        }
        if (head.isBlank() && tail.isBlank()) {
            change { markdownRemove(doc.source, i.toUInt()) }
            return
        }
        val d = (if (head != b.edit) change { markdownSetText(doc.source, i.toUInt(), head) } else doc) ?: return
        val next = change { markdownAddItem(d.source, i.toUInt(), tail) } ?: return
        val n = next.focus?.toInt() ?: return
        field = TextFieldValue(tail, TextRange(0))
        writing = Writing.Block(n)
    }

    /** Backspace on an empty item takes it out and goes back to the end of the one before. */
    fun erase(i: Int) {
        writing = null
        val d = change { markdownRemove(doc.source, i.toUInt()) } ?: return
        val prev = d.focus?.toInt()?.let { d.blocks.getOrNull(it)?.let { b -> it to b } }
        if (prev != null && prev.second.kind in setOf(MdKind.ITEM, MdKind.PARAGRAPH, MdKind.HEADING)) {
            field = TextFieldValue(prev.second.edit, TextRange(prev.second.edit.length))
            writing = Writing.Block(prev.first)
        }
    }

    val folder = md.folder
    val ink = c.ink
    // a screen of its own on the note's wallpaper, over whatever is under it (the desk, a document),
    // which neither shows through nor takes the taps
    com.chethan616.clearpdf.ui.glass.AuroraScreen(com.chethan616.clearpdf.ui.glass.AuroraMoods.Note) {
    Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures() }) {
        ReadingVeil()
        LazyColumn(
            Modifier.fillMaxSize().screenColumn().imePadding(),
            contentPadding = PaddingValues(start = 24.dp, end = 24.dp, bottom = 160.dp),
        ) {
            item(key = "top") {
                Column {
                    Spacer(Modifier.windowInsetsTopHeight(WindowInsets.statusBars))
                    Row(Modifier.fillMaxWidth().padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                        com.chethan616.clearpdf.ui.glass.GlassBackButton({ close() })
                        Spacer(Modifier.weight(1f))
                        com.chethan616.clearpdf.ui.glass.HeaderGlassButton(
                            onClick = { menu = true }, label = stringResource(R.string.common_more_options),
                            modifier = Modifier.onGloballyPositioned { anchor = it.boundsInWindow() },
                        ) { GlassIcon(LucideIcons.Ellipsis, null, Modifier.size(20.dp)) }
                    }
                }
            }
            item(key = "title") {
                // the file's name, unless the note opens with its own big title
                val titled = doc.blocks.firstOrNull()?.let { it.kind == MdKind.HEADING && it.level == 1u } == true
                Column(Modifier.padding(top = 30.dp, bottom = 14.dp)) {
                    if (!titled) {
                        Text(
                            com.chethan616.clearpdf.engine.DocumentTypes.title(md.name),
                            style = ClearType.Headline.copy(fontSize = 30.sp, lineHeight = 36.sp, fontWeight = FontWeight.ExtraBold, shadow = legibleShadow(c)), color = ink,
                        )
                        Spacer(Modifier.height(8.dp))
                    }
                    Text(
                        listOf("Markdown", DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(md.modified))).joinToString("  ·  "),
                        style = ClearType.Caption.copy(fontSize = 13.sp, shadow = legibleShadow(c)), color = ink.copy(alpha = 0.75f),
                    )
                }
            }
            itemsIndexed(doc.blocks) { i, b ->
                val w = writing
                if (w is Writing.Block && w.index == i) {
                    BlockWriter(b, field, focus, onValue = { typed(b, i, it) }, onTick = { tick(i) }, onEraseEmpty = { if (b.kind == MdKind.ITEM) erase(i) })
                } else {
                    MarkdownBlock(
                        b, folder,
                        modifier = Modifier.pressable({ write(i) }, pressedScale = 0.99f),
                        onTick = { tick(i) },
                        onLink = vm::openLink,
                    )
                }
                if (w is Writing.New && w.after == i) NewWriter(field, focus) { field = it }
            }
            item(key = "end") {
                val w = writing
                if (w is Writing.New && w.after == null) NewWriter(field, focus) { field = it }
                // the room under the last block: a tap starts a new paragraph there
                Box(Modifier.fillMaxWidth().heightIn(min = 220.dp).pressable({ writeNew(null) }, pressedScale = 1f)) {
                    if (doc.blocks.isEmpty() && writing == null) {
                        Text(stringResource(R.string.notes_body_hint), style = ClearType.Body.copy(fontSize = 18.sp, lineHeight = 30.sp, shadow = legibleShadow(c)), color = ink.copy(alpha = 0.66f))
                    }
                }
            }
        }

        // the toolbar, above the keyboard, the note editor's capsule
        Row(
            Modifier.align(Alignment.BottomCenter).navigationBarsPadding().imePadding().padding(bottom = 14.dp)
                .glass(Capsule, c.glass, blur = 3.dp, lensHeight = 14.dp, lensAmount = 26.dp)
                .graphicsLayer { clip = true; shape = Capsule }
                .drawBehind { drawRect(c.capsule, alpha = 0.5f) }
                .padding(6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (writing != null) {
                MdTool(LucideIcons.Check, stringResource(R.string.common_done), primary = true) { commit() }
                MdTool(LucideIcons.Bold, stringResource(R.string.notes_bold)) { field = wrapWith(field, "**") }
                MdTool(LucideIcons.Italic, stringResource(R.string.md_italic)) { field = wrapWith(field, "*") }
                MdTool(LucideIcons.CodeXml, stringResource(R.string.md_code)) { field = wrapWith(field, "`") }
                val w = writing
                val plainParagraph = w is Writing.New || (w is Writing.Block && doc.blocks.getOrNull(w.index)?.kind == MdKind.PARAGRAPH)
                if (plainParagraph) MdTool(LucideIcons.Heading, stringResource(R.string.notes_heading)) { field = startWith(field, "# ") }
            } else {
                MdTool(LucideIcons.Plus, stringResource(R.string.md_add_paragraph), primary = true) { writeNew(null) }
                MdTool(LucideIcons.ListChecks, stringResource(R.string.md_add_task)) {
                    val last = doc.blocks.lastIndex
                    if (last >= 0 && doc.blocks[last].kind == MdKind.ITEM && doc.blocks[last].checked != null) {
                        val d = change { markdownAddItem(doc.source, last.toUInt(), "") } ?: return@MdTool
                        d.focus?.toInt()?.let { n ->
                            field = TextFieldValue("")
                            writing = Writing.Block(n)
                        }
                    } else {
                        val d = change { markdownInsertParagraph(doc.source, null, "- [ ] ") } ?: return@MdTool
                        d.focus?.toInt()?.let { n ->
                            field = TextFieldValue(d.blocks.getOrNull(n)?.edit.orEmpty())
                            writing = Writing.Block(n)
                        }
                    }
                }
                MdTool(LucideIcons.Heading, stringResource(R.string.notes_heading)) { writeNew(null, "## ") }
            }
        }
    }
    }

    if (menu) {
        GlassMenu(
            anchor, { menu = false },
            listOf(
                GlassMenuItem(stringResource(R.string.common_share), LucideIcons.Share2) { commit(); vm.shareMarkdown(md, doc.source) },
                GlassMenuItem(stringResource(R.string.md_open_as_pages), LucideIcons.FileText) { commit(); vm.openMarkdownAsPages(md, doc.source) },
            ),
        )
    }
}

/** A Markdown file's blocks as list items, to look at only (Quick Preview). */
internal fun LazyListScope.markdownBlocks(doc: MdDocument, folder: File?, onLink: (String) -> Unit) {
    itemsIndexed(doc.blocks) { _, b -> MarkdownBlock(b, folder, Modifier, onTick = null, onLink = onLink) }
}

/** The body text's style on the page. */
@Composable
private fun bodyStyle(): TextStyle = ClearType.Body.copy(fontSize = 17.sp, lineHeight = 27.sp, color = clear.ink.copy(alpha = 0.94f), shadow = legibleShadow(clear))

@Composable
private fun headingStyle(level: Int): TextStyle {
    val base = bodyStyle()
    return when (level) {
        1 -> base.copy(fontSize = 28.sp, lineHeight = 34.sp, fontWeight = FontWeight.ExtraBold, color = clear.ink)
        2 -> base.copy(fontSize = 23.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold, color = clear.ink)
        3 -> base.copy(fontSize = 20.sp, lineHeight = 27.sp, fontWeight = FontWeight.Bold, color = clear.ink)
        else -> base.copy(fontSize = 18.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold, color = clear.ink)
    }
}

private val CodeStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 14.sp, lineHeight = 21.sp)

/** How far in a block sits for each list it is in. */
private val ListIndent = 22.dp

/** The blocks' spacing: what comes between one and the next. */
private fun gapAbove(b: MdBlock) = when (b.kind) {
    MdKind.HEADING -> if (b.level <= 2u) 20.dp else 14.dp
    MdKind.ITEM -> 2.dp
    else -> 10.dp
}

/** The spans' words with their styles; links tap through [onLink]. */
private fun styled(spans: List<MdSpan>, ink: Color, onLink: ((String) -> Unit)?): AnnotatedString = buildAnnotatedString {
    spans.forEach { s ->
        val deco = listOfNotNull(
            TextDecoration.LineThrough.takeIf { s.strike },
            TextDecoration.Underline.takeIf { s.link != null },
        ).takeIf { it.isNotEmpty() }?.let { TextDecoration.combine(it) }
        val style = SpanStyle(
            fontWeight = if (s.bold) FontWeight.Bold else null,
            fontStyle = if (s.italic) FontStyle.Italic else null,
            fontFamily = if (s.code) FontFamily.Monospace else null,
            background = if (s.code) ink.copy(alpha = 0.1f) else Color.Unspecified,
            color = if (s.link != null) Candy.Sky else Color.Unspecified,
            textDecoration = deco,
        )
        val link = s.link
        if (link != null && onLink != null) {
            withLink(LinkAnnotation.Clickable(link) { onLink(link) }) { withStyle(style) { append(s.text) } }
        } else {
            withStyle(style) { append(s.text) }
        }
    }
}

/** One block drawn as the page shows it. [onTick] ticks a task (none: it can't be ticked here). */
@Composable
internal fun MarkdownBlock(b: MdBlock, folder: File?, modifier: Modifier, onTick: (() -> Unit)?, onLink: (String) -> Unit) {
    val c = clear
    val ink = c.ink
    val inset = ListIndent * b.depth.toInt().coerceAtMost(8)
    Box(Modifier.fillMaxWidth().padding(top = gapAbove(b), start = inset).then(modifier)) {
        when (b.kind) {
            MdKind.HEADING -> Text(styled(b.spans, ink, onLink), style = headingStyle(b.level.toInt()), modifier = Modifier.fillMaxWidth())
            MdKind.PARAGRAPH -> Text(styled(b.spans, ink, onLink), style = bodyStyle(), modifier = Modifier.fillMaxWidth())
            MdKind.ITEM -> Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                ItemMark(b, onTick)
                Spacer(Modifier.width(12.dp))
                val done = b.checked == true
                val itemInk by animateColorAsState(if (done) ink.copy(alpha = 0.45f) else ink.copy(alpha = 0.94f), GlassMotion.settle(), label = "ink")
                Text(
                    styled(b.spans, ink, onLink),
                    style = bodyStyle().copy(color = itemInk, textDecoration = if (done) TextDecoration.LineThrough else null),
                    modifier = Modifier.weight(1f).padding(top = 2.dp),
                )
            }
            MdKind.QUOTE -> Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                Box(Modifier.width(3.dp).fillMaxHeight().clip(Capsule).background(Candy.Sky.copy(alpha = 0.7f)))
                Spacer(Modifier.width(14.dp))
                Text(styled(b.spans, ink, onLink), style = bodyStyle().copy(color = ink.copy(alpha = 0.8f), fontStyle = FontStyle.Italic), modifier = Modifier.weight(1f))
            }
            MdKind.CODE, MdKind.RAW -> Box(
                Modifier.fillMaxWidth().clip(RoundedRectangle(16.dp)).background(ink.copy(alpha = if (c.dark) 0.1f else 0.06f))
                    .horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 12.dp),
            ) {
                Text(b.spans.joinToString("") { it.text }, style = CodeStyle.copy(color = ink.copy(alpha = if (b.kind == MdKind.RAW) 0.7f else 0.9f)), softWrap = false)
            }
            MdKind.TABLE -> MdTable(b, onLink)
            MdKind.IMAGE -> MdPicture(b, folder)
            MdKind.RULE -> Box(Modifier.fillMaxWidth().padding(vertical = 8.dp).height(1.dp).background(ink.copy(alpha = 0.2f)))
        }
    }
}

/** An item's mark: a round tick for a task (as the notes' lists), else its bullet or number. */
@Composable
private fun ItemMark(b: MdBlock, onTick: (() -> Unit)?) {
    val c = clear
    val checked = b.checked
    if (checked != null) {
        val tick by animateFloatAsState(if (checked) 1f else 0f, com.chethan616.clearpdf.ui.glass.Fluid.quick(), label = "tick")
        val label = b.spans.joinToString("") { it.text }
        Box(
            Modifier.size(28.dp).then(if (onTick != null) Modifier.pressable(onTick, pressedScale = 0.8f) else Modifier).semantics { contentDescription = label },
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.size(24.dp).border(2.dp, c.ink.copy(alpha = 0.5f * (1f - tick)), CircleShape))
            Box(Modifier.size(24.dp).graphicsLayer { scaleX = tick; scaleY = tick }.clip(CircleShape).background(Candy.Mint), contentAlignment = Alignment.Center) {
                Icon(LucideIcons.Check, null, tint = Color.White, modifier = Modifier.size(15.dp))
            }
        }
    } else {
        val n = b.number
        Box(Modifier.width(28.dp).padding(top = 2.dp), contentAlignment = Alignment.TopCenter) {
            if (n != null) {
                Text("$n.", style = bodyStyle().copy(fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center))
            } else {
                Box(Modifier.padding(top = 10.dp).size(if (b.depth == 0u) 7.dp else 6.dp).clip(CircleShape).background(c.ink.copy(alpha = if (b.depth == 0u) 0.75f else 0.5f)))
            }
        }
    }
}

/** A table: its header row bold, each column as wide as it reads well, scrolling sideways when wide. */
@Composable
private fun MdTable(b: MdBlock, onLink: (String) -> Unit) {
    val c = clear
    val rows = b.cells.groupBy { it.row }.toSortedMap()
    val cols = b.columns.toInt().coerceAtLeast(1)
    Column(
        Modifier.clip(RoundedRectangle(16.dp)).border(1.dp, c.ink.copy(alpha = 0.14f), RoundedRectangle(16.dp)).horizontalScroll(rememberScrollState()),
    ) {
        rows.values.forEachIndexed { r, cells ->
            val header = cells.any { it.header }
            Row(Modifier.height(IntrinsicSize.Min).background(if (header) c.ink.copy(alpha = 0.08f) else if (r % 2 == 0) Color.Transparent else c.ink.copy(alpha = 0.03f))) {
                for (col in 0 until cols) {
                    val cell = cells.firstOrNull { it.col.toInt() == col }
                    val align = when (b.aligns.getOrNull(col)) {
                        MdAlign.CENTER -> TextAlign.Center
                        MdAlign.RIGHT -> TextAlign.End
                        else -> TextAlign.Start
                    }
                    Text(
                        styled(cell?.spans.orEmpty(), c.ink, onLink),
                        style = bodyStyle().copy(fontSize = 15.sp, lineHeight = 21.sp, fontWeight = if (header) FontWeight.Bold else null, textAlign = align),
                        modifier = Modifier.width(132.dp).fillMaxHeight().padding(horizontal = 12.dp, vertical = 9.dp),
                    )
                }
            }
        }
    }
}

/**
 * A picture the note shows: a data: picture, or a file beside the note when the note is a file the
 * app can see the folder of. A web picture isn't fetched (the app stays offline): its words show.
 */
@Composable
private fun MdPicture(b: MdBlock, folder: File?) {
    val c = clear
    val image by produceState<ImageBitmap?>(null, b.src, folder) {
        value = withContext(Dispatchers.IO) { runCatching { loadPicture(b.src, folder) }.getOrNull() }
    }
    val bmp = image
    if (bmp != null) {
        Image(
            bmp, b.alt,
            modifier = Modifier.fillMaxWidth().aspectRatio(bmp.width.toFloat() / bmp.height.coerceAtLeast(1)).clip(RoundedRectangle(18.dp)),
            contentScale = ContentScale.Fit,
        )
    } else {
        Row(
            Modifier.fillMaxWidth().clip(RoundedRectangle(16.dp)).background(c.ink.copy(alpha = 0.06f)).padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(LucideIcons.Images, null, tint = c.ink.copy(alpha = 0.6f), modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
            Text(b.alt.ifBlank { b.src }, style = bodyStyle().copy(fontSize = 15.sp, color = c.ink.copy(alpha = 0.7f)), maxLines = 2)
        }
    }
}

/** The picture at [src] (a data: address, or a path from [folder]), decoded no larger than a page needs. */
internal fun loadPicture(src: String, folder: File?): ImageBitmap? {
    val bytes: ByteArray? = when {
        src.startsWith("data:", ignoreCase = true) -> {
            val comma = src.indexOf(',')
            if (comma < 0 || !src.substring(0, comma).contains(";base64", ignoreCase = true)) null
            else android.util.Base64.decode(src.substring(comma + 1), android.util.Base64.DEFAULT)
        }
        src.contains("://") && !src.startsWith("file://", ignoreCase = true) -> null
        else -> {
            val path = android.net.Uri.decode(src.removePrefix("file://").substringBefore('?').substringBefore('#'))
            val f = File(path).takeIf { it.isAbsolute } ?: folder?.let { File(it, path) }
            f?.takeIf { it.isFile && it.canRead() && it.length() < 32L shl 20 }?.readBytes()
        }
    }
    bytes ?: return null
    val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
    android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 1600) sample *= 2
    return android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, android.graphics.BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
}

/** A block being written: its own Markdown in place, an item beside its tick. */
@Composable
private fun BlockWriter(b: MdBlock, value: TextFieldValue, focus: FocusRequester, onValue: (TextFieldValue) -> Unit, onTick: () -> Unit, onEraseEmpty: () -> Unit) {
    val c = clear
    val inset = ListIndent * b.depth.toInt().coerceAtMost(8)
    val style = when (b.kind) {
        MdKind.HEADING -> headingStyle(b.level.toInt())
        MdKind.CODE, MdKind.RAW, MdKind.TABLE -> CodeStyle.copy(color = c.ink)
        else -> bodyStyle()
    }
    val field: @Composable (Modifier) -> Unit = { m ->
        BasicTextField(
            value, onValue,
            textStyle = style,
            cursorBrush = SolidColor(Candy.Sky),
            visualTransformation = if (b.kind == MdKind.CODE || b.kind == MdKind.RAW) VisualTransformation.None else MarkdownMarks(c.ink),
            keyboardOptions = KeyboardOptions(capitalization = if (b.kind == MdKind.CODE) KeyboardCapitalization.None else KeyboardCapitalization.Sentences),
            modifier = m.focusRequester(focus).onPreviewKeyEvent { e ->
                if (e.type == KeyEventType.KeyDown && e.key == Key.Backspace && value.text.isEmpty()) {
                    onEraseEmpty()
                    true
                } else false
            },
        )
    }
    Box(
        Modifier.fillMaxWidth().padding(top = gapAbove(b), start = inset)
            .clip(RoundedRectangle(14.dp)).background(c.ink.copy(alpha = 0.06f)).padding(horizontal = 10.dp, vertical = 8.dp),
    ) {
        if (b.kind == MdKind.ITEM) {
            Row(verticalAlignment = Alignment.Top) {
                ItemMark(b, onTick)
                Spacer(Modifier.width(12.dp))
                field(Modifier.weight(1f).padding(top = 2.dp))
            }
        } else {
            field(Modifier.fillMaxWidth().heightIn(min = 28.dp))
        }
    }
}

/** A new paragraph being written where it will go. */
@Composable
private fun NewWriter(value: TextFieldValue, focus: FocusRequester, onValue: (TextFieldValue) -> Unit) {
    val c = clear
    Box(Modifier.fillMaxWidth().padding(top = 10.dp).clip(RoundedRectangle(14.dp)).background(c.ink.copy(alpha = 0.06f)).padding(horizontal = 10.dp, vertical = 8.dp)) {
        if (value.text.isEmpty()) Text(stringResource(R.string.md_write_hint), style = bodyStyle().copy(color = c.ink.copy(alpha = 0.5f)))
        BasicTextField(
            value, onValue,
            textStyle = bodyStyle(),
            cursorBrush = SolidColor(Candy.Sky),
            visualTransformation = MarkdownMarks(c.ink),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            modifier = Modifier.fillMaxWidth().heightIn(min = 28.dp).focusRequester(focus),
        )
    }
}

/** A toolbar circle; the first is white, as the note editor's. */
@Composable
private fun MdTool(icon: ImageVector, label: String, primary: Boolean = false, onClick: () -> Unit) {
    if (primary) {
        Box(
            Modifier.size(56.dp).pressable(onClick, pressedScale = 0.86f).clip(CircleShape).background(Color.White).semantics { contentDescription = label },
            contentAlignment = Alignment.Center,
        ) { Icon(icon, null, tint = Color(0xFF1C2433), modifier = Modifier.size(22.dp)) }
    } else {
        GlassCircle(onClick = onClick, size = 52.dp, surface = Color.White.copy(alpha = 0.14f), label = label) {
            GlassIcon(icon, null, Modifier.size(21.dp), tint = Color.White)
        }
    }
}

/** Markdown's marks drawn faint as you write (`**`, `*`, `` ` ``, `#`, `>`), the words they mark styled. The text is unchanged. */
private class MarkdownMarks(private val ink: Color) : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        val s = text.text
        val faint = SpanStyle(color = ink.copy(alpha = 0.3f))
        val out = buildAnnotatedString {
            append(s)
            Regex("""\*\*(.+?)\*\*""").findAll(s).forEach { m ->
                addStyle(SpanStyle(fontWeight = FontWeight.Bold), m.range.first + 2, m.range.last - 1)
                addStyle(faint, m.range.first, m.range.first + 2)
                addStyle(faint, m.range.last - 1, m.range.last + 1)
            }
            Regex("""(?<![*\w])\*(?!\*)([^*\n]+?)\*(?!\*)""").findAll(s).forEach { m ->
                addStyle(SpanStyle(fontStyle = FontStyle.Italic), m.range.first + 1, m.range.last)
                addStyle(faint, m.range.first, m.range.first + 1)
                addStyle(faint, m.range.last, m.range.last + 1)
            }
            Regex("""`([^`\n]+)`""").findAll(s).forEach { m ->
                addStyle(SpanStyle(fontFamily = FontFamily.Monospace), m.range.first + 1, m.range.last)
                addStyle(faint, m.range.first, m.range.first + 1)
                addStyle(faint, m.range.last, m.range.last + 1)
            }
            var at = 0
            s.split('\n').forEach { line ->
                val marks = Regex("""^(#{1,6} |> |\s*[-*+] \[[ xX]\] |\s*[-*+] |\s*\d+[.)] )""").find(line)
                if (marks != null) addStyle(faint, at, at + marks.value.length)
                at += line.length + 1
            }
        }
        return TransformedText(out, OffsetMapping.Identity)
    }
}

/** Wrap the selection in [mark] (or unwrap it); with nothing selected, start the mark at the cursor. */
private fun wrapWith(v: TextFieldValue, mark: String): TextFieldValue {
    val s = v.text
    val a = v.selection.min
    val b = v.selection.max
    val n = mark.length
    if (a >= n && b + n <= s.length && s.substring(a - n, a) == mark && s.substring(b, b + n) == mark) {
        return TextFieldValue(s.removeRange(b, b + n).removeRange(a - n, a), TextRange(a - n, b - n))
    }
    return TextFieldValue(s.substring(0, a) + mark + s.substring(a, b) + mark + s.substring(b), TextRange(a + n, b + n))
}

/** Start the text with [mark] (a paragraph made a heading), or take it off again. */
private fun startWith(v: TextFieldValue, mark: String): TextFieldValue {
    val s = v.text
    return if (s.startsWith(mark)) {
        TextFieldValue(s.removePrefix(mark), TextRange((v.selection.start - mark.length).coerceAtLeast(0), (v.selection.end - mark.length).coerceAtLeast(0)))
    } else {
        TextFieldValue(mark + s, TextRange(v.selection.start + mark.length, v.selection.end + mark.length))
    }
}

/** A Markdown file's words in reading order, for a thumbnail or a share. */
internal fun MdBlock.plainText(): String = when (kind) {
    MdKind.TABLE -> cells.groupBy { it.row }.toSortedMap().values.joinToString("\n") { row -> row.joinToString("   ") { c -> c.spans.joinToString("") { it.text } } }
    MdKind.IMAGE -> alt
    MdKind.RULE -> ""
    else -> spans.joinToString("") { it.text }
}


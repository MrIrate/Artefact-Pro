package com.chethan616.clearpdf.ui.viewer

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.chethan616.clearpdf.R
import com.chethan616.clearpdf.core.AttachmentInfo
import com.chethan616.clearpdf.core.CommentInfo
import com.chethan616.clearpdf.core.OutlineEntry
import com.chethan616.clearpdf.plural
import com.chethan616.clearpdf.text
import com.chethan616.clearpdf.ui.AppViewModel
import com.chethan616.clearpdf.ui.BarIcon
import com.chethan616.clearpdf.ui.LucideIcons
import com.chethan616.clearpdf.ui.OpenDocument
import com.chethan616.clearpdf.ui.PdfSheet
import com.chethan616.clearpdf.ui.PdfSwitch
import com.chethan616.clearpdf.ui.SheetBackHeader
import com.chethan616.clearpdf.ui.SheetHeader
import com.chethan616.clearpdf.ui.GroupDivider
import com.chethan616.clearpdf.ui.SheetDivider
import com.chethan616.clearpdf.ui.SheetRow
import com.chethan616.clearpdf.ui.SheetTitle
import com.chethan616.clearpdf.ui.pdfColors
import com.chethan616.clearpdf.ui.SheetCircleButton
import com.chethan616.clearpdf.ui.SheetSection
import com.chethan616.clearpdf.ui.glass.MenuTrail
import com.chethan616.clearpdf.ui.glass.pressable
import com.chethan616.clearpdf.ui.theme.Candy
import com.chethan616.clearpdf.ui.theme.ClearType
import com.chethan616.clearpdf.ui.theme.clear
import com.chethan616.clearpdf.ui.glass.Capsule
import com.chethan616.clearpdf.ui.glass.RoundedRectangle
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import java.text.DateFormat
import java.util.Date

/**
 * More: a header (name, "PDF · modified", Print, Star) over the viewer's commands in the
 * reference's order. Drill-in rows (with a chevron) open their own sheet.
 */
@Composable
fun MoreSheet(
    vm: AppViewModel,
    doc: OpenDocument,
    anchor: Rect,
    /** Opened from the More circle: that circle opens into the menu ([com.chethan616.clearpdf.ui.glass.MorphButtonSurface]). */
    fromButton: Boolean = false,
    /** The circle is back in the bar (the glass has folded into it). */
    onGone: () -> Unit = {},
) {
    val ctl = doc.controller
    val bookmarked = vm.bookmarks.isBookmarked(doc, doc.viewer.currentPage)
    val starred = vm.isStarred(doc)
    // what the bottom bar already shows is not offered again here: one action, one place. The
    // rows come from the same layout both menus are built from, so they cannot drift.
    val layout = toolLayout(
        docKind(doc), if (vm.quickToolbar.readerDockVisible || doc.isOffice) vm.quickToolbar.bar else emptyList(),
        toolbarSlots(androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp, clear.clean),
    )
    val page = stringResource(R.string.menu_section_page)
    val reading = stringResource(R.string.settings_reading)
    val file = stringResource(R.string.menu_section_file)
    val items = buildList {
        add(com.chethan616.clearpdf.ui.glass.GlassMenuItem(stringResource(if (starred) R.string.sheet_remove_star else R.string.sheet_add_star), LucideIcons.Star) { vm.toggleStar(doc) })
        add(com.chethan616.clearpdf.ui.glass.GlassMenuItem(stringResource(if (bookmarked) R.string.sheet_remove_bookmark else R.string.sheet_add_bookmark), if (bookmarked) LucideIcons.BookmarkMinus else LucideIcons.BookmarkPlus) { vm.toggleBookmark(doc) })
        if (QuickTool.ReadAloud in layout.header) add(com.chethan616.clearpdf.ui.glass.GlassMenuItem(stringResource(R.string.common_tool_read_aloud), LucideIcons.ReadAloud) { vm.startReadAloud(doc) })
        if (QuickTool.Present in layout.header) add(com.chethan616.clearpdf.ui.glass.GlassMenuItem(stringResource(R.string.office_present), LucideIcons.Presentation) { vm.presenting = doc })
        if (QuickTool.Edit in layout.header && !doc.isOffice) add(com.chethan616.clearpdf.ui.glass.GlassMenuItem(stringResource(R.string.common_tool_edit_pdf), LucideIcons.FilePenLine) { vm.enterTool(doc, ViewerTool.Edit) })
        // the document itself: its pages, its contents and what is written on them
        if (doc.isSlides) add(com.chethan616.clearpdf.ui.glass.GlassMenuItem(stringResource(R.string.office_slide_notes), LucideIcons.FileText, section = page, trail = MenuTrail.Chevron) { ctl.sheet = ViewerSheet.SlideNotes })
        add(com.chethan616.clearpdf.ui.glass.GlassMenuItem(stringResource(R.string.sheet_pages), LucideIcons.LayoutGrid, section = page, trail = MenuTrail.Chevron) { ctl.pagesOpen = true })
        add(com.chethan616.clearpdf.ui.glass.GlassMenuItem(stringResource(R.string.sheet_bookmarks_contents), LucideIcons.Bookmark, section = page, trail = MenuTrail.Chevron) { ctl.sheet = ViewerSheet.Bookmarks })
        if (doc.info.attachments > 0u) add(com.chethan616.clearpdf.ui.glass.GlassMenuItem(stringResource(R.string.sheet_attachments), LucideIcons.Paperclip, section = page, trail = MenuTrail.Chevron) { ctl.sheet = ViewerSheet.Attachments })
        if (!doc.isOffice) {
            if (doc.info.allowsCopying) add(com.chethan616.clearpdf.ui.glass.GlassMenuItem(stringResource(R.string.export_highlights), LucideIcons.FileText, section = page, trail = MenuTrail.Chevron) { ctl.sheet = ViewerSheet.ExportHighlights })
            add(com.chethan616.clearpdf.ui.glass.GlassMenuItem(stringResource(R.string.sheet_comment_list), LucideIcons.MessagesSquare, section = page, trail = MenuTrail.Chevron) { ctl.sheet = ViewerSheet.Comments })
            add(com.chethan616.clearpdf.ui.glass.GlassMenuItem(stringResource(R.string.sign_signatures), LucideIcons.ShieldCheck, section = page, trail = MenuTrail.Chevron) { ctl.sheet = ViewerSheet.Signatures })
        }
        // how it reads
        add(com.chethan616.clearpdf.ui.glass.GlassMenuItem(stringResource(R.string.sheet_night_mode), LucideIcons.Moon, section = reading, trail = MenuTrail.Switch(ctl.nightMode)) { vm.setNightMode(doc, !ctl.nightMode) })
        add(com.chethan616.clearpdf.ui.glass.GlassMenuItem(stringResource(R.string.sheet_view_settings), LucideIcons.Glasses, section = reading, trail = MenuTrail.Chevron) { ctl.sheet = ViewerSheet.ViewSettings })
        // the file itself: what the bar cannot hold
        if (QuickTool.Print in layout.header) add(com.chethan616.clearpdf.ui.glass.GlassMenuItem(stringResource(R.string.sheet_print), LucideIcons.Printer, section = file) { vm.print(doc) })
        if (doc.isOffice) {
            if (QuickTool.ExportPdf in layout.header) add(com.chethan616.clearpdf.ui.glass.GlassMenuItem(stringResource(R.string.office_export_pdf), LucideIcons.FilePdf, section = file) { vm.exportOffice(doc, "pdf") })
            if (QuickTool.SaveAs in layout.header) add(com.chethan616.clearpdf.ui.glass.GlassMenuItem(stringResource(R.string.office_save_as), LucideIcons.SaveAs, section = file, trail = MenuTrail.Chevron) { ctl.sheet = ViewerSheet.SaveAs })
        } else {
            add(com.chethan616.clearpdf.ui.glass.GlassMenuItem(stringResource(R.string.common_save_copy), LucideIcons.Copy, section = file) { vm.saveCopyAs(doc) })
            // the rest of the tools (Export, Compress, Combine, Protect, Create PDF) live in the
            // dock's own More list, each under its group
        }
        doc.info.undo?.let { label -> add(com.chethan616.clearpdf.ui.glass.GlassMenuItem(stringResource(R.string.sheet_undo_action, label), LucideIcons.Undo2) { vm.undo(doc) }) }
        doc.info.redo?.let { label -> add(com.chethan616.clearpdf.ui.glass.GlassMenuItem(stringResource(R.string.sheet_redo_action, label), LucideIcons.Redo2) { vm.redo(doc) }) }
    }
    if (fromButton) {
        com.chethan616.clearpdf.ui.glass.MorphButtonSurface(anchor, open = true, onDismiss = { ctl.sheet = ViewerSheet.None }, onGone = onGone, items = items) {
            com.chethan616.clearpdf.ui.glass.GlassIcon(LucideIcons.Ellipsis, null, Modifier.size(21.dp))
        }
    } else {
        com.chethan616.clearpdf.ui.glass.GlassMenu(anchor, { ctl.sheet = ViewerSheet.None }, items)
    }
}

/** A PDF as a little paper in a sheet's header: grey lines and the red PDF corner. */
@Composable
private fun DocGlyph() {
    Box(
        Modifier.size(38.dp, 46.dp).graphicsLayer { shadowElevation = 3.dp.toPx(); shape = RoundedRectangle(7.dp); clip = true }.background(Color.White)
            .padding(horizontal = 7.dp, vertical = 8.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            repeat(4) { k -> Box(Modifier.fillMaxWidth(if (k == 3) 0.6f else 1f).height(2.5.dp).clip(Capsule).background(Color(0xFF17141F).copy(alpha = 0.14f))) }
        }
        Box(Modifier.align(Alignment.BottomEnd).clip(RoundedRectangle(3.dp)).background(Candy.Tomato).padding(horizontal = 3.dp, vertical = 1.dp)) {
            Text("PDF", color = Color.White, fontSize = 7.sp, style = ClearType.Eyebrow.copy(letterSpacing = 0.3.sp, fontSize = 7.sp, lineHeight = 8.sp))
        }
    }
}

/** One of More's big tiles: a candy glyph over its name, on a white cell. */
@Composable
private fun androidx.compose.foundation.layout.RowScope.ActionTile(icon: ImageVector, label: String, accent: Color, onClick: () -> Unit) {
    val c = clear
    Column(
        Modifier.weight(1f).height(78.dp).clip(RoundedRectangle(20.dp))
            .background(if (c.dark) Color.White.copy(alpha = 0.075f) else Color.White.copy(alpha = 0.66f))
            .pressable(onClick, pressedScale = 0.95f).padding(horizontal = 4.dp).semantics { contentDescription = label },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(icon, null, tint = accent, modifier = Modifier.size(23.dp))
        Spacer(Modifier.height(6.dp))
        Text(label, style = ClearType.Caption.copy(fontSize = 11.5.sp, lineHeight = 14.sp), color = c.ink, maxLines = 2, textAlign = TextAlign.Center, overflow = TextOverflow.Ellipsis)
    }
}

/** When the file was modified: the time today, [yesterday] ("Yesterday"), else the date. */
internal fun modifiedLabel(t: Long, yesterday: String, now: Long = System.currentTimeMillis()): String {
    fun day(ms: Long) = java.util.Calendar.getInstance().apply { timeInMillis = ms }.let { it.get(java.util.Calendar.YEAR) * 400 + it.get(java.util.Calendar.DAY_OF_YEAR) }
    val d = Date(t)
    val today = day(now)
    val dayBefore = day(now - 24L * 3600 * 1000)
    return when (day(t)) {
        today -> DateFormat.getTimeInstance(DateFormat.SHORT).format(d)
        dayBefore -> yesterday
        else -> DateFormat.getDateInstance(DateFormat.MEDIUM).format(d)
    }
}

/** View settings: Continuous, Single page, Reading Mode, then the Night Mode switch. */
@Composable
fun ViewSettingsSheet(vm: AppViewModel, doc: OpenDocument) {
    val ctl = doc.controller
    PdfSheet(onDismiss = { ctl.sheet = ViewerSheet.None }) {
        SheetBackHeader(stringResource(R.string.sheet_view_settings), onBack = { ctl.sheet = ViewerSheet.None })
        Column(Modifier.verticalScroll(rememberScrollState())) {
            // how the pages run, as three cards to choose from (the chosen one lit in blue)
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LayoutChoice(LucideIcons.GalleryVerticalEnd, stringResource(R.string.sheet_continuous), doc.viewer.mode == PageMode.Continuous && !vm.twoPages && !vm.readingMode) {
                    vm.setPageMode(doc, PageMode.Continuous)
                    vm.setTwoPages(doc, false)
                    ctl.sheet = ViewerSheet.None
                }
                LayoutChoice(LucideIcons.File, stringResource(R.string.sheet_single_page), doc.viewer.mode == PageMode.SinglePage && !vm.readingMode) {
                    vm.setPageMode(doc, PageMode.SinglePage)
                    ctl.sheet = ViewerSheet.None
                }
                LayoutChoice(LucideIcons.Columns2, stringResource(R.string.sheet_two_pages), doc.viewer.mode == PageMode.Continuous && vm.twoPages && !vm.readingMode) {
                    // two pages side by side, scrolled together like an open book; chosen again, one column
                    val on = !(vm.twoPages && doc.viewer.mode == PageMode.Continuous)
                    vm.setPageMode(doc, PageMode.Continuous)
                    vm.setTwoPages(doc, on)
                    ctl.sheet = ViewerSheet.None
                }
                LayoutChoice(LucideIcons.BookOpenText, stringResource(R.string.sheet_reading_mode), vm.readingMode) {
                    ctl.sheet = ViewerSheet.None
                    vm.openReadingMode(doc)
                }
            }
            // where the bars sit: beside the page, never over it, or floating over it
            Text(
                stringResource(R.string.sheet_toolbars), style = ClearType.Label, color = clear.inkSoft,
                modifier = Modifier.padding(start = 24.dp, top = 12.dp, bottom = 6.dp),
            )
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LayoutChoice(LucideIcons.BarsBesidePage, stringResource(R.string.sheet_bars_beside), !vm.barsOverPage) { vm.updateBarsOverPage(false) }
                LayoutChoice(LucideIcons.Layers, stringResource(R.string.sheet_bars_over), vm.barsOverPage) { vm.updateBarsOverPage(true) }
            }
            Spacer(Modifier.height(6.dp))
            SheetSection {
                // Keep this sheet mounted while the page inversion changes so the switch's touch
                // sequence cannot race a disappearing parent surface.
                SheetRow(
                    LucideIcons.Moon,
                    stringResource(R.string.sheet_night_mode),
                    { vm.setNightMode(doc, !ctl.nightMode) },
                    tint = Candy.Grape,
                    trailingInteractive = true,
                ) {
                    PdfSwitch(ctl.nightMode, { vm.setNightMode(doc, it) })
                }
                val brightness = vm.readerBrightness
                val label = stringResource(R.string.sheet_lock_brightness)
                val toggle = { vm.updateReaderBrightness(if (brightness == null) 0.5f else null) }
                SheetRow(LucideIcons.Sun, label, toggle, tint = Candy.Tangerine, trailingInteractive = true) {
                    PdfSwitch(brightness != null, { toggle() })
                }
                if (brightness != null) {
                    val brightnessLabel = stringResource(R.string.gm_brightness)
                    com.chethan616.clearpdf.ui.glass.GlassSlider(
                        brightness, vm::updateReaderBrightness,
                        Modifier.padding(horizontal = 24.dp, vertical = 6.dp).heightIn(min = 44.dp).semantics {
                            contentDescription = brightnessLabel
                            progressBarRangeInfo = ProgressBarRangeInfo(brightness, 0.05f..1f)
                            setProgress { vm.updateReaderBrightness(it); true }
                        },
                        range = 0.05f..1f,
                    )
                }
            }
            Spacer(Modifier.height(14.dp))
        }
    }
}

/** A way for the pages to run: a card with its glyph and name; the chosen one is lit in blue. */
@Composable
private fun androidx.compose.foundation.layout.RowScope.LayoutChoice(icon: ImageVector, label: String, chosen: Boolean, onClick: () -> Unit) {
    val c = clear
    val fill by androidx.compose.animation.animateColorAsState(
        if (chosen) Candy.Sky.copy(alpha = if (c.dark) 0.30f else 0.16f) else if (c.dark) Color.White.copy(alpha = 0.075f) else Color.White.copy(alpha = 0.66f),
        com.chethan616.clearpdf.ui.glass.Fluid.quick(), label = "layoutChoice",
    )
    Column(
        Modifier.weight(1f).height(96.dp).clip(RoundedRectangle(22.dp)).background(fill)
            .border(1.5.dp, if (chosen) Candy.Sky else Color.Transparent, RoundedRectangle(22.dp))
            .pressable(onClick, pressedScale = 0.95f).padding(8.dp).semantics { contentDescription = label },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(icon, null, tint = if (chosen) Candy.Sky else c.inkSoft, modifier = Modifier.size(26.dp))
        Spacer(Modifier.height(8.dp))
        // a one-word name ("Continuous") shrinks to fit its line rather than break mid-word
        androidx.compose.foundation.text.BasicText(
            label,
            style = ClearType.Label.copy(fontSize = 12.5.sp, color = if (chosen) Candy.Sky else c.ink, textAlign = TextAlign.Center),
            maxLines = if (' ' in label.trim()) 2 else 1,
            autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(minFontSize = 9.sp, maxFontSize = 12.5.sp),
        )
    }
}

/** Bookmarks & Table of Contents: the outline, one level at a time, and the reader's own bookmarks. */
@Composable
fun BookmarksSheet(vm: AppViewModel, doc: OpenDocument) {
    val c = pdfColors
    val ctl = doc.controller
    var outline by remember { mutableStateOf<List<OutlineEntry>?>(null) }
    LaunchedEffect(doc.info.generation) { outline = vm.outline(doc) }
    val hasOutline = doc.info.hasOutline
    var tab by remember { mutableStateOf(if (hasOutline) 0 else 1) }
    // the outline level shown: the index of its parent entry (-1: the top level)
    var parent by remember { mutableStateOf(-1) }
    var renaming by remember { mutableStateOf<Int?>(null) }
    PdfSheet(onDismiss = { ctl.sheet = ViewerSheet.None }, maxHeightFraction = 0.69f, fill = true) {
        SheetBackHeader(stringResource(R.string.sheet_bookmarks_contents), onBack = { ctl.sheet = ViewerSheet.None })
        // Contents | Bookmarks: the glass segmented control
        com.chethan616.clearpdf.ui.glass.GlassTabs(
            listOf(
                com.chethan616.clearpdf.ui.glass.GlassTab(stringResource(R.string.sheet_tab_contents), accent = Candy.Sky),
                com.chethan616.clearpdf.ui.glass.GlassTab(stringResource(R.string.sheet_tab_bookmarks), accent = Candy.Tangerine),
            ),
            selected = tab, onSelect = { tab = it },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp),
            height = 46.dp,
        )
        Spacer(Modifier.height(8.dp))
        if (tab == 0) {
            val all = outline
            when {
                all == null -> Text("…", color = c.textSecondary, modifier = Modifier.padding(20.dp))
                all.isEmpty() -> Text(stringResource(R.string.sheet_no_contents), color = c.textSecondary, fontSize = 15.sp, modifier = Modifier.padding(20.dp))
                else -> {
                    val level = if (parent < 0) 0u else all[parent].level + 1u
                    val start = parent + 1
                    // the entries of this level under `parent`: until the level rises back above it
                    val entries = buildList {
                        var i = start
                        while (i < all.size) {
                            val e = all[i]
                            if (e.level < level) break
                            if (e.level == level) add(i)
                            i++
                        }
                    }
                    LazyColumn(Modifier.weight(1f).padding(horizontal = 12.dp).clip(RoundedRectangle(22.dp)).background(cellFill())) {
                        if (parent >= 0) {
                            item {
                                Row(
                                    Modifier.fillMaxWidth().pressable({ parent = parentOf(all, parent) }, pressedScale = 0.985f).padding(horizontal = 12.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    SheetCircleButton(LucideIcons.ChevronLeft, stringResource(R.string.sheet_up_level), { parent = parentOf(all, parent) }, size = 32.dp)
                                    Spacer(Modifier.width(12.dp))
                                    Text(all[parent].title, style = ClearType.BodyStrong.copy(fontSize = 16.sp), color = clear.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                        items(entries) { i ->
                            val e = all[i]
                            Row(
                                Modifier.fillMaxWidth().pressable({
                                    e.page?.let { p ->
                                        ctl.rememberJump(doc.viewer.currentPage)
                                        doc.viewer.goToPage(p.toInt())
                                        ctl.sheet = ViewerSheet.None
                                    }
                                }, pressedScale = 0.985f).padding(start = 18.dp, end = 10.dp).heightIn(min = 50.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(e.title, style = ClearType.Body.copy(fontSize = 16.sp), color = clear.ink, modifier = Modifier.weight(1f).padding(vertical = 10.dp), maxLines = 3, overflow = TextOverflow.Ellipsis)
                                e.page?.let { Text((it.toInt() + 1).toString(), style = ClearType.Label, color = clear.inkSoft, modifier = Modifier.padding(horizontal = 6.dp)) }
                                if (e.children > 0u) SheetCircleButton(LucideIcons.ChevronRight, stringResource(R.string.sheet_expand_entry, e.title), { parent = i }, size = 32.dp)
                            }
                        }
                    }
                }
            }
        } else {
            val list = vm.bookmarks.list(doc)
            if (list.isEmpty()) {
                Column(Modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.size(56.dp).clip(RoundedRectangle(18.dp)).background(Candy.Tangerine), contentAlignment = Alignment.Center) {
                        Icon(LucideIcons.Bookmark, null, tint = Color.White, modifier = Modifier.size(26.dp))
                    }
                    Spacer(Modifier.height(14.dp))
                    Text(stringResource(R.string.sheet_bookmarks_empty), style = ClearType.Body, color = clear.inkSoft, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(16.dp))
                    com.chethan616.clearpdf.ui.glass.GlassPill(onClick = { vm.toggleBookmark(doc) }, tint = Candy.Tangerine, height = 44.dp) {
                        Text(stringResource(R.string.sheet_add_a_bookmark), style = ClearType.BodyStrong, color = Color.White)
                    }
                }
            } else {
                LazyColumn(Modifier.weight(1f).padding(horizontal = 12.dp).clip(RoundedRectangle(22.dp)).background(cellFill())) {
                    items(list.size) { i ->
                        val b = list[i]
                        UserBookmarkRow(
                            name = b.name,
                            page = b.page,
                            renaming = renaming == i,
                            onOpen = {
                                ctl.rememberJump(doc.viewer.currentPage)
                                doc.viewer.goToPage(b.page)
                                ctl.sheet = ViewerSheet.None
                            },
                            onRename = { renaming = i },
                            onRenamed = { name ->
                                renaming = null
                                if (name.isBlank()) vm.tell(text(R.string.sheet_bookmark_name_invalid)) else vm.bookmarks.rename(doc, b, name.trim())
                            },
                            onDelete = { vm.bookmarks.remove(doc, b); vm.tell(text(R.string.sheet_bookmark_removed, b.name)) },
                            onDeleteAll = { vm.confirmDeleteAllBookmarks = doc },
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

private fun parentOf(all: List<OutlineEntry>, i: Int): Int {
    val level = all[i].level
    if (level == 0u) return -1
    var k = i - 1
    while (k >= 0 && all[k].level >= level) k--
    return k
}

/** The white cell rows sit in on a sheet. */
@Composable
private fun cellFill(): Color = if (clear.dark) Color.White.copy(alpha = 0.075f) else Color.White.copy(alpha = 0.66f)

@Composable
private fun UserBookmarkRow(name: String, page: Int, renaming: Boolean, onOpen: () -> Unit, onRename: () -> Unit, onRenamed: (String) -> Unit, onDelete: () -> Unit, onDeleteAll: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    var anchor by remember { mutableStateOf(androidx.compose.ui.geometry.Rect.Zero) }
    var text by remember(renaming) { mutableStateOf(name) }
    // a long press opens Rename / Delete / Delete all, as the reference's list does
    Row(
        Modifier.fillMaxWidth().onGloballyPositioned { anchor = it.boundsInWindow() }
            .pressable(onOpen, onLongClick = { menu = true }, enabled = !renaming, pressedScale = 0.985f)
            .padding(start = 14.dp, end = 14.dp).heightIn(min = 54.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(30.dp).clip(RoundedRectangle(9.dp)).background(Candy.Tangerine), contentAlignment = Alignment.Center) {
            Icon(LucideIcons.Bookmark, null, tint = Color.White, modifier = Modifier.size(16.dp))
        }
        Spacer(Modifier.width(14.dp))
        if (renaming) {
            com.chethan616.clearpdf.ui.PdfField(
                text, { text = it }, stringResource(R.string.common_rename), modifier = Modifier.weight(1f),
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Done),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { onRenamed(text) }),
            )
        } else {
            Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                Text(name, style = ClearType.Body.copy(fontSize = 16.sp), color = clear.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(stringResource(R.string.sheet_page, page + 1), style = ClearType.Caption.copy(fontSize = 12.sp), color = clear.inkSoft)
            }
        }
    }
    if (menu) {
        com.chethan616.clearpdf.ui.glass.GlassMenu(
            anchor, { menu = false },
            listOf(
                com.chethan616.clearpdf.ui.glass.GlassMenuItem(stringResource(R.string.common_rename), LucideIcons.PenLine, onClick = onRename),
                com.chethan616.clearpdf.ui.glass.GlassMenuItem(stringResource(R.string.common_delete), LucideIcons.Trash2, destructive = true, onClick = onDelete),
                com.chethan616.clearpdf.ui.glass.GlassMenuItem(stringResource(R.string.sheet_delete_all), LucideIcons.BookmarkMinus, destructive = true, onClick = onDeleteAll),
            ),
        )
    }
}

/** Attachments: the embedded files; a PDF opens in the viewer, anything else in another app. */
@Composable
fun AttachmentsSheet(vm: AppViewModel, doc: OpenDocument) {
    val ctl = doc.controller
    var list by remember { mutableStateOf<List<AttachmentInfo>>(emptyList()) }
    LaunchedEffect(doc.info.generation) { list = vm.attachments(doc) }
    // the document's own files, as the reference lists them (a comment's file is opened from the comment)
    val files = list.filter { !it.onPage }
    PdfSheet(onDismiss = { ctl.sheet = ViewerSheet.None }, maxHeightFraction = 0.7f) {
        SheetBackHeader(stringResource(R.string.sheet_attachments), onBack = { ctl.sheet = ViewerSheet.None })
        LazyColumn(Modifier.padding(horizontal = 12.dp).clip(RoundedRectangle(22.dp)).background(cellFill())) {
            items(files) { a ->
                SheetRow(LucideIcons.FileText, a.name, { ctl.sheet = ViewerSheet.None; vm.openAttachment(doc, a.name) }, tint = Candy.Grape, chevron = true)
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

fun formatSize(bytes: Long): String = when {
    bytes < 1024 -> plural(R.plurals.sheet_size_bytes, bytes.toInt(), bytes)
    bytes < 1024 * 1024 -> text(R.string.sheet_size_kb, bytes / 1024.0)
    else -> text(R.string.sheet_size_mb, bytes / 1024.0 / 1024.0)
}

/** `D:20261011143000+02'00'` (or plain text) as a short local date. */
fun pdfDateLabel(s: String?): String? {
    if (s == null) return null
    val t = pdfDateMillis(s) ?: return s.takeIf { it.isNotBlank() }
    return DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(t))
}

/**
 * The moment a PDF date names (`D:20261011171900Z`, `D:20261011171900-06'00'`, the engine's
 * `2026-10-11 17:19`, or a certificate's `2031.10.19 13:59:58 UTC`).
 */
fun pdfDateMillis(s: String?): Long? {
    if (s == null) return null
    val m = Regex("""(\d{4})[-/.]?(\d{2})?[-/.]?(\d{2})?[ T]?(\d{2})?:?(\d{2})?:?(\d{2})? ?(Z|UTC|[+-]\d{2}'?\d{2}'?)?""").find(s) ?: return null
    val g = m.groupValues
    // with a time zone the moment is exact and shows in the phone's local time; without one, as written
    val tz = g[7]
    val zone = when {
        tz.isEmpty() -> java.util.TimeZone.getDefault()
        tz == "Z" || tz == "UTC" -> java.util.TimeZone.getTimeZone("UTC")
        else -> java.util.TimeZone.getTimeZone("GMT" + tz.substring(0, 3) + ":" + tz.filter { it.isDigit() }.drop(2).padEnd(2, '0').take(2))
    }
    val cal = java.util.Calendar.getInstance(zone)
    cal.clear()
    cal.set(g[1].toInt(), (g[2].ifEmpty { "1" }.toInt() - 1), g[3].ifEmpty { "1" }.toInt(), g[4].ifEmpty { "0" }.toInt(), g[5].ifEmpty { "0" }.toInt(), g[6].ifEmpty { "0" }.toInt())
    return cal.timeInMillis
}

/**
 * A tool tile of More tools, as an app icon on a home screen: the tool's glyph white on a rounded
 * square of its own colour (lighter at the top), its name under it.
 */
@Composable
private fun ToolTile(icon: ImageVector, label: String, tint: Color, modifier: Modifier = Modifier, onClick: () -> Unit) {
    ToolTileFace(icon, label, tint, modifier.pressable(onClick, pressedScale = 0.92f).semantics { contentDescription = label })
}

/** A tool's tile as More tools draws it: its hue's rounded square with the glyph in white, its name under it. */
@Composable
internal fun ToolTileFace(icon: ImageVector, label: String, tint: Color, modifier: Modifier = Modifier) {
    Column(
        modifier.padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.size(54.dp).clip(RoundedRectangle(16.dp))
                .background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(androidx.compose.ui.graphics.lerp(tint, Color.White, 0.18f), tint))),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, tint = Color.White, modifier = Modifier.size(27.dp))
        }
        Spacer(Modifier.height(8.dp))
        Text(label, style = ClearType.Caption.copy(fontSize = 11.5.sp, lineHeight = 14.sp), color = menuInk(), textAlign = TextAlign.Center, maxLines = 2, modifier = Modifier.padding(horizontal = 2.dp))
    }
}

internal fun tileBackground(tint: Color, dark: Boolean): Color =
    if (dark) Color(tint.red * 0.22f + 0.07f, tint.green * 0.22f + 0.07f, tint.blue * 0.22f + 0.09f) else Color(tint.red * 0.12f + 0.88f, tint.green * 0.12f + 0.88f, tint.blue * 0.12f + 0.88f)

/** The tool colours of More tools and the Tools tab (each tool its own hue). */
object ToolHues {
    val combine = Color(0xFF8F8CF5)
    val compress = Color(0xFF3CC8C2)
    val protect = Color(0xFF8F8CF5)
    val organize = Color(0xFF9FD848)
    val crop = Color(0xFF6E9BF2)
    val ocr = Color(0xFF5BCB6B)
    val create = Color(0xFFF2615C)
    val text = Color(0xFFF2A93B)
    val scan = Color(0xFF3CC8C2)
    val read = Color(0xFF6E9BF2)
    val edit = Color(0xFFEC5BA6)
    val export = Color(0xFFF2615C)
    val sign = Color(0xFF9B7CF2)
    val comment = Color(0xFFF2A93B)
    val redact = Color(0xFFF2615C)
}

/** Save as: the formats the document's engine writes, each saved to Downloads. */
/**
 * What the document is, as a card about it: its first page and name up top with what kind of file it
 * is; four tiles for pages, size, page size and where it lives; what it says about itself (title,
 * author, what made it); and three badges for its password, signature and accessibility.
 */
@Composable
fun DocumentInfoSheet(vm: AppViewModel, doc: OpenDocument) {
    val ctl = doc.controller
    val c = pdfColors
    val info = doc.info
    val context = androidx.compose.ui.platform.LocalContext.current
    val location = remember(doc.source) { doc.source?.toString()?.let { vm.locationOfDocument(it) } }
    // "PDF 1.7", "DOCX": the file's own kind, never the shelf's plural
    val (badge, badgeColor) = com.chethan616.clearpdf.ui.desk.kindBadge(info.name)
    val kind = badge.ifBlank { "PDF" } + (if (info.pdfVersion.isNotBlank() && !doc.isOffice) " " + info.pdfVersion else "")
    val first = info.pages.firstOrNull()
    val thumb = remember(doc.source) {
        doc.source?.let { u -> if (u.scheme == "file") u.path else u.toString() }
    }
    PdfSheet(onDismiss = { ctl.sheet = ViewerSheet.None }, maxHeightFraction = 0.86f) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            // the document: its first page, a little turned, its name and kind
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 6.dp, bottom = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                com.chethan616.clearpdf.ui.desk.PaperThumb(vm, thumb, 66.dp, 86.dp, tilt = -3f, corner = 8.dp, name = info.name)
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text(doc.title, style = ClearType.Title.copy(fontSize = 19.sp, lineHeight = 24.sp), color = c.text, maxLines = 3, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        InfoChip(kind, badgeColor)
                        if (info.encrypted) InfoChip(stringResource(R.string.info_protected), Candy.Grape)
                    }
                }
                com.chethan616.clearpdf.ui.glass.GlassCircle(onClick = { ctl.sheet = ViewerSheet.None }, size = 38.dp, label = stringResource(R.string.ui_close_sheet)) {
                    com.chethan616.clearpdf.ui.glass.GlassIcon(LucideIcons.X, null, Modifier.size(18.dp))
                }
            }
            // the numbers, as tiles
            val tiles = buildList {
                add(Triple(LucideIcons.FileText, stringResource(if (doc.isSlides) R.string.info_slides else R.string.info_pages), doc.pageCount.toString()))
                add(Triple(LucideIcons.FileArchive, stringResource(R.string.info_size), android.text.format.Formatter.formatShortFileSize(context, info.fileSize.toLong())))
                if (first != null && !doc.isSheets) add(Triple(LucideIcons.Crop, stringResource(R.string.info_page_size), pageSizeName(first.width, first.height)))
                if (!location.isNullOrBlank()) add(Triple(LucideIcons.FolderOpen, stringResource(R.string.info_where), location))
            }
            Column(Modifier.padding(horizontal = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                tiles.chunked(2).forEach { pair ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        pair.forEach { (icon, label, value) -> InfoTile(icon, label, value, Modifier.weight(1f)) }
                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
            // what the file says about itself
            val about = listOf(
                stringResource(R.string.info_title) to info.title,
                stringResource(R.string.info_author) to info.author,
                stringResource(R.string.info_subject) to info.subject,
                stringResource(R.string.info_keywords) to info.keywords,
                stringResource(R.string.info_creator) to info.creator,
                stringResource(R.string.info_producer) to info.producer?.let(::madeBy),
            ).filter { !it.second.isNullOrBlank() }
            if (about.isNotEmpty()) {
                Spacer(Modifier.height(18.dp))
                Text(stringResource(R.string.info_about).uppercase(), style = ClearType.Eyebrow, color = c.textSecondary, modifier = Modifier.padding(horizontal = 22.dp))
                Spacer(Modifier.height(6.dp))
                Column(Modifier.padding(horizontal = 14.dp).fillMaxWidth().clip(com.chethan616.clearpdf.ui.glass.RoundedRectangle(20.dp)).background(c.text.copy(alpha = 0.05f))) {
                    about.forEachIndexed { i, (label, value) ->
                        if (i > 0) Box(Modifier.padding(start = 16.dp).fillMaxWidth().height(1.dp).background(c.text.copy(alpha = 0.07f)))
                        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.Top) {
                            Text(label, style = ClearType.Label, color = c.textSecondary, modifier = Modifier.weight(0.38f))
                            Text(value.orEmpty(), style = ClearType.Body, color = c.text, modifier = Modifier.weight(0.62f), textAlign = TextAlign.End)
                        }
                    }
                }
            }
            // three yes / no facts as badges
            Spacer(Modifier.height(16.dp))
            Row(Modifier.padding(horizontal = 14.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FactBadge(LucideIcons.FileLock2, stringResource(R.string.info_protected), info.encrypted, Modifier.weight(1f))
                if (!doc.isOffice) {
                    FactBadge(LucideIcons.Signature, stringResource(R.string.info_signed), info.signed, Modifier.weight(1f))
                    FactBadge(LucideIcons.Accessibility, stringResource(R.string.info_tagged_short), info.tagged, Modifier.weight(1f))
                }
            }
            if (!doc.isOffice && (info.fields > 0u || info.attachments > 0u)) {
                Spacer(Modifier.height(8.dp))
                Row(Modifier.padding(horizontal = 14.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (info.fields > 0u) InfoTile(LucideIcons.FilePenLine, stringResource(R.string.info_fields), info.fields.toString(), Modifier.weight(1f))
                    if (info.attachments > 0u) InfoTile(LucideIcons.Paperclip, stringResource(R.string.info_attachments), info.attachments.toString(), Modifier.weight(1f))
                }
            }
            Spacer(Modifier.height(18.dp))
        }
    }
}

/** What made a file, as people know it: files the app made before it was renamed say PdfCraft. */
private fun madeBy(producer: String): String = if (producer.trim().equals("PdfCraft", ignoreCase = true)) "Artefact" else producer

/** A page size by its paper name when it is one (A4, Letter …), else in millimetres. */
private fun pageSizeName(w: Float, h: Float): String {
    val (a, b) = if (w <= h) w to h else h to w
    fun near(x: Float, y: Float) = kotlin.math.abs(a - x) < 3f && kotlin.math.abs(b - y) < 3f
    val paper = when {
        near(595f, 842f) -> "A4"
        near(420f, 595f) -> "A5"
        near(842f, 1191f) -> "A3"
        near(612f, 792f) -> "Letter"
        near(612f, 1008f) -> "Legal"
        else -> null
    }
    val mm = "%.0f × %.0f mm".format(w / 72f * 25.4f, h / 72f * 25.4f)
    return if (paper != null) "$paper · $mm" else mm
}

/** A small coloured capsule with a word (the file's kind). */
@Composable
private fun InfoChip(text: String, color: Color) {
    Box(Modifier.clip(com.chethan616.clearpdf.ui.glass.Capsule).background(color.copy(alpha = 0.16f)).padding(horizontal = 10.dp, vertical = 4.dp)) {
        Text(text, style = ClearType.Label.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold), color = color)
    }
}

/** A number about the document: a glyph, what it is, and its value large. */
@Composable
private fun InfoTile(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, value: String, modifier: Modifier) {
    val c = pdfColors
    Column(modifier.clip(com.chethan616.clearpdf.ui.glass.RoundedRectangle(20.dp)).background(c.text.copy(alpha = 0.05f)).padding(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = c.textSecondary, modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(6.dp))
            Text(label, style = ClearType.Caption, color = c.textSecondary, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        }
        Spacer(Modifier.height(6.dp))
        Text(value, style = ClearType.BodyStrong.copy(fontSize = 17.sp), color = c.text, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
    }
}

/** A yes / no fact: lit mint with a tick when it holds, faint with a dash when it doesn't. */
@Composable
private fun FactBadge(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, on: Boolean, modifier: Modifier) {
    val c = pdfColors
    val tint = if (on) Candy.Mint else c.textSecondary
    Column(
        modifier.clip(com.chethan616.clearpdf.ui.glass.RoundedRectangle(18.dp)).background(if (on) Candy.Mint.copy(alpha = 0.14f) else c.text.copy(alpha = 0.04f)).padding(vertical = 12.dp, horizontal = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(contentAlignment = Alignment.BottomEnd) {
            Icon(icon, null, tint = tint, modifier = Modifier.size(22.dp))
            Box(Modifier.offset(x = 6.dp, y = 4.dp).size(14.dp).clip(androidx.compose.foundation.shape.CircleShape).background(if (on) Candy.Mint else c.textSecondary.copy(alpha = 0.5f)), contentAlignment = Alignment.Center) {
                Icon(if (on) LucideIcons.Check else LucideIcons.Minus, null, tint = Color.White, modifier = Modifier.size(10.dp))
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(label, style = ClearType.Caption, color = if (on) c.text else c.textSecondary, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, textAlign = TextAlign.Center)
    }
}

/** The speaker notes of the slide in view. */
@Composable
fun SlideNotesSheet(vm: AppViewModel, doc: OpenDocument) {
    val ctl = doc.controller
    val c = pdfColors
    val page = doc.viewer.currentPage
    var notes by remember(page) { mutableStateOf<String?>(null) }
    LaunchedEffect(page, doc.id) { notes = vm.engine?.let { e -> runCatching { e.command { slideNotes(doc.id, page.toUInt()) } }.getOrNull() }.orEmpty() }
    PdfSheet(onDismiss = { ctl.sheet = ViewerSheet.None }, maxHeightFraction = 0.6f) {
        SheetHeader(stringResource(R.string.office_slide_notes), subtitle = stringResource(R.string.office_slide_n, page + 1), onBack = { ctl.sheet = ViewerSheet.More })
        val text = notes
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 22.dp, vertical = 8.dp)) {
            if (text.isNullOrBlank()) Text(stringResource(R.string.office_slide_notes_none), color = c.textSecondary, fontSize = 15.sp)
            else Text(text, color = c.text, fontSize = 16.sp)
        }
        Spacer(Modifier.height(10.dp))
    }
}

@Composable
fun ExportHighlightsSheet(vm: AppViewModel, doc: OpenDocument) {
    var notes by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    PdfSheet(onDismiss = { doc.controller.sheet = ViewerSheet.None }) {
        SheetTitle(stringResource(R.string.export_highlights))
        SheetSection {
            SheetRow(null, stringResource(R.string.export_highlight_notes), { notes = !notes }, trailingInteractive = true) {
                PdfSwitch(notes, { notes = it })
            }
            for (markdown in listOf(false, true)) {
                SheetRow(LucideIcons.FileText, stringResource(if (markdown) R.string.export_highlight_md else R.string.export_highlight_txt), {
                    doc.controller.sheet = ViewerSheet.None
                    vm.saveHighlights(doc, markdown, notes)
                })
            }
        }
    }
}

@Composable
fun SaveAsSheet(vm: AppViewModel, doc: OpenDocument) {
    val ctl = doc.controller
    var formats by remember { mutableStateOf<List<String>>(emptyList()) }
    LaunchedEffect(doc.id) { formats = vm.engine?.let { e -> runCatching { e.command { exportFormats(doc.id) } }.getOrNull() }.orEmpty() }
    PdfSheet(onDismiss = { ctl.sheet = ViewerSheet.None }) {
        SheetTitle(stringResource(R.string.office_save_as))
        SheetSection {
            for (f in formats) SheetRow(if (f == "pdf") LucideIcons.FilePdf else LucideIcons.FileText, stringResource(R.string.office_format, formatName(f), f.uppercase()), {
                ctl.sheet = ViewerSheet.None
                vm.exportOffice(doc, f)
            }, tint = Candy.Sky)
        }
        Spacer(Modifier.height(10.dp))
    }
}

/** A format's name as people know it. */
@Composable
private fun formatName(f: String): String = stringResource(
    when (f) {
        "pdf" -> R.string.format_pdf
        "docx" -> R.string.format_docx
        "odt" -> R.string.format_odt
        "rtf" -> R.string.format_rtf
        "html" -> R.string.format_html
        "md" -> R.string.format_md
        "txt" -> R.string.format_txt
        "pptx" -> R.string.format_pptx
        "xlsx" -> R.string.format_xlsx
        "csv" -> R.string.format_csv
        else -> R.string.format_other
    },
)

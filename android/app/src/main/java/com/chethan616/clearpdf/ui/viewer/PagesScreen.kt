package com.chethan616.clearpdf.ui.viewer

import com.chethan616.clearpdf.plural
import com.chethan616.clearpdf.text
import com.chethan616.clearpdf.ui.largeScreenColumn
import com.chethan616.clearpdf.ui.glass.flatWash
import com.chethan616.clearpdf.ui.safeTopPadding
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridItemInfo
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.chethan616.clearpdf.R
import com.chethan616.clearpdf.engine.toBitmap
import com.chethan616.clearpdf.ui.AppViewModel
import com.chethan616.clearpdf.ui.ConfirmRequest
import com.chethan616.clearpdf.ui.LucideIcons
import com.chethan616.clearpdf.ui.OpenDocument
import com.chethan616.clearpdf.ui.PdfSheet
import com.chethan616.clearpdf.ui.SheetRow
import com.chethan616.clearpdf.ui.SheetTitle
import com.chethan616.clearpdf.ui.glass.Feel
import com.chethan616.clearpdf.ui.glass.glassBar
import com.chethan616.clearpdf.ui.glass.pressable
import com.chethan616.clearpdf.ui.glass.rememberFeel
import com.chethan616.clearpdf.ui.pdfColors
import kotlinx.coroutines.withContext

/**
 * A rendered page and the document generation it was drawn at. A page keeps showing its last
 * thumbnail while the new one is being drawn, so a move — which changes the generation without
 * changing any page — never blanks the grid.
 */
private class Thumb(val bitmap: ImageBitmap, val generation: Long)

/**
 * Pages: the document's pages as a grid (two across upright, four sideways). Viewing, a tap goes
 * to the page. Organizing, pages are picked with their check boxes and turned, deleted,
 * extracted or added to, and moved by holding and dragging.
 */
@Composable
fun PagesScreen(vm: AppViewModel, doc: OpenDocument, onClose: () -> Unit) {
    val c = pdfColors
    val organizing = vm.organizing
    // a key per page, kept across edits: a moved page glides to its place instead of being rebuilt
    val keys = remember { PageKeys() }
    // read through state: a confirmed move changes the keys with nothing else to recompose the grid
    var ids by remember { mutableStateOf(keys.of(doc.pageCount)) }
    val selected = remember { mutableStateMapOf<Long, Boolean>() }
    val thumbs = remember { mutableStateMapOf<Long, Thumb>() }
    val drag = remember { PageDragState() }
    val feel = rememberFeel()
    val density = LocalDensity.current
    var insertMenu by remember { mutableStateOf(false) }
    val landscape = LocalConfiguration.current.screenWidthDp > LocalConfiguration.current.screenHeightDp
    // on a larger screen as many as fit at about 200 dp a page (#157), where two or four were stretched across it
    val columns = if (com.chethan616.clearpdf.ui.largeScreen()) (LocalConfiguration.current.screenWidthDp / 200).coerceAtLeast(if (landscape) 4 else 2) else if (landscape) 4 else 2
    val grid = rememberLazyGridState(initialFirstVisibleItemIndex = doc.viewer.currentPage)
    val copying = doc.pickingImagesToCopy
    var multiple by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    val exporting = vm.imageExport
    // the order on screen: the pages' own, or the one a carried page is making as it passes
    val shown = drag.live ?: ids
    // a change made anywhere else (an insert, an undo) gets keys for its pages, and pages that have
    // gone take their thumbnails with them
    LaunchedEffect(doc.info.generation) {
        ids = keys.of(doc.pageCount)
        thumbs.keys.retainAll(ids.toSet())
    }
    fun close() {
        doc.pickingImagesToCopy = false
        vm.organizing = false
        vm.imageExport = null
        selected.clear()
        onClose()
    }
    // opened straight into organizing (a tool), Back returns to the document; organizing begun
    // from the grid returns to the grid
    val openedOrganizing = remember { vm.organizing }
    fun back() {
        if (exporting != null || openedOrganizing) {
            close()
        } else if (organizing) {
            vm.organizing = false
            selected.clear()
        } else {
            close()
        }
    }
    BackHandler(onBack = ::back)
    // organizing starts with the page being read ticked, as the reference's does
    LaunchedEffect(organizing) {
        if (organizing && selected.isEmpty()) ids.getOrNull(doc.viewer.currentPage)?.let { selected[it] = true }
    }
    val picked = ids.withIndex().filter { selected[it.value] == true }.map { it.index }.sorted()
    val canDrag = !copying && doc.info.allowsAssembly && doc.pageCount > 1
    /**
     * A page let go of: the pages keep the order the finger made, the reader's page follows its page,
     * and the engine is asked once for the move that got there.
     */
    fun dropped(page: Long, order: List<Long>) {
        val from = ids.indexOf(page)
        val to = order.indexOf(page)
        if (from < 0 || to < 0 || from == to) return
        // page order is the document's structure, so it is asked about; the grid keeps its order
        // until the answer comes (the dialog covers it, so nothing moves behind the question)
        vm.ask(ConfirmRequest(
            title = text(R.string.confirm_move_title, from + 1, to + 1),
            confirm = text(R.string.common_move),
            dismiss = text(R.string.common_cancel),
        )) {
            val before = ids
            keys.moved(order)
            ids = keys.of(doc.pageCount)
            // the page being read follows its page, not its slot
            val reading = doc.viewer.currentPage
            val now = pageIndexAfterMove(reading, from, to)
            if (now != reading) doc.viewer.goToPage(now)
            vm.runTool(
                doc, "page_move", mapOf("pages" to listOf(from + 1), "to" to pageMovePosition(to)),
                onDone = {
                    vm.tell(text(R.string.msg_page_moved, from + 1, to + 1), text(R.string.common_undo)) { vm.undo(doc) }
                },
                // the engine refused: the pages go back where they were, and so does the reader
                onError = {
                    keys.moved(before)
                    ids = keys.of(doc.pageCount)
                    if (now != reading) doc.viewer.goToPage(pageIndexAfterMove(now, to, from))
                },
            )
        }
    }

    /** What [count] picked pages are called in a question. */
    fun pagesQuestion(one: Int, many: Int, count: Int): String = if (count == 1) text(one) else plural(many, count, count)
    // Artefact's own pages: the app's wallpaper, a glass Back, frosted page cards and a glass bar
    com.chethan616.clearpdf.ui.glass.AuroraScreen {
    Column(Modifier.fillMaxSize().safeTopPadding().navigationBarsPadding()) {
        Row(
            Modifier.fillMaxWidth().height(TopBarHeight).padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (organizing) {
                com.chethan616.clearpdf.ui.glass.GlassCircle(com.chethan616.clearpdf.ui.glass.rememberBeat(::back), tint = com.chethan616.clearpdf.ui.theme.Candy.Sky, label = stringResource(R.string.common_done)) {
                    com.chethan616.clearpdf.ui.glass.GlassIcon(LucideIcons.Check, null, Modifier.size(18.dp))
                }
            } else {
                com.chethan616.clearpdf.ui.glass.GlassBackButton(::back)
            }
            Spacer(Modifier.width(14.dp))
            Text(
                if ((organizing || multiple) && picked.isNotEmpty()) pluralStringResource(R.plurals.pages_selected_count, picked.size, picked.size) else if (copying) stringResource(R.string.copy_as_image) else if (organizing) stringResource(R.string.toolbar_label_organize) else stringResource(R.string.pages_title),
                style = com.chethan616.clearpdf.ui.theme.ClearType.Title, color = com.chethan616.clearpdf.ui.theme.clear.ink, maxLines = 1, modifier = Modifier.weight(1f),
            )
            if (organizing && exporting == null) {
                UndoMenuButton(doc.info.undo != null, doc.info.redo != null, { vm.undo(doc) }, { vm.redo(doc) }, doc.info.undo, doc.info.redo)
                Spacer(Modifier.width(6.dp))
            }
        }
        // the reference's grid: two 136 x 162 dp cards across (four sideways), 24 dp apart, each
        // holding its page fitted into 100 x 116 dp, with the page number under it
        androidx.compose.foundation.layout.BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val side = if (landscape) 54.dp else 24.dp
            val gap = if (landscape) 22.dp else 24.dp
            val cardW = minOf(136.dp, (maxWidth - side * 2 - gap * (columns - 1)) / columns)
            // near the top or the bottom of the grid a carried page scrolls it along
            val edge = with(density) { 88.dp.toPx() }
            LazyVerticalGrid(
                columns = GridCells.Fixed(columns),
                state = grid,
                contentPadding = PaddingValues(start = side, end = side, top = 12.dp, bottom = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(gap),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                items(shown.size, key = { shown[it] }) { slot ->
                    val id = shown[slot]
                    val i = ids.indexOf(id)
                    val p = doc.info.pages.getOrNull(i)
                    if (i < 0 || p == null) return@items
                    LaunchedEffect(id, doc.info.generation) {
                        val drawn = thumbs[id]
                        if (drawn != null && drawn.generation == doc.info.generation.toLong()) return@LaunchedEffect
                        val eng = vm.engine ?: return@LaunchedEffect
                        val at = ids.indexOf(id)
                        val page = doc.info.pages.getOrNull(at) ?: return@LaunchedEffect
                        val scale = 300f / maxOf(page.width, page.height).coerceAtLeast(1f)
                        val img = runCatching { withContext(eng.thumbnails) { eng.session.renderPage(doc.id, at.toUInt(), scale, null).toBitmap().asImageBitmap() } }.getOrNull()
                        if (img != null) thumbs[id] = Thumb(img, doc.info.generation.toLong())
                    }
                    val isSel = selected[id] == true
                    val isCurrent = !copying && !organizing && i == doc.viewer.currentPage
                    val highlighted = isSel || isCurrent || drag.lastOver == id
                    val pageLabel = stringResource(R.string.pages_page, i + 1)
                    Column(
                        Modifier
                            // the pages glide aside as a carried one passes; the carried one follows the finger
                            .animateItem(
                                fadeInSpec = null, fadeOutSpec = null,
                                placementSpec = if (drag.id == id) null else spring<IntOffset>(0.82f, 420f),
                            )
                            .carriedPage(drag, id, grid)
                            .graphicsLayer { alpha = if (drag.id == id) 0.92f else 1f }
                            .then(
                                // holding a page and dragging it moves it, in either mode
                                if (canDrag) {
                                    Modifier.pointerInput(id, doc.info.generation) {
                                        detectDragGesturesAfterLongPress(
                                            onDragStart = { at ->
                                                val me = grid.layoutInfo.visibleItemsInfo.firstOrNull { it.key == id } ?: return@detectDragGesturesAfterLongPress
                                                drag.start(id, at, Offset(me.offset.x + at.x, me.offset.y + at.y), shown)
                                                feel(Feel.Bloom)
                                            },
                                            onDragEnd = {
                                                val page = drag.id
                                                val order = drag.end()
                                                if (page != null && order != null) dropped(page, order)
                                            },
                                            onDragCancel = { drag.end() },
                                        ) { change, step ->
                                            change.consume()
                                            // the finger's own position, so the card's lift never moves it
                                            drag.pointer += step
                                            // near an edge the grid scrolls along under the finger
                                            val h = grid.layoutInfo.viewportSize.height.toFloat()
                                            val y = drag.pointer.y
                                            val dy = when {
                                                h <= 0f -> 0f
                                                y < edge -> -(edge - y) * 0.25f
                                                y > h - edge -> (y - (h - edge)) * 0.25f
                                                else -> 0f
                                            }
                                            if (dy != 0f) grid.dispatchRawDelta(dy)
                                            // the page under the finger takes the place (each pair trades once)
                                            val over = grid.layoutInfo.visibleItemsInfo.firstOrNull { it.key != id && it.contains(drag.pointer) }?.key as? Long
                                            if (over == null) drag.lastOver = null
                                            else if (over != drag.lastOver) {
                                                drag.moveTo(over)
                                                feel(Feel.Tick)
                                            }
                                        }
                                    }
                                } else {
                                    Modifier
                                },
                            )
                            .clickable {
                                if (copying && !multiple) {
                                    vm.copyPageImages(doc, listOf(i))
                                } else if (organizing || multiple) {
                                    selected[id] = !isSel
                                } else {
                                    doc.viewer.goToPage(i)
                                    close()
                                }
                            }
                            .semantics { contentDescription = pageLabel },
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(
                            Modifier.size(cardW, 162.dp).flatWash()
                                .then(if (highlighted) Modifier.border(2.dp, com.chethan616.clearpdf.ui.theme.Candy.Sky, com.chethan616.clearpdf.ui.glass.RoundedRectangle(20.dp)) else Modifier),
                            contentAlignment = Alignment.Center,
                        ) {
                            val ratio = (p.width / p.height.coerceAtLeast(1f)).coerceIn(0.2f, 5f)
                            // fitted into 100 x 116 dp, keeping the page's shape
                            val w = if (ratio > 100f / 116f) 100.dp else 116.dp * ratio
                            Box(Modifier.size(w, w / ratio).background(Color.White)) {
                                thumbs[id]?.let { Image(it.bitmap, null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
                            }
                            if (organizing || multiple) com.chethan616.clearpdf.ui.glass.GlassTick(isSel, Modifier.align(Alignment.TopStart).padding(8.dp))
                        }
                        Spacer(Modifier.height(8.dp))
                        Text("${i + 1}", style = com.chethan616.clearpdf.ui.theme.ClearType.Label, color = com.chethan616.clearpdf.ui.theme.clear.inkSoft)
                        Spacer(Modifier.height(12.dp))
                    }
                }
            }
        }
        val enabled = picked.isNotEmpty()
        // the actions on one floating glass capsule, as the viewer's toolbar (in its column on a larger screen, #157)
        Row(
            Modifier.largeScreenColumn().padding(horizontal = 16.dp, vertical = 10.dp).fillMaxWidth().height(60.dp)
                .glassBar().padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (copying) {
                if (!multiple) {
                    OrganizeItem(LucideIcons.Copy, stringResource(R.string.select_multiple_pages), true) { multiple = true }
                } else {
                    val label = if (picked.size == 1) stringResource(R.string.pages_copy_image)
                        else stringResource(R.string.copy_images_count, picked.size)
                    OrganizeItem(LucideIcons.Copy, label, enabled) { vm.copyPageImages(doc, picked) }
                    OrganizeItem(LucideIcons.Share2, stringResource(R.string.common_share), enabled) {
                        vm.copyPageImages(doc, picked, share = true)
                    }
                }
            } else if (exporting != null) {
                // picking the pages to export: save them to the phone's pictures, or share them
                OrganizeItem(LucideIcons.Save, stringResource(R.string.common_save), enabled) { vm.writeImages(doc, exporting, picked, share = false) }
                val page = picked.singleOrNull()
                if (page != null && doc.info.allowsCopying) {
                    OrganizeItem(LucideIcons.Copy, stringResource(R.string.pages_copy_image), true) { vm.copyPageImages(doc, listOf(page)) }
                }
                OrganizeItem(LucideIcons.Share2, stringResource(R.string.common_share), enabled) { vm.writeImages(doc, exporting, picked, share = true) }
            } else if (organizing) {
                OrganizeItem(LucideIcons.FilePlus, stringResource(R.string.pages_insert_page), true, stringResource(R.string.pages_insert)) { insertMenu = true }
                OrganizeItem(LucideIcons.FileOutput, stringResource(R.string.pages_extract), enabled) { vm.extractPages(doc, picked) }
                OrganizeItem(LucideIcons.Trash2, stringResource(R.string.common_delete), enabled && picked.size < doc.pageCount) {
                    val pages = picked.toList()
                    vm.ask(ConfirmRequest(
                        title = pagesQuestion(R.string.confirm_delete_page, R.plurals.confirm_delete_pages, pages.size),
                        confirm = text(R.string.common_delete),
                        dismiss = text(R.string.common_cancel),
                        destructive = true,
                        icon = LucideIcons.Trash2,
                    )) {
                        // pages that have gone take their thumbnails and their ticks with them
                        val before = ids
                        val reading = doc.viewer.currentPage
                        keys.removed(pages)
                        ids = keys.of(doc.pageCount)
                        selected.clear()
                        vm.runTool(
                            doc, "page_delete", mapOf("pages" to pages.map { it + 1 }),
                            onDone = {
                                vm.tell(plural(R.plurals.msg_pages_deleted, pages.size, pages.size), text(R.string.common_undo)) { vm.undo(doc) }
                            },
                            onError = {
                                keys.moved(before)
                                ids = keys.of(doc.pageCount)
                                doc.viewer.goToPage(reading)
                            },
                        )
                    }
                }
                OrganizeItem(LucideIcons.RotateCcw, stringResource(R.string.pages_rotate_left), enabled) {
                    vm.ask(ConfirmRequest(
                        title = pagesQuestion(R.string.confirm_rotate_page, R.plurals.confirm_rotate_pages, picked.size),
                        confirm = text(R.string.common_rotate),
                        dismiss = text(R.string.common_cancel),
                        icon = LucideIcons.RotateCcw,
                    )) { vm.runTool(doc, "page_rotate", mapOf("pages" to picked.map { it + 1 }, "degrees" to -90)) }
                }
                OrganizeItem(LucideIcons.RotateCw, stringResource(R.string.pages_rotate_right), enabled) {
                    vm.ask(ConfirmRequest(
                        title = pagesQuestion(R.string.confirm_rotate_page, R.plurals.confirm_rotate_pages, picked.size),
                        confirm = text(R.string.common_rotate),
                        dismiss = text(R.string.common_cancel),
                        icon = LucideIcons.RotateCw,
                    )) { vm.runTool(doc, "page_rotate", mapOf("pages" to picked.map { it + 1 }, "degrees" to 90)) }
                }
            } else {
                OrganizeItem(LucideIcons.FilePenLine, stringResource(R.string.common_tool_edit_pdf), true, stringResource(R.string.pages_edit)) {
                    close()
                    vm.enterTool(doc, ViewerTool.Edit)
                }
                OrganizeItem(LucideIcons.Crop, stringResource(R.string.common_tool_crop), true, stringResource(R.string.toolbar_label_crop)) {
                    close()
                    vm.runQuickTool(doc, QuickTool.Crop)
                }
            }
        }
    }
    }
    if (insertMenu) {
        // where the new pages go, as the reference asks: around the selection, or at either end
        var after by remember { mutableStateOf(true) }
        val first = picked.firstOrNull()
        val last = picked.lastOrNull()
        val at = when {
            first == null || last == null -> if (after) doc.pageCount + 1 else 1
            after -> last + 2
            else -> first + 1
        }
        PdfSheet(onDismiss = { insertMenu = false }, dim = true) {
            SheetTitle(stringResource(R.string.pages_insert))
            val c = pdfColors
            for (option in listOf(false, true)) {
                val label = when {
                    first == null || last == null -> stringResource(if (option) R.string.pages_at_end else R.string.pages_at_start)
                    option -> stringResource(R.string.pages_after_page, last + 1)
                    else -> stringResource(R.string.pages_before_page, first + 1)
                }
                Row(
                    Modifier.fillMaxWidth().clickable(role = Role.RadioButton) { after = option }.padding(horizontal = 12.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    com.chethan616.clearpdf.ui.glass.GlassRadio(after == option, { after = option })
                    Spacer(Modifier.width(8.dp))
                    Text(label, color = c.text, fontSize = 16.sp)
                }
            }
            com.chethan616.clearpdf.ui.SheetDivider()
            SheetRow(LucideIcons.File, stringResource(R.string.pages_blank_page), {
                insertMenu = false
                vm.runTool(doc, "page_insert_blank", mapOf("at" to at)) { vm.tell(text(R.string.msg_page_added)) }
            })
            SheetRow(LucideIcons.FileStack, stringResource(R.string.pages_from_file), { insertMenu = false; vm.pickInsertFile(doc, at) })
            SheetRow(LucideIcons.Camera, stringResource(R.string.pages_from_scan), { insertMenu = false; vm.insertScanAt = doc to at; vm.startScan() })
            Spacer(Modifier.height(12.dp))
        }
    }
}

/** Whether [position] (in the grid's coordinates) is inside this card. */
private fun LazyGridItemInfo.contains(position: Offset): Boolean =
    position.x >= offset.x && position.x <= offset.x + size.width && position.y >= offset.y && position.y <= offset.y + size.height

/**
 * An action of the pages' glass bar: its glyph in the glass's ink, over its one-word name while the
 * bars are labelled (Settings ▸ Toolbar labels), faint while it can't be used. It always names
 * itself to TalkBack in full ([label]); [short] is only what fits under the glyph.
 */
@Composable
private fun androidx.compose.foundation.layout.RowScope.OrganizeItem(icon: ImageVector, label: String, enabled: Boolean, short: String = label, onClick: () -> Unit) {
    val named = LocalToolbarLabels.current
    val ink = com.chethan616.clearpdf.ui.theme.clear.ink
    Column(
        Modifier.weight(1f).fillMaxHeight().pressable(onClick, enabled = enabled, pressedScale = 0.86f).semantics { contentDescription = label },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        com.chethan616.clearpdf.ui.glass.GlassIcon(icon, null, Modifier.size(if (named) 22.dp else 24.dp).graphicsLayer { alpha = if (enabled) 1f else 0.35f })
        // the action's name under its glyph: five glyphs are told apart without trying each
        if (named) Text(
            short,
            style = com.chethan616.clearpdf.ui.theme.ClearType.Caption.copy(fontSize = 10.sp, lineHeight = 12.sp),
            color = if (enabled) ink else ink.copy(alpha = 0.38f),
            maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
        )
    }
}

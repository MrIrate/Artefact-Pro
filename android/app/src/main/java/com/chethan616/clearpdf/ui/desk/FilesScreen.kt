package com.chethan616.clearpdf.ui.desk

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.chethan616.clearpdf.R
import com.chethan616.clearpdf.ui.AppViewModel
import com.chethan616.clearpdf.ui.LucideIcons
import com.chethan616.clearpdf.ui.screenColumn
import com.chethan616.clearpdf.ui.glass.GlassCircle
import com.chethan616.clearpdf.ui.glass.GlassDialog
import com.chethan616.clearpdf.ui.glass.GlassIcon
import com.chethan616.clearpdf.ui.glass.typingLayer
import com.chethan616.clearpdf.ui.glass.GlassMenu
import com.chethan616.clearpdf.ui.glass.GlassMenuItem
import com.chethan616.clearpdf.ui.glass.GlassPill
import com.chethan616.clearpdf.ui.glass.GlassRow
import com.chethan616.clearpdf.ui.glass.GlassTab
import com.chethan616.clearpdf.ui.glass.GlassTabs
import com.chethan616.clearpdf.ui.glass.GlassListPanel
import com.chethan616.clearpdf.ui.glass.glassDim
import com.chethan616.clearpdf.ui.theme.glowing
import com.chethan616.clearpdf.ui.glass.glass
import com.chethan616.clearpdf.ui.glass.pressable
import com.chethan616.clearpdf.ui.home.FileRow
import com.chethan616.clearpdf.ui.home.HomeTab
import com.chethan616.clearpdf.ui.home.dayBucket
import com.chethan616.clearpdf.ui.theme.Candy
import com.chethan616.clearpdf.ui.theme.ClearType
import com.chethan616.clearpdf.ui.theme.clear
import com.chethan616.clearpdf.ui.glass.Capsule
import kotlinx.coroutines.delay

/** "No Word documents" and the like: what an empty list of [kind] is called. */
private fun noneOf(kind: com.chethan616.clearpdf.engine.DocumentTypes.Kind): Int = when (kind) {
    com.chethan616.clearpdf.engine.DocumentTypes.Kind.All -> R.string.files_none_all
    com.chethan616.clearpdf.engine.DocumentTypes.Kind.Pdf -> R.string.files_none_pdf
    com.chethan616.clearpdf.engine.DocumentTypes.Kind.Word -> R.string.files_none_word
    com.chethan616.clearpdf.engine.DocumentTypes.Kind.Slides -> R.string.files_none_slides
    com.chethan616.clearpdf.engine.DocumentTypes.Kind.Sheets -> R.string.files_none_sheets
    com.chethan616.clearpdf.engine.DocumentTypes.Kind.Text -> R.string.files_none_text
    com.chethan616.clearpdf.engine.DocumentTypes.Kind.Images -> R.string.files_none_images
    com.chethan616.clearpdf.engine.DocumentTypes.Kind.MindMaps -> R.string.files_none_maps
}

/** At most this many rows share one panel, so a long folder isn't one giant item. */
private const val PanelRows = 20

/**
 * Files grouped by day or folder, with a search field and Recent / Starred / On device filters.
 * A long press starts selecting.
 */
@Composable
fun FilesScreen(vm: AppViewModel, onBrowse: () -> Unit) {
    val c = clear
    val clean = vm.cleanAppearance
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var query by rememberSaveable { mutableStateOf("") }
    var sortByName by rememberSaveable { mutableStateOf(false) }
    // the other way round: oldest first, or Z to A (#180)
    var reversed by rememberSaveable { mutableStateOf(false) }
    // narrowed to one kind of file from the ⋯ menu
    var kind by rememberSaveable { mutableStateOf(com.chethan616.clearpdf.engine.DocumentTypes.Kind.All) }
    // another file type hides files that may be selected: the selection goes, as when the tab changes
    fun pickKind(k: com.chethan616.clearpdf.engine.DocumentTypes.Kind) {
        if (k != kind) vm.selectedFiles.clear()
        kind = k
    }
    var menuAnchor by remember { mutableStateOf<Rect?>(null) }
    var menuOpen by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    LaunchedEffect(vm.filesShowLocal) {
        if (vm.filesShowLocal) {
            tab = 2
            vm.filesShowLocal = false
        }
    }
    LaunchedEffect(vm.filesShowRecent) {
        if (vm.filesShowRecent) {
            tab = 0
            vm.filesShowRecent = false
        }
    }
    LaunchedEffect(vm.filesShowStarred) {
        if (vm.filesShowStarred) {
            tab = 1
            vm.filesShowStarred = false
        }
    }
    LaunchedEffect(tab) { if (tab == 2) vm.scanLocal() }
    // only while Files is what's on screen: it stays composed under a document opened from it, and its
    // Back (registered after the app's own) cleared the search instead of closing the document (#155)
    val onTop = vm.document == null && vm.toolScreen == null && !vm.settingsOpen && vm.openNote == null
    BackHandler(enabled = onTop && vm.selectedFiles.isNotEmpty()) { vm.selectedFiles.clear() }
    BackHandler(enabled = onTop && vm.selectedFiles.isEmpty() && query.isNotEmpty()) { query = "" }

    val rows: List<FileRow> = when {
        query.isNotBlank() -> vm.searchFiles(query).sortedWith(compareBy<FileRow> { !it.name.lowercase().startsWith(query.trim().lowercase()) }.thenByDescending { it.date })
        tab == 0 -> vm.recentRows()
        tab == 1 -> vm.starredRows()
        else -> vm.localRows()
    }.let { if (sortByName && query.isBlank()) it.sortedBy { r -> r.name.lowercase() } else it }
        .let { if (reversed && query.isBlank()) it.asReversed() else it }
        .let { if (kind == com.chethan616.clearpdf.engine.DocumentTypes.Kind.All) it else it.filter { r -> com.chethan616.clearpdf.engine.DocumentTypes.kindOf(r.name) == kind } }

    // a search left alone for a moment counts as one made
    LaunchedEffect(query) {
        if (query.isNotBlank()) {
            delay(2000)
            if (rows.isNotEmpty()) vm.addRecentSearch(query)
        }
    }

    val resultsTitle = pluralStringResource(R.plurals.home_search_results, rows.size, rows.size)
    val bucketLabels = listOf(
        stringResource(R.string.files_today), stringResource(R.string.common_yesterday),
        stringResource(R.string.files_this_week), stringResource(R.string.files_earlier),
    )
    val internal = stringResource(R.string.home_internal_storage)
    LazyColumn(
        modifier = Modifier.fillMaxSize().screenColumn().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top)),
        contentPadding = PaddingValues(bottom = DockClearance),
    ) {
        item(key = "header") {
            Spacer(Modifier.height(16.dp))
            if (vm.selectedFiles.isNotEmpty()) {
                SelectionHeader(vm, recent = tab == 0) { confirmDelete = true }
            } else {
                ScreenHeader(pluralStringResource(R.plurals.files_count, rows.size, rows.size), stringResource(R.string.home_tab_files),
                    onBack = { vm.homeTab = HomeTab.Home }, onWallpaper = !clean) {
                    com.chethan616.clearpdf.ui.glass.HeaderGlassButton(
                        onClick = { menuOpen = true }, label = stringResource(R.string.common_more_options),
                        modifier = Modifier.onGloballyPositioned { menuAnchor = it.boundsInWindow() },
                    ) { GlassIcon(LucideIcons.Ellipsis, null, Modifier.size(20.dp)) }
                }
            }
        }
        item(key = "search") { SearchCapsule(query, { query = it }, clean, onSearch = { vm.addRecentSearch(query) }) }
        // the file types as chips under the search, so one kind can be picked without opening ⋯
        item(key = "kinds") {
            androidx.compose.foundation.lazy.LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(com.chethan616.clearpdf.engine.DocumentTypes.Kind.entries, key = { it.name }) { k ->
                    com.chethan616.clearpdf.ui.home.DeskChip(stringResource(k.short), k == kind) { pickKind(k) }
                }
            }
        }
        if (query.isBlank()) {
            item(key = "tabs") {
                GlassTabs(
                    tabs = listOf(
                        GlassTab(stringResource(R.string.home_list_recent), accent = Candy.Tomato),
                        GlassTab(stringResource(R.string.home_list_starred), accent = Candy.Tangerine),
                        GlassTab(stringResource(R.string.home_list_on_device), accent = Candy.Sky),
                    ),
                    selected = tab, onSelect = { tab = it; vm.selectedFiles.clear() },
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp).fillMaxWidth(),
                    height = 48.dp,
                )
            }
        }
        when {
            query.isNotBlank() -> {
                if (rows.isEmpty()) item(key = "noresults") { EmptyHero(stringResource(R.string.home_no_results), stringResource(R.string.home_no_results_body), accent = Candy.Sky) }
                else panels(vm, "results", resultsTitle, rows, recent = false)
            }
            // a file type picked from ⋯ and none of it here, though there are other files: say which
            // type, and offer them all again (it used to say "No recent files", or "No PDFs" for any type)
            rows.isEmpty() && kind != com.chethan616.clearpdf.engine.DocumentTypes.Kind.All && !(tab == 2 && !vm.hasFileAccess) && !(tab == 2 && vm.scanning) -> {
                item(key = "nokind") {
                    EmptyHero(
                        stringResource(noneOf(kind)),
                        stringResource(
                            when (tab) {
                                0 -> R.string.files_none_kind_recent
                                1 -> R.string.files_none_kind_starred
                                else -> R.string.files_none_kind_device
                            },
                        ),
                        stringResource(R.string.files_show_all_types), Candy.Sky,
                    ) { pickKind(com.chethan616.clearpdf.engine.DocumentTypes.Kind.All) }
                }
                // Recent keeps its other places, as it does with files in it
                if (tab == 0) item(key = "places") { Places(vm, onBrowse) { tab = 2 } }
            }
            tab == 0 -> {
                if (rows.isEmpty()) {
                    item(key = "empty0") { EmptyHero(stringResource(R.string.home_no_recent_title), stringResource(R.string.home_no_recent_body), stringResource(R.string.home_open_file), Candy.Tomato, onBrowse) }
                } else {
                    val groups = if (sortByName) mapOf(-1 to rows) else rows.groupBy { dayBucket(it.date) }.toSortedMap()
                    for ((bucket, list) in groups) {
                        panels(vm, "d$bucket", if (bucket < 0) null else bucketLabels[bucket], list, recent = true)
                    }
                }
                item(key = "places") { Places(vm, onBrowse) { tab = 2 } }
            }
            tab == 1 -> {
                if (rows.isEmpty()) item(key = "empty1") { EmptyHero(stringResource(R.string.files_starred_empty_title), stringResource(R.string.files_starred_empty_body), accent = Candy.Tangerine) }
                else panels(vm, "starred", null, rows, recent = true)
            }
            else -> {
                when {
                    !vm.hasFileAccess && rows.isEmpty() -> item(key = "noaccess") {
                        EmptyHero(stringResource(R.string.home_device_files_title), stringResource(R.string.files_device_body), stringResource(R.string.home_add_folder), Candy.Sky) { vm.requestFileAccess() }
                    }
                    // every file Artefact opens is listed here, not only PDFs
                    rows.isEmpty() -> item(key = "nopdfs") {
                        if (vm.scanning) EmptyHero(stringResource(R.string.files_looking), "", accent = Candy.Sky)
                        else EmptyHero(stringResource(R.string.files_none_device_title), stringResource(R.string.files_none_device_body), stringResource(R.string.home_add_folder), Candy.Sky) { vm.requestFileAccess() }
                    }
                    else -> {
                        for ((folder, list) in rows.groupBy { it.location }) panels(vm, "f$folder", folder.ifEmpty { internal }, list, recent = false)
                    }
                }
            }
        }
        item { Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars)) }
    }

    if (menuOpen) {
        val anchor = menuAnchor ?: Rect.Zero
        val items = buildList {
            // three boxes, as sketched in #180: how they're sorted, which kind is shown, the folders
            val sort = stringResource(R.string.files_menu_sort)
            add(GlassMenuItem(stringResource(R.string.home_sort_by_date), if (!sortByName) LucideIcons.Check else LucideIcons.Clock, section = sort) { sortByName = false })
            add(GlassMenuItem(stringResource(R.string.home_sort_by_name), if (sortByName) LucideIcons.Check else LucideIcons.ArrowUpDown, section = sort) { sortByName = true })
            add(GlassMenuItem(stringResource(R.string.files_menu_reverse), LucideIcons.ArrowUpDown, section = sort, trail = com.chethan616.clearpdf.ui.glass.MenuTrail.Switch(reversed)) { reversed = !reversed })
            // show one kind of file: the one shown has a tick
            val type = stringResource(R.string.files_menu_type)
            for (k in com.chethan616.clearpdf.engine.DocumentTypes.Kind.entries) {
                add(GlassMenuItem(stringResource(k.label), if (k == kind) LucideIcons.Check else k.icon, section = type) { pickKind(k) })
            }
            val more = stringResource(R.string.files_menu_folders)
            if (tab == 0 && vm.recentList.isNotEmpty()) add(GlassMenuItem(stringResource(R.string.home_clear_recent), LucideIcons.BrushCleaning, section = more) { confirmClear = true })
            if (tab == 2) {
                add(GlassMenuItem(stringResource(R.string.home_add_folder), LucideIcons.FolderPlus, section = more) { vm.requestFileAccess() })
                add(GlassMenuItem(stringResource(R.string.home_refresh), LucideIcons.RotateCw, section = more) { vm.scanLocal(force = true) })
                for ((tree, name) in vm.localFolders()) add(GlassMenuItem(stringResource(R.string.home_stop_listing, name), LucideIcons.FolderOpen, section = more) { vm.removeLocalFolder(tree) })
            }
        }
        GlassMenu(anchor = anchor, onDismiss = { menuOpen = false }, items = items)
    }
    if (confirmClear) {
        GlassDialog(
            onDismiss = { confirmClear = false }, title = stringResource(R.string.home_clear_recent_title), icon = LucideIcons.BrushCleaning, destructive = true,
            confirm = stringResource(R.string.common_clear), onConfirm = { confirmClear = false; vm.clearRecents() }, dismiss = stringResource(R.string.common_cancel),
        ) { Text(stringResource(R.string.home_clear_recent_body), style = ClearType.Body, color = c.inkSoft) }
    }
    if (confirmDelete) {
        val sel = vm.selectedFiles.values.toList()
        GlassDialog(
            onDismiss = { confirmDelete = false }, title = pluralStringResource(R.plurals.home_delete_files_title, sel.size, sel.size), icon = LucideIcons.Trash2, destructive = true,
            confirm = stringResource(R.string.common_delete), onConfirm = { confirmDelete = false; sel.forEach(vm::deleteFile); vm.selectedFiles.clear() },
            dismiss = stringResource(R.string.common_cancel),
        ) { Text(stringResource(R.string.home_delete_files_body), style = ClearType.Body, color = c.inkSoft) }
    }
}

/** [rows] under an optional [title], in panels of at most [PanelRows]. */
private fun LazyListScope.panels(vm: AppViewModel, key: String, title: String?, rows: List<FileRow>, recent: Boolean) {
    if (title != null) {
        item(key = "t-$key") {
            Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 22.dp, bottom = 8.dp), verticalAlignment = Alignment.Bottom) {
                // straight on the wallpaper: the theme's ink, with the hero titles' glow under it so it
                // reads over a picture too; the count is a figure to read, in full ink (#158)
                val c = clear
                val glow = !vm.cleanAppearance
                Text(title, style = if (glow) ClearType.Title.glowing(c) else ClearType.Title, color = c.ink, modifier = Modifier.weight(1f))
                Text(rows.size.toString(), style = if (glow) ClearType.Number.glowing(c) else ClearType.Number, color = c.ink)
            }
        }
    } else {
        item(key = "s-$key") { Spacer(Modifier.height(12.dp)) }
    }
    rows.chunked(PanelRows).forEachIndexed { i, chunk ->
        item(key = "p-$key-$i") {
            GlassListPanel(Modifier.padding(horizontal = 16.dp, vertical = 4.dp).fillMaxWidth()) {
                Spacer(Modifier.height(4.dp))
                chunk.forEachIndexed { index, r ->
                    // a hairline between rows, from the name on (past the thumbnail)
                    if (index > 0) HorizontalDivider(Modifier.padding(start = if (vm.cleanAppearance) 14.dp else 68.dp, end = 14.dp), color = clear.line)
                    FileListItem(vm, r, recent)
                }
                Spacer(Modifier.height(4.dp))
            }
        }
    }
}

/** The Files search capsule, including its clear button and IME search action. */
@Composable
private fun SearchCapsule(query: String, onQuery: (String) -> Unit, clean: Boolean, onSearch: () -> Unit) {
    val c = clear
    val hint = stringResource(R.string.home_search_your_files)
    Row(
        Modifier.padding(horizontal = 16.dp, vertical = 10.dp).fillMaxWidth().height(52.dp)
            // the same liquid glass as the list below it, frosted and dimmed so the words read (#158)
            .then(if (clean) Modifier.background(c.solidPanel, Capsule) else Modifier.glass(Capsule, blur = 10.dp, dim = glassDim()))
            .padding(start = 18.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(LucideIcons.Search, null, tint = c.ink.copy(alpha = 0.85f), modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(12.dp))
        BasicTextField(
            value = query, onValueChange = onQuery, singleLine = true,
            textStyle = ClearType.Body.copy(color = c.ink, fontWeight = androidx.compose.ui.text.font.FontWeight.Medium), cursorBrush = SolidColor(Candy.Tomato),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { onSearch() }),
            modifier = Modifier.weight(1f).typingLayer(),
            // the hint near the ink and semibold, not a grey that the wallpaper swallows
            decorationBox = { inner -> Box { if (query.isEmpty()) Text(hint, style = ClearType.BodyStrong, color = if (clean) c.inkSoft else c.ink.copy(alpha = 0.80f)); inner() } },
        )
        if (query.isNotEmpty()) {
            Box(Modifier.size(40.dp).pressable({ onQuery("") }), contentAlignment = Alignment.Center) {
                Icon(LucideIcons.CircleX, stringResource(R.string.common_clear), tint = c.inkSoft, modifier = Modifier.size(20.dp))
            }
        }
    }
}

/** While files are ticked: how many, and what to do with them. */
@Composable
private fun SelectionHeader(vm: AppViewModel, recent: Boolean, onDelete: () -> Unit) {
    val c = clear
    val rows = vm.selectedFiles.values.toList()
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        GlassCircle(onClick = { vm.selectedFiles.clear() }, label = stringResource(R.string.home_clear_selection)) { GlassIcon(LucideIcons.X, null, Modifier.size(20.dp)) }
        Text(pluralStringResource(R.plurals.home_files_selected, rows.size, rows.size), style = ClearType.Headline, color = c.ink, modifier = Modifier.weight(1f).padding(start = 4.dp))
        GlassCircle(onClick = { vm.shareFiles(rows); vm.selectedFiles.clear() }, tint = Candy.Sky, label = stringResource(R.string.common_share)) { GlassIcon(LucideIcons.Share2, null, Modifier.size(20.dp)) }
        if (rows.size >= 2) GlassCircle(onClick = { vm.combineSelected(rows); vm.selectedFiles.clear() }, tint = Candy.Grape, label = stringResource(R.string.common_tool_combine)) { GlassIcon(LucideIcons.Combine, null, Modifier.size(20.dp)) }
        if (recent) GlassCircle(onClick = { vm.removeRecents(rows); vm.selectedFiles.clear() }, label = stringResource(R.string.home_remove_from_recent)) { GlassIcon(LucideIcons.CircleMinus, null, Modifier.size(20.dp)) }
        GlassCircle(onClick = onDelete, tint = Candy.Tomato, label = stringResource(R.string.common_delete)) { GlassIcon(LucideIcons.Trash2, null, Modifier.size(20.dp)) }
    }
}

/** Where else files come from. */
@Composable
private fun Places(vm: AppViewModel, onBrowse: () -> Unit, onDevice: () -> Unit) {
    Column {
        Text(stringResource(R.string.files_places), style = if (vm.cleanAppearance) ClearType.Title else ClearType.Title.glowing(clear), color = clear.ink, modifier = Modifier.padding(start = 24.dp, top = 26.dp, bottom = 8.dp))
        GlassListPanel(Modifier.padding(horizontal = 16.dp).fillMaxWidth()) {
            Spacer(Modifier.height(4.dp))
            PlaceRow(LucideIcons.Smartphone, stringResource(R.string.home_on_this_device), Candy.Sky, onDevice)
            PlaceRow(LucideIcons.Images, stringResource(R.string.home_photos), Candy.Lemon) { vm.pickPhotosToPdf() }
            PlaceRow(LucideIcons.FolderOpen, stringResource(R.string.home_look_in_other_folders), Candy.Mint, onBrowse)
            Spacer(Modifier.height(4.dp))
        }
    }
}

@Composable
private fun PlaceRow(icon: ImageVector, label: String, accent: Color, onClick: () -> Unit) {
    GlassRow(label, onClick, icon = icon, accent = accent, trailing = { Icon(LucideIcons.ChevronRight, null, tint = clear.inkFaint, modifier = Modifier.size(18.dp)) })
}

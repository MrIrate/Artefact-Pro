package com.chethan616.clearpdf.ui.onboarding

import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.chethan616.clearpdf.R
import com.chethan616.clearpdf.ui.AppViewModel
import com.chethan616.clearpdf.ui.LucideIcons
import com.chethan616.clearpdf.ui.glass.Feel
import com.chethan616.clearpdf.ui.glass.Fluid
import com.chethan616.clearpdf.ui.glass.GlassChip
import com.chethan616.clearpdf.ui.glass.GlassPill
import com.chethan616.clearpdf.ui.glass.GlassToggle
import com.chethan616.clearpdf.ui.glass.RoundedRectangle
import com.chethan616.clearpdf.ui.mascot.MascotMood
import com.chethan616.clearpdf.ui.screenColumn
import com.chethan616.clearpdf.ui.theme.AppFont
import com.chethan616.clearpdf.ui.theme.Candy
import com.chethan616.clearpdf.ui.theme.ClearType
import com.chethan616.clearpdf.ui.theme.clear
import com.chethan616.clearpdf.ui.theme.glowing
import kotlin.math.absoluteValue
import kotlinx.coroutines.launch

/** The pages of What's new: hello, new, better, fixed, all set. */
private const val NewsPages = 5

private val NewsAccents = listOf(Candy.Grape, Candy.Sky, Candy.Bubblegum, Candy.Mint, Candy.Tangerine)

private fun newsAccentAt(position: Float): Color {
    val i = position.toInt().coerceIn(0, NewsAccents.size - 2)
    return androidx.compose.ui.graphics.lerp(NewsAccents[i], NewsAccents[i + 1], (position - i).coerceIn(0f, 1f))
}

/** What a row of the tour lets you do on the spot. */
private enum class Try { None, Settings, QuickTodo, MindMap, SystemFont, AppLock }

private class News(val icon: ImageVector, val accent: Color, @StringRes val title: Int, @StringRes val body: Int?, val tryIt: Try = Try.None)

private val NewFeatures = listOf(
    News(LucideIcons.QrCodeScanner, Candy.Sky, R.string.whatsnew_f_qr, R.string.whatsnew_f_qr_body),
    News(LucideIcons.Columns2, Candy.Grape, R.string.whatsnew_f_tabs, R.string.whatsnew_f_tabs_body),
    News(LucideIcons.Signature, Candy.Bubblegum, R.string.whatsnew_f_typed_sign, R.string.whatsnew_f_typed_sign_body),
    News(LucideIcons.Highlighter, Candy.Lemon, R.string.whatsnew_f_highlights, R.string.whatsnew_f_highlights_body),
    News(LucideIcons.Link, Candy.Sky, R.string.whatsnew_f_links, R.string.whatsnew_f_links_body),
    News(LucideIcons.Trash2, Candy.Tomato, R.string.whatsnew_f_deleted, R.string.whatsnew_f_deleted_body),
    News(LucideIcons.Globe, Candy.Mint, R.string.whatsnew_f_saved_links, R.string.whatsnew_f_saved_links_body),
    News(LucideIcons.ListChecks, Candy.Lime, R.string.whatsnew_f_archive, R.string.whatsnew_f_archive_body),
    News(LucideIcons.BrushCleaning, Candy.Tangerine, R.string.whatsnew_f_eraser, R.string.whatsnew_f_eraser_body),
    News(LucideIcons.FileArchive, Candy.Grape, R.string.whatsnew_f_library, R.string.whatsnew_f_library_body, Try.Settings),
    News(LucideIcons.AudioLines, Candy.Bubblegum, R.string.whatsnew_f_audio, R.string.whatsnew_f_audio_body),
)

private val Enhancements = listOf(
    News(LucideIcons.LayoutGrid, Candy.Grape, R.string.whatsnew_e_home, R.string.whatsnew_e_home_body, Try.Settings),
    News(LucideIcons.FolderOpen, Candy.Tangerine, R.string.whatsnew_e_files, R.string.whatsnew_e_files_body),
    News(LucideIcons.BookOpenText, Candy.Sky, R.string.whatsnew_e_reader, R.string.whatsnew_e_reader_body),
    News(LucideIcons.FileText, Candy.Mint, R.string.whatsnew_e_notes, R.string.whatsnew_e_notes_body),
    News(LucideIcons.Sheet, Candy.Lime, R.string.whatsnew_e_sheets, R.string.whatsnew_e_sheets_body),
    News(LucideIcons.Eye, Candy.Sky, R.string.whatsnew_e_preview, R.string.whatsnew_e_preview_body),
    News(LucideIcons.Images, Candy.Bubblegum, R.string.whatsnew_e_photo, R.string.whatsnew_e_photo_body),
    News(LucideIcons.ScanText, Candy.Grape, R.string.whatsnew_e_ocr, R.string.whatsnew_e_ocr_body),
    News(LucideIcons.Sparkles, Candy.Sky, R.string.whatsnew_e_smooth, R.string.whatsnew_e_smooth_body),
    News(LucideIcons.Languages, Candy.Grape, R.string.whatsnew_e_languages, R.string.whatsnew_e_languages_body),
)

private val Fixes = listOf(
    R.string.whatsnew_x_crop, R.string.whatsnew_x_rotate, R.string.whatsnew_x_retyped, R.string.whatsnew_x_chinese,
    R.string.whatsnew_x_recent, R.string.whatsnew_x_tabs, R.string.whatsnew_x_hidden, R.string.whatsnew_x_photo_save,
    R.string.whatsnew_x_wallpaper, R.string.whatsnew_x_quick_todo,
).map { News(LucideIcons.Check, Candy.Mint, it, null) }

/**
 * What's new after an update: the welcome's pager and look (the sky, glowing titles, jelly dots and
 * the colour-shifting Continue), with a page each for what's new, what's better and what's fixed.
 * Rows can be tried on the spot: a switch for the system font and App lock, or Try it to jump there.
 */
@Composable
fun WhatsNew(vm: AppViewModel) {
    val c = clear
    val pager = rememberPagerState { NewsPages }
    val scope = rememberCoroutineScope()
    val haptics = com.chethan616.clearpdf.ui.glass.LocalHaptics.current
    LaunchedEffect(pager) {
        var first = true
        androidx.compose.runtime.snapshotFlow { pager.currentPage }.collect {
            if (!first) haptics?.play(Feel.Tick)
            first = false
        }
    }
    Box(Modifier.fillMaxSize().screenColumn(600.dp)) {
        HorizontalPager(pager, Modifier.fillMaxSize(), beyondViewportPageCount = 1) { page ->
            val offset = remember(pager, page) { { (pager.currentPage - page) + pager.currentPageOffsetFraction } }
            val idle = remember(pager, page) { derivedStateOf { !pager.isScrollInProgress && pager.currentPage != page } }
            Column(
                Modifier.fillMaxSize().graphicsLayer {
                    alpha = 1f - offset().absoluteValue.coerceIn(0f, 1f) * 0.6f
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                },
            ) {
                Spacer(Modifier.windowInsetsTopHeight(WindowInsets.statusBars))
                Spacer(Modifier.height(44.dp))
                Box(Modifier.fillMaxWidth().weight(1f)) {
                    when (page) {
                        0 -> NewsHello(vm, offset, idle)
                        1 -> NewsList(vm, R.string.whatsnew_new_eyebrow, R.string.whatsnew_new_title, R.string.whatsnew_new_accent, R.string.whatsnew_new_body, NewFeatures, offset)
                        2 -> NewsList(vm, R.string.whatsnew_better_eyebrow, R.string.whatsnew_better_title, R.string.whatsnew_better_accent, R.string.whatsnew_better_body, Enhancements, offset)
                        3 -> NewsList(vm, R.string.whatsnew_fixed_eyebrow, R.string.whatsnew_fixed_title, R.string.whatsnew_fixed_accent, R.string.whatsnew_fixed_body, Fixes, offset)
                        else -> NewsDone(offset, idle)
                    }
                }
                Spacer(Modifier.height(150.dp))
            }
        }

        // Skip, as the welcome's: closes the tour from any page but the last
        GlassChip(
            onClick = { if (pager.currentPage < NewsPages - 1) vm.closeWhatsNew() },
            modifier = Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(top = 4.dp, end = 14.dp)
                .graphicsLayer {
                    val at = pager.currentPage + pager.currentPageOffsetFraction
                    alpha = (1f - (at - (NewsPages - 2)).coerceIn(0f, 1f))
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                },
            height = 36.dp,
            ink = c.hero,
            tap = Feel.Fall,
            contentPadding = PaddingValues(horizontal = 18.dp),
        ) {
            Text(stringResource(R.string.welcome_skip), style = ClearType.BodyStrong, color = c.hero)
        }

        Column(
            Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(start = 24.dp, end = 24.dp, bottom = 24.dp).fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Dots(pager, NewsPages)
            Spacer(Modifier.height(22.dp))
            val last = pager.currentPage == NewsPages - 1
            val accent = remember(pager) { { newsAccentAt(pager.currentPage + pager.currentPageOffsetFraction) } }
            GlassPill(
                onClick = { if (last) { haptics?.play(Feel.Confirm); vm.closeWhatsNew() } else scope.launch { pager.animateScrollToPage(pager.currentPage + 1, animationSpec = Fluid.push()) } },
                tintAt = accent,
                tap = if (last) null else Feel.Tap,
                height = 58.dp,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(if (last) R.string.whatsnew_done else R.string.welcome_next), style = ClearType.BodyStrong.copy(fontSize = 17.sp), color = Color.White)
                Icon(LucideIcons.ChevronRight, null, tint = Color.White, modifier = Modifier.size(20.dp))
            }
        }
    }
}

// ---- page 1: hello -----------------------------------------------------------------------------------

@Composable
private fun NewsHello(vm: AppViewModel, sway: () -> Float, idle: State<Boolean>) {
    val c = clear
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        Image(painterResource(R.drawable.artefact_logo), null, Modifier.padding(top = 4.dp).size(72.dp).flyIn(0f, Offset(0f, -40f), 0, sway))
        Spacer(Modifier.height(8.dp))
        Column(
            Modifier.fillMaxWidth().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.padding(start = 26.dp, end = 26.dp, bottom = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(stringResource(R.string.whatsnew_hello_eyebrow).uppercase(), style = ClearType.Eyebrow, color = c.hero.copy(alpha = 0.9f))
            Text(stringResource(R.string.whatsnew_hello_title), style = ClearType.Hero.copy(fontSize = 54.sp, lineHeight = 56.sp, color = c.hero).glowing(c), textAlign = TextAlign.Center)
            Text(
                stringResource(R.string.whatsnew_hello_accent),
                style = ClearType.Hero.copy(fontSize = 54.sp, lineHeight = 56.sp, brush = Brush.linearGradient(listOf(Color.White, Color(0xFFFFCFEA), Color(0xFFCFE0FF)))).glowing(c),
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(10.dp))
            Text(
                stringResource(R.string.whatsnew_hello_body, vm.appVersionName),
                style = ClearType.Body.copy(fontSize = 15.sp, lineHeight = 21.sp),
                color = if (c.dark) c.inkSoft else Color(0xFF1C2433).copy(alpha = 0.72f),
                textAlign = TextAlign.Center,
            )
        }
        // the new things, as bubbles flying in round the mascot
        Box(Modifier.fillMaxWidth().weight(1f)) {
            PagedMascot("star", MascotMood.Happy, 112.dp, idle, Modifier.align(Alignment.Center).flyIn(0f, Offset(0f, 160f), 80, sway))
            ToolBubble(LucideIcons.FolderOpen, Candy.Tangerine, Modifier.align(Alignment.TopStart).padding(start = 30.dp, top = 6.dp).flyIn(-8f, Offset(-160f, 0f), 160, sway))
            ToolBubble(LucideIcons.ListChecks, Candy.Mint, Modifier.align(Alignment.TopEnd).padding(end = 34.dp, top = 22.dp).flyIn(9f, Offset(160f, -20f), 220, sway))
            ToolBubble(LucideIcons.Lock, Candy.Grape, Modifier.align(Alignment.BottomStart).padding(start = 46.dp, bottom = 18.dp).flyIn(6f, Offset(-160f, 80f), 280, sway))
            ToolBubble(LucideIcons.Network, Candy.Bubblegum, Modifier.align(Alignment.BottomEnd).padding(end = 40.dp, bottom = 34.dp).flyIn(-7f, Offset(160f, 80f), 340, sway))
        }
    }
}

// ---- pages 2 to 4: the lists ---------------------------------------------------------------------------

@Composable
private fun NewsList(
    vm: AppViewModel,
    @StringRes eyebrow: Int, @StringRes title: Int, @StringRes accent: Int, @StringRes body: Int,
    rows: List<News>, sway: () -> Float,
) {
    Column(Modifier.fillMaxSize()) {
        Title(stringResource(eyebrow), stringResource(title), stringResource(accent), stringResource(body), top = 4.dp)
        Spacer(Modifier.height(14.dp))
        LazyColumn(
            // the rows fade out at the bottom, over the dots, instead of being cut off
            Modifier.fillMaxWidth().weight(1f)
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .drawWithContent {
                    drawContent()
                    drawRect(
                        Brush.verticalGradient(0f to Color.Black, 0.80f to Color.Black, 1f to Color.Transparent),
                        blendMode = androidx.compose.ui.graphics.BlendMode.DstIn,
                    )
                },
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            itemsIndexed(rows) { i, row ->
                // the first few rows fly in with the page; the rest are already in place as they scroll up
                val m = if (i < 6) Modifier.flyIn(0f, Offset(0f, 80f), 120L + 60 * i, sway) else Modifier
                NewsRow(vm, row, m)
            }
        }
    }
}

@Composable
private fun NewsRow(vm: AppViewModel, row: News, modifier: Modifier) {
    val c = clear
    val context = LocalContext.current
    Row(
        modifier.fillMaxWidth().frost(RoundedRectangle(22.dp)).padding(start = 14.dp, end = 12.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(36.dp).clip(CircleShape).background(row.accent), contentAlignment = Alignment.Center) {
            Icon(row.icon, null, tint = Color.White, modifier = Modifier.size(19.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(stringResource(row.title), style = if (row.body == null) ClearType.Body else ClearType.BodyStrong, color = c.ink)
            row.body?.let { Text(stringResource(it), style = ClearType.Caption.copy(fontSize = 13.sp, lineHeight = 17.sp), color = c.inkSoft) }
        }
        when (row.tryIt) {
            Try.None -> Unit
            // tried right here: the switches change the app as you flip them
            Try.SystemFont -> { Spacer(Modifier.width(8.dp)); GlassToggle(AppFont.system, { vm.updateSystemFont(it) }) }
            Try.AppLock -> { Spacer(Modifier.width(8.dp)); GlassToggle(vm.appLock, { vm.updateAppLock(it) }) }
            else -> {
                Spacer(Modifier.width(8.dp))
                GlassChip(
                    onClick = {
                        when (row.tryIt) {
                            Try.Settings -> { vm.closeWhatsNew(); vm.settingsOpen = true }
                            Try.MindMap -> { vm.closeWhatsNew(); vm.newMindMap(null) }
                            Try.QuickTodo -> {
                                val open = {
                                    runCatching {
                                        context.startActivity(android.content.Intent(context, com.chethan616.clearpdf.todo.QuickTodoActivity::class.java))
                                    }
                                    Unit
                                }
                                // the tile is the clean way in: offered first, then the panel shows
                                if (com.chethan616.clearpdf.todo.QuickTodoTile.canAsk) {
                                    com.chethan616.clearpdf.todo.QuickTodoTile.requestAdd(context) { added, _ ->
                                        if (added) vm.tell(context.getString(R.string.quick_todo_tile_added))
                                        open()
                                    }
                                } else open()
                            }
                            else -> Unit
                        }
                    },
                    height = 32.dp,
                    ink = c.ink,
                    tap = Feel.Tap,
                    contentPadding = PaddingValues(horizontal = 12.dp),
                ) {
                    Text(stringResource(R.string.whatsnew_try), style = ClearType.Label, color = c.ink)
                }
            }
        }
    }
}

// ---- page 5: all set ---------------------------------------------------------------------------------

@Composable
private fun NewsDone(sway: () -> Float, idle: State<Boolean>) {
    Column(Modifier.fillMaxSize()) {
        Title(stringResource(R.string.whatsnew_done_eyebrow), stringResource(R.string.whatsnew_done_title), stringResource(R.string.whatsnew_done_accent), stringResource(R.string.whatsnew_done_body), top = 4.dp)
        Box(Modifier.fillMaxWidth().weight(1f)) {
            PagedMascot("flower", MascotMood.Happy, 132.dp, idle, Modifier.align(Alignment.Center).flyIn(0f, Offset(0f, 160f), 100, sway))
            ToolBubble(LucideIcons.Sparkles, Candy.Bubblegum, Modifier.align(Alignment.TopStart).padding(start = 40.dp, top = 30.dp).flyIn(-8f, Offset(-160f, 0f), 200, sway))
            ToolBubble(LucideIcons.Check, Candy.Mint, Modifier.align(Alignment.BottomEnd).padding(end = 44.dp, bottom = 30.dp).flyIn(7f, Offset(160f, 80f), 280, sway))
        }
    }
}

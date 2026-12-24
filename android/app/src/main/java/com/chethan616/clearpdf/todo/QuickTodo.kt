package com.chethan616.clearpdf.todo

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.chethan616.clearpdf.R
import com.chethan616.clearpdf.notes.CheckItem
import com.chethan616.clearpdf.notes.Note
import com.chethan616.clearpdf.ui.LucideIcons
import com.chethan616.clearpdf.ui.PdfcraftTheme
import com.chethan616.clearpdf.ui.ThemeChoice
import com.chethan616.clearpdf.ui.glass.Capsule
import com.chethan616.clearpdf.ui.glass.Feel
import com.chethan616.clearpdf.ui.glass.Fluid
import com.chethan616.clearpdf.ui.glass.GlassChip
import com.chethan616.clearpdf.ui.glass.GlassCircle
import com.chethan616.clearpdf.ui.glass.GlassHost
import com.chethan616.clearpdf.ui.glass.GlassIcon
import com.chethan616.clearpdf.ui.glass.LocalHaptics
import com.chethan616.clearpdf.ui.glass.ProvideGlassHaptics
import com.chethan616.clearpdf.ui.glass.glass
import com.chethan616.clearpdf.ui.glass.pressable
import com.chethan616.clearpdf.ui.home.WordFitText
import com.chethan616.clearpdf.ui.home.cardPaint
import com.chethan616.clearpdf.ui.theme.Candy
import com.chethan616.clearpdf.ui.theme.CardTone
import com.chethan616.clearpdf.ui.theme.ClearTheme
import com.chethan616.clearpdf.ui.theme.ClearType
import com.chethan616.clearpdf.ui.theme.Tone
import com.chethan616.clearpdf.ui.theme.clear
import kotlinx.coroutines.launch

/**
 * The Quick to-do window: a dim (and where the phone allows it a blur) over what was on screen, and
 * the list as the desk draws it (its sage card, glass pills on it, so it wears Settings ▸ Liquid glass
 * and goes solid with Reduce transparency or Clean) rising from the bottom. Tapping the dim or Back
 * closes it.
 */
@Composable
internal fun QuickTodoScreen(activity: QuickTodoActivity, onClose: () -> Unit, setBlur: (Int) -> Unit) {
    val context = LocalContext.current
    // the theme chosen in the app's Settings, not the system's
    val theme = remember {
        runCatching {
            ThemeChoice.valueOf(context.getSharedPreferences("app", android.content.Context.MODE_PRIVATE).getString("theme", "System") ?: "System")
        }.getOrDefault(ThemeChoice.System)
    }
    ClearTheme(theme) {
        PdfcraftTheme(theme) {
            ProvideGlassHaptics { Panel(activity, onClose, setBlur) }
        }
    }
}

@Composable
private fun Panel(a: QuickTodoActivity, onClose: () -> Unit, setBlur: (Int) -> Unit) {
    val c = clear
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val appear = remember { Animatable(0f) }
    var leaving by remember { mutableStateOf(false) }

    // nothing rises until App lock is passed (the dim alone shows under Android's prompt)
    LaunchedEffect(a.ready) { if (a.ready) appear.animateTo(1f, Fluid.rise()) }
    LaunchedEffect(Unit) { snapshotFlow { (appear.value.coerceIn(0f, 1f) * 36f).toInt() }.collect { setBlur(it) } }

    fun close() {
        if (leaving) return
        leaving = true
        scope.launch {
            appear.animateTo(0f, Fluid.dismiss())
            onClose()
        }
    }
    BackHandler { close() }

    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier.fillMaxSize()
                .graphicsLayer { alpha = appear.value.coerceIn(0f, 1f) }
                .background(Color.Black.copy(alpha = if (c.dark) 0.5f else 0.32f))
                .clickable(remember { MutableInteractionSource() }, null) { close() },
        )
        if (!a.ready) return@Box
        val imeUp = WindowInsets.ime.getBottom(density) > 0
        BoxWithConstraints(
            Modifier.fillMaxSize()
                .windowInsetsPadding(WindowInsets.statusBars.union(WindowInsets.navigationBars).union(WindowInsets.ime))
                .padding(10.dp),
            contentAlignment = Alignment.BottomCenter,
        ) {
            // a small card over what's on screen; with the keyboard up it may take all the room above it
            val most = if (imeUp) maxHeight else maxHeight * 0.68f
            Box(
                Modifier
                    .graphicsLayer { translationY = (1f - appear.value) * (size.height + 40.dp.toPx()) }
                    .widthIn(max = 480.dp)
                    .fillMaxWidth()
                    .heightIn(max = most)
                    .clickable(remember { MutableInteractionSource() }, null) {},
            ) { Card(a, onClose = ::close) }
        }
    }
}

/** The card: the list's name with Open in Artefact and Close, the lists to switch between, the items, and the field that adds. */
@Composable
private fun Card(a: QuickTodoActivity, onClose: () -> Unit) {
    val tone = clear.tone(Tone.Sage)
    val lists = a.lists()
    val list = a.current()
    val bucketName = stringResource(R.string.quick_todo_bucket_list)
    // the field names a new list instead of adding an item (New list, or no list at all yet)
    var naming by remember { mutableStateOf(false) }
    val makingList = naming || (a.notes.loaded && list == null)
    val lockedNow = list != null && a.isLocked(list)
    // a locked list asks at once when it comes up (unless App lock was just asked for: that proof covers it)
    var lastAsked by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(list?.id) {
        val id = list?.id ?: return@LaunchedEffect
        if (id != lastAsked && a.isLocked(list)) a.unlock(id)
        lastAsked = id
    }
    GlassHost(
        Modifier.fillMaxWidth(),
        paint = { Box(Modifier.fillMaxSize().cardPaint(tone, Offset(0.15f, 0.0f))) },
        opaque = true,
    ) {
        Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 16.dp, bottom = 14.dp)) {
            Row(Modifier.fillMaxWidth().padding(start = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                WordFitText(
                    when {
                        makingList -> stringResource(R.string.quick_todo_new_list)
                        else -> list?.title?.ifBlank { null } ?: stringResource(R.string.notes_untitled_list)
                    },
                    (if (clear.clean) ClearType.Title else ClearType.DotTitle).copy(color = tone.ink.copy(alpha = 0.92f)),
                    maxLines = 2,
                    modifier = Modifier.weight(1f),
                )
                if (list != null && !makingList) {
                    GlassCircle(onClick = { a.openInApp(list.id) }, size = 38.dp, label = stringResource(R.string.preview_open_in_app), ink = tone.ink) {
                        GlassIcon(LucideIcons.ExternalLink, null, Modifier.size(18.dp))
                    }
                }
                GlassCircle(onClick = onClose, size = 38.dp, label = stringResource(R.string.preview_close), ink = tone.ink) {
                    GlassIcon(LucideIcons.X, null, Modifier.size(18.dp))
                }
            }
            Spacer(Modifier.height(12.dp))
            ListPicker(
                lists, selected = if (naming) null else list?.id, naming = makingList, tone = tone,
                locked = { a.isLocked(it) },
                offerBucket = a.notes.loaded && lists.none { it.title.trim().equals(bucketName, ignoreCase = true) },
                onPick = {
                    naming = false
                    a.choose(it)
                },
                onNew = { naming = !naming || list == null },
                onBucket = {
                    naming = false
                    a.newList(bucketName)
                },
            )
            Spacer(Modifier.height(12.dp))
            when {
                makingList -> Unit
                list == null -> Unit
                lockedNow && list.id in a.declined -> Locked(tone) { a.unlock(list.id) }
                // the check is out: its room kept, nothing shown yet (no Locked flash before the items)
                lockedNow -> Spacer(Modifier.height(132.dp))
                else -> Items(
                    list, tone, Modifier.weight(1f, fill = false),
                    onToggle = { a.toggle(list.id, it.id) },
                    onRemove = { a.remove(list.id, it.id) },
                )
            }
            if (makingList || (list != null && !lockedNow)) {
                Spacer(Modifier.height(10.dp))
                AddField(
                    hint = stringResource(if (makingList) R.string.notes_list_title_hint else R.string.notes_add_item),
                    tone = tone, key = if (makingList) "list" else list?.id.orEmpty(),
                ) { text ->
                    if (makingList) {
                        naming = false
                        a.newList(text)
                    } else {
                        list?.let { a.add(it.id, text) }
                    }
                }
            }
        }
    }
}

/**
 * The lists as a row of glass chips (the one shown filled), then New list, and Bucket list while there
 * is none. The row runs out to the card's edges and fades there, as the desk's chips do, at whichever
 * end has more chips past it (a chip at rest is never half faded).
 */
@Composable
private fun ListPicker(
    lists: List<Note>,
    selected: String?,
    naming: Boolean,
    tone: CardTone,
    locked: (Note) -> Boolean,
    offerBucket: Boolean,
    onPick: (String) -> Unit,
    onNew: () -> Unit,
    onBucket: () -> Unit,
) {
    val scroll = rememberScrollState()
    Row(
        Modifier
            .fillMaxWidth()
            // out past the card's 14 dp margins, so a chip slips away at its very edge instead of being cut
            .layout { m, c ->
                val extra = 14.dp.roundToPx()
                val p = m.measure(c.copy(minWidth = c.maxWidth + extra * 2, maxWidth = c.maxWidth + extra * 2))
                layout(c.maxWidth, p.height) { p.place(-extra, 0) }
            }
            .chipEdgeFade(scroll)
            .horizontalScroll(scroll)
            .padding(horizontal = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        lists.forEach { n ->
            Chip(
                n.title.ifBlank { stringResource(R.string.notes_untitled_list) }, tone, on = n.id == selected,
                icon = if (locked(n)) LucideIcons.Lock else null,
            ) { onPick(n.id) }
        }
        Chip(stringResource(R.string.quick_todo_new_list), tone, on = naming, icon = LucideIcons.Plus, onClick = onNew)
        if (offerBucket) Chip(stringResource(R.string.quick_todo_bucket_list), tone, on = false, icon = LucideIcons.Plus, onClick = onBucket)
    }
}

@Composable
private fun Chip(label: String, tone: CardTone, on: Boolean, icon: androidx.compose.ui.graphics.vector.ImageVector? = null, onClick: () -> Unit) {
    val dark = clear.dark
    // the list shown: the ticked pill's deep wash in the light theme; in the dark one a light chip, as a
    // smoked one hardly stood out from the rest
    val onWash = if (dark) Color.White.copy(alpha = 0.88f) else tone.ink.copy(alpha = 0.58f)
    val onInk = if (dark) Color(0xFF0B1A17) else Color.White
    val wash by animateColorAsState(if (on) onWash else Color.Transparent, Fluid.quick(), label = "chip")
    val ink by animateColorAsState(if (on) onInk else tone.ink, Fluid.quick(), label = "chipInk")
    GlassChip(
        onClick = onClick, height = 36.dp, fill = { wash }, ink = ink,
        contentPadding = PaddingValues(start = if (icon != null) 10.dp else 14.dp, end = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
    ) {
        if (icon != null) Icon(icon, null, tint = ink, modifier = Modifier.size(16.dp))
        Text(label, style = ClearType.Label, color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 180.dp))
    }
}

/** The list's items as the desk card's glass pills: tap one to tick it, its x to delete it. */
@Composable
private fun Items(list: Note, tone: CardTone, modifier: Modifier, onToggle: (CheckItem) -> Unit, onRemove: (CheckItem) -> Unit) {
    val items = list.items.filter { it.text.isNotBlank() }
    if (items.isEmpty()) {
        Text(
            stringResource(R.string.notes_list_empty), style = ClearType.Label, color = tone.ink.copy(alpha = 0.6f), textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(vertical = 18.dp),
        )
        return
    }
    val state = rememberLazyListState()
    // an item just added is scrolled into view (the field is right under it)
    var count by remember(list.id) { mutableStateOf(items.size) }
    LaunchedEffect(items.size) {
        if (items.size > count) state.animateScrollToItem(items.lastIndex)
        count = items.size
    }
    LazyColumn(modifier.fillMaxWidth(), state = state, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(items, key = { it.id }) { item ->
            Row(Modifier.animateItem()) { ItemPill(item, tone, { onToggle(item) }, { onRemove(item) }) }
        }
    }
}

@Composable
private fun ItemPill(item: CheckItem, tone: CardTone, onToggle: () -> Unit, onRemove: () -> Unit) {
    val haptics = LocalHaptics.current
    val dark = clear.dark
    val done = item.done
    val doneWash = if (dark) Color.Black.copy(alpha = 0.34f) else tone.ink.copy(alpha = 0.58f)
    val wash by animateColorAsState(if (done) doneWash else Color.Transparent, Fluid.quick(), label = "pill")
    val ink by animateColorAsState(if (done) Color.White else tone.ink, Fluid.quick(), label = "pillInk")
    val tick by animateFloatAsState(if (done) 1f else 0f, Fluid.quick(), label = "tick")
    GlassChip(
        onClick = { haptics?.play(if (done) Feel.ToggleOff else Feel.ToggleOn); onToggle() },
        modifier = Modifier.fillMaxWidth(),
        height = 44.dp,
        fill = { wash },
        contentPadding = PaddingValues(start = 10.dp, end = 4.dp),
        horizontalArrangement = Arrangement.Start,
        tap = null,
        ink = ink,
    ) {
        Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
            Box(Modifier.size(24.dp).border(1.6.dp, ink.copy(alpha = 0.75f * (1f - tick)), CircleShape))
            Box(
                Modifier.size(24.dp).graphicsLayer { scaleX = tick; scaleY = tick }.background(Color.White, CircleShape),
                contentAlignment = Alignment.Center,
            ) { Icon(LucideIcons.Check, null, tint = if (dark) tone.bottom else tone.ink, modifier = Modifier.size(14.dp)) }
        }
        Spacer(Modifier.width(10.dp))
        Text(item.text, style = ClearType.Body.copy(fontSize = 15.sp), color = ink, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        val label = stringResource(R.string.quick_todo_delete_item)
        Box(
            Modifier.size(36.dp).pressable({ haptics?.play(Feel.Tap); onRemove() }, pressedScale = 0.85f).semantics { contentDescription = label },
            contentAlignment = Alignment.Center,
        ) { Icon(LucideIcons.X, null, tint = ink.copy(alpha = 0.7f), modifier = Modifier.size(16.dp)) }
    }
}

/** A locked list: its name shows (as on the desk), its items only after the fingerprint or PIN. */
@Composable
private fun Locked(tone: CardTone, onUnlock: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(LucideIcons.Lock, null, tint = tone.ink.copy(alpha = 0.7f), modifier = Modifier.size(28.dp))
        Spacer(Modifier.height(6.dp))
        Text(stringResource(R.string.lock_note_locked), style = ClearType.Label, color = tone.ink.copy(alpha = 0.7f))
        Spacer(Modifier.height(12.dp))
        GlassChip(onClick = onUnlock, height = 40.dp, ink = tone.ink) {
            Icon(LucideIcons.LockOpen, null, tint = tone.ink, modifier = Modifier.size(16.dp))
            Text(stringResource(R.string.lock_unlock), style = ClearType.BodyStrong, color = tone.ink)
        }
    }
}

/**
 * The field at the bottom: Enter (or +) adds what's typed and leaves the field ready for the next
 * (after naming a new list, ready for its first item).
 */
@Composable
private fun AddField(hint: String, tone: CardTone, key: String, onAdd: (String) -> Unit) {
    var text by remember(key) { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    var typed by remember { mutableStateOf(false) }
    // a new list made: its own field is ready for its first item
    LaunchedEffect(key) { if (typed) runCatching { focus.requestFocus() } }
    fun submit() {
        val t = text.trim()
        if (t.isEmpty()) return
        typed = true
        onAdd(t)
        text = ""
    }
    Row(
        Modifier.fillMaxWidth().height(48.dp).glass(Capsule).padding(start = 18.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicTextField(
            text, { text = it },
            singleLine = true,
            textStyle = ClearType.Body.copy(fontSize = 15.sp, color = tone.ink),
            cursorBrush = SolidColor(Candy.Sky),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
            // handled here, so the keyboard stays up for the next item
            keyboardActions = KeyboardActions(onDone = { submit() }),
            modifier = Modifier.weight(1f).focusRequester(focus),
            decorationBox = { inner ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (text.isEmpty()) Text(hint, style = ClearType.Body.copy(fontSize = 15.sp), color = tone.ink.copy(alpha = 0.55f), maxLines = 1)
                    inner()
                }
            },
        )
        GlassCircle(onClick = { submit() }, size = 40.dp, tint = Candy.Sky, label = hint) {
            Icon(LucideIcons.Plus, null, tint = Color.White, modifier = Modifier.size(20.dp))
        }
    }
}

/**
 * The desk chips' long, eased edge fade ([com.chethan616.clearpdf.ui.home.chipRowFade]), drawn only at
 * an end with more to scroll to, easing in as the row leaves that end. The faded layer reaches 14 dp
 * above and below the row, so a chip swelling under the finger is never cut by it.
 */
private fun Modifier.chipEdgeFade(scroll: androidx.compose.foundation.ScrollState): Modifier = this
    .layout { m, c ->
        val r = 14.dp.roundToPx()
        val p = m.measure(c.copy(minHeight = c.minHeight + 2 * r, maxHeight = if (c.hasBoundedHeight) c.maxHeight + 2 * r else c.maxHeight))
        layout(p.width, (p.height - 2 * r).coerceAtLeast(0)) { p.place(0, -r) }
    }
    .graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        val len = 44.dp.toPx()
        val f = (len / size.width).coerceIn(0f, 0.5f)
        // 0 at an end with nothing past it, 1 once the row is a fade's length away from it
        val start = (scroll.value / len).coerceIn(0f, 1f)
        val end = ((scroll.maxValue - scroll.value) / len).coerceIn(0f, 1f)
        if (f <= 0f || (start <= 0f && end <= 0f)) return@drawWithContent
        drawRect(
            androidx.compose.ui.graphics.Brush.horizontalGradient(
                0f to Color.Black.copy(alpha = 1f - start), f * 0.35f to Color.Black.copy(alpha = 1f - 0.65f * start), f to Color.Black,
                1f - f to Color.Black, 1f - f * 0.35f to Color.Black.copy(alpha = 1f - 0.65f * end), 1f to Color.Black.copy(alpha = 1f - end),
            ),
            blendMode = androidx.compose.ui.graphics.BlendMode.DstIn,
        )
    }
    .padding(vertical = 14.dp)

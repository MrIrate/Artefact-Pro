package com.chethan616.clearpdf.ui.home

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.chethan616.clearpdf.R
import com.chethan616.clearpdf.notes.Folder
import com.chethan616.clearpdf.notes.FolderIcons
import com.chethan616.clearpdf.notes.NoteKind
import com.chethan616.clearpdf.ui.AppViewModel
import com.chethan616.clearpdf.ui.LucideIcons
import com.chethan616.clearpdf.ui.glass.GlassBackButton
import com.chethan616.clearpdf.ui.glass.GlassDialog
import com.chethan616.clearpdf.ui.glass.GlassIcon
import com.chethan616.clearpdf.ui.glass.GlassMenu
import com.chethan616.clearpdf.ui.glass.GlassMenuItem
import com.chethan616.clearpdf.ui.glass.GlassMenuLayout
import com.chethan616.clearpdf.ui.glass.GlassPill
import com.chethan616.clearpdf.ui.glass.GlassRow
import com.chethan616.clearpdf.ui.glass.GlassSheet
import com.chethan616.clearpdf.ui.glass.GlassTextField
import com.chethan616.clearpdf.ui.glass.LocalGlassInk
import com.chethan616.clearpdf.ui.glass.MorphButton
import com.chethan616.clearpdf.ui.glass.RoundedRectangle
import com.chethan616.clearpdf.ui.glass.pressable
import com.chethan616.clearpdf.ui.mascot.Mascot
import com.chethan616.clearpdf.ui.mascot.MascotMood
import com.chethan616.clearpdf.ui.theme.Candy
import com.chethan616.clearpdf.ui.theme.ClearType
import com.chethan616.clearpdf.ui.theme.Tone
import com.chethan616.clearpdf.ui.theme.clear
import com.chethan616.clearpdf.ui.theme.glowing

// Folders on the desk (#192): their cards, a folder's own page (built by HomeScreen), the picker that
// puts a note or a document in one, and naming, icons and deleting.

/** What goes into a folder: a note (by its id), or a document (its row). */
sealed interface FolderTarget {
    data class OfNote(val id: String) : FolderTarget

    data class OfFile(val row: FileRow) : FolderTarget
}

/** The folder picker, open for [target], unfolding beside [anchor] (window bounds of what asked for it). */
data class FolderPick(val target: FolderTarget, val anchor: Rect)

/** Naming a folder: [id] null for a new one (which then takes [then] in, or opens), else renaming it. */
data class FolderNaming(val id: String? = null, val then: FolderTarget? = null)

/** The tones a folder's card can take, one kept for each folder. */
private val FolderTones = listOf(Tone.Sky, Tone.Peach, Tone.Sage, Tone.Blush, Tone.Butter, Tone.Orchid, Tone.Lavender)

internal fun folderTone(id: String): Tone = FolderTones[Math.floorMod(id.hashCode(), FolderTones.size)]

/**
 * A folder's icon at [size]: its emoji, or its picture cropped square with rounded corners. The emoji
 * is sized in dp, not sp, so a large system font doesn't spill it out of its place.
 */
@Composable
internal fun FolderGlyph(folder: Folder, size: Dp, modifier: Modifier = Modifier) {
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        val picture = folder.picture
        if (picture != null) {
            NoteImage(picture, Modifier.size(size).clip(RoundedRectangle(size * 0.28f)), maxPx = 320)
        } else {
            val em = with(LocalDensity.current) { (size * 0.8f).toSp() }
            Text(folder.icon, style = TextStyle(fontSize = em, lineHeight = em), maxLines = 1)
        }
    }
}

/**
 * A folder on the desk, set like the collection cards ("Files", "Pdf"): a pastel card with the
 * folder's icon big in its corner (an emoji, or the picture cropped square like a print), its name in
 * the collections' serif, and how many things are in it.
 */
@Composable
fun FolderCard(folder: Folder, count: Int, onOpen: () -> Unit, onLong: () -> Unit, modifier: Modifier = Modifier) {
    val c = clear
    val tone = c.tone(folderTone(folder.id))
    val inside = pluralStringResource(R.plurals.folder_items, count, count)
    if (c.clean) {
        Row(
            modifier.heightIn(min = 64.dp).cardPaint(tone).pressable(onOpen, onLong).padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FolderGlyph(folder, 24.dp)
            Text(folder.name, style = ClearType.Title, color = tone.ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            if (count > 0) Text(count.toString(), style = ClearType.Label, color = tone.ink)
        }
        return
    }
    Column(
        modifier.heightIn(min = 150.dp).pressable(onOpen, onLong, pressedScale = 0.95f).cardPaint(tone, Offset(0.2f, 1.0f))
            .padding(start = 16.dp, end = 14.dp, top = 14.dp, bottom = 12.dp),
    ) {
        // the icon turned a little, as the collections' papers are
        val picture = folder.picture
        if (picture != null) {
            NoteImage(
                picture,
                Modifier.size(64.dp).graphicsLayer { rotationZ = -6f }.clip(RoundedRectangle(18.dp))
                    .border(2.dp, Color.White.copy(alpha = if (c.dark) 0.5f else 0.9f), RoundedRectangle(18.dp)),
                maxPx = 384,
            )
        } else {
            FolderGlyph(folder, 56.dp, Modifier.graphicsLayer { rotationZ = -8f })
        }
        Spacer(Modifier.height(10.dp))
        Spacer(Modifier.weight(1f))
        WordFitText(folder.name, ClearType.ToolWord.copy(color = tone.accent), maxLines = 2, modifier = Modifier.fillMaxWidth())
        Text(inside, style = ClearType.Caption, color = tone.ink.copy(alpha = 0.62f), maxLines = 1)
    }
}

/** A long press on a folder's card: open it, rename it, change its icon, or delete it. */
@Composable
internal fun FolderActions(vm: AppViewModel, folder: Folder, anchor: Rect, onDismiss: () -> Unit) {
    GlassMenu(anchor, onDismiss, folderMenuItems(vm, folder, onPage = false))
}

/** A folder's menu: on its own page, ways to make something in it first; on the desk, Open. */
@Composable
private fun folderMenuItems(vm: AppViewModel, folder: Folder, onPage: Boolean): List<GlassMenuItem> {
    val newNote = stringResource(R.string.create_note)
    val newList = stringResource(R.string.create_list)
    val newMap = stringResource(R.string.create_mindmap)
    val open = stringResource(R.string.notes_open)
    val rename = stringResource(R.string.common_rename)
    val icon = stringResource(R.string.folder_change_icon)
    val delete = stringResource(R.string.folder_delete)
    return buildList {
        if (onPage) {
            add(GlassMenuItem(newNote, LucideIcons.SquarePen) { vm.newNoteIn(NoteKind.Text, folder.id) })
            add(GlassMenuItem(newList, LucideIcons.ListChecks) { vm.newNoteIn(NoteKind.List, folder.id) })
            add(GlassMenuItem(newMap, LucideIcons.Network) { vm.newNoteIn(NoteKind.Map, folder.id) })
        } else {
            add(GlassMenuItem(open, LucideIcons.FolderOpen) { vm.openFolderPage(folder.id) })
        }
        add(GlassMenuItem(rename, LucideIcons.Pencil) { vm.folderNaming = FolderNaming(folder.id) })
        add(GlassMenuItem(icon, LucideIcons.Smile) { vm.folderIconFor = folder.id })
        add(GlassMenuItem(delete, LucideIcons.FolderMinus, destructive = true) { vm.folderDeleting = folder.id })
    }
}

/**
 * A folder page's header, as the desk's: Back where the mark is (as tall, so the title sits where the
 * desk's does), the folder's own ⋯ menu where the desk's menu is.
 */
@Composable
internal fun FolderHeader(vm: AppViewModel, folder: Folder?) {
    Row(Modifier.fillMaxWidth().padding(start = 6.dp, top = 14.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.height(50.dp), contentAlignment = Alignment.CenterStart) { GlassBackButton({ vm.closeFolder() }) }
        Spacer(Modifier.weight(1f))
        if (folder != null) {
            MorphButton(items = folderMenuItems(vm, folder, onPage = true), label = stringResource(R.string.common_more_options)) {
                GlassIcon(LucideIcons.Ellipsis, null, Modifier.size(20.dp))
            }
        }
    }
}

/**
 * A folder page's title: its name in the desk's big title (the All shelf's face), on one line at the
 * largest size that fits, down to 24 sp, in a box the desk title's height.
 */
@Composable
internal fun FolderTitle(name: String) {
    val c = clear
    if (c.clean) {
        Text(name, style = ClearType.Display, color = c.ink, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 6.dp, top = 20.dp))
        return
    }
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    BoxWithConstraints(Modifier.fillMaxWidth().padding(start = 6.dp, top = 20.dp)) {
        val widthPx = constraints.maxWidth
        val face = ClearType.DeskAll
        val size = remember(name, face, widthPx, density.density, density.fontScale) {
            var s = ClearType.DeskTitleSize.value
            while (s > 24f && measurer.measure(name, face.copy(fontSize = s.sp), maxLines = 1, softWrap = false).size.width > widthPx) s -= 1f
            s.sp
        }
        // a little more than the line, as the desk's title: an italic g's tail runs below it
        val height = with(density) { ClearType.DeskTitleLine.toDp() } + 10.dp
        BasicText(
            name,
            style = face.copy(color = c.hero, fontSize = size).glowing(c),
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth().height(height),
        )
    }
}

/** An empty folder: a sleepy mascot, how to fill it, and a note to start it with. */
@Composable
internal fun FolderEmpty(vm: AppViewModel, folder: Folder?) {
    val c = clear
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 30.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Mascot("square", MascotMood.Sleeping, 110.dp)
        Spacer(Modifier.height(18.dp))
        Text(stringResource(R.string.folder_empty_title), style = ClearType.Headline.copy(color = c.hero).glowing(c), textAlign = TextAlign.Center)
        Spacer(Modifier.height(6.dp))
        Text(
            stringResource(R.string.folder_empty_body), style = ClearType.Body,
            color = if (c.dark) c.inkSoft else Color(0xFF1C2433).copy(alpha = 0.7f), textAlign = TextAlign.Center,
        )
        if (folder != null) {
            Spacer(Modifier.height(18.dp))
            GlassPill(onClick = { vm.newNoteIn(NoteKind.Text, folder.id) }, tint = Candy.Sky) {
                Text(stringResource(R.string.create_note), style = ClearType.BodyStrong, color = Color.White)
            }
        }
    }
}

/**
 * The folders' dialogs, asked once the menu that asked has folded away (they outlive it): the picker,
 * naming a folder, its icon, deleting it. The photo picker for an icon is launched from here, which
 * stays while it is open.
 */
@Composable
fun FolderDialogs(vm: AppViewModel) {
    val pickPicture = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> vm.onFolderPicture(uri) }
    val noApp = stringResource(R.string.main_error_no_app)
    vm.folderPicking?.let { p -> key(p) { FolderPicker(vm, p) } }
    vm.folderNaming?.let { n -> key(n) { FolderNameDialog(vm, n) } }
    vm.folderIconFor?.let { id ->
        vm.folders.get(id)?.let { f ->
            FolderIconSheet(vm, f) {
                vm.folderIconFor = null
                vm.folderPictureFor = f.id
                runCatching { pickPicture.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
                    .onFailure { vm.folderPictureFor = null; vm.tell(noApp) }
            }
        }
    }
    vm.folderDeleting?.let { id ->
        vm.folders.get(id)?.let { f ->
            GlassDialog(
                onDismiss = { vm.folderDeleting = null }, title = stringResource(R.string.folder_delete_title), icon = LucideIcons.FolderMinus, destructive = true,
                confirm = stringResource(R.string.common_delete), onConfirm = { vm.folderDeleting = null; vm.deleteFolder(f.id) },
                dismiss = stringResource(R.string.common_cancel),
            ) { Text(stringResource(R.string.folder_delete_body, f.name), style = ClearType.Body, color = clear.inkSoft) }
        }
    }
}

/**
 * Which folder: the folders (icon and name, a tick by the one it is in), a new one, and Take out of
 * folder when it is in one. It unfolds beside what asked, on the menus' glass; a row folds it away
 * before it acts, as a menu's rows do.
 */
@Composable
private fun FolderPicker(vm: AppViewModel, pick: FolderPick) {
    val current = vm.folderOf(pick.target)
    var closing by remember { mutableStateOf(false) }
    fun choose(action: () -> Unit) {
        if (closing) return
        closing = true
        vm.folderPicking = null
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ action() }, 220L)
    }
    GlassMenuLayout(pick.anchor, onDismiss = { vm.folderPicking = null }, width = 264.dp) {
        Spacer(Modifier.height(6.dp))
        vm.folders.all.forEach { f ->
            PickerRow({ FolderGlyph(f, 24.dp) }, f.name, ticked = f.id == current?.id) { choose { vm.putInFolder(pick.target, f.id) } }
        }
        PickerRow({ PickerIcon(LucideIcons.FolderPlus) }, stringResource(R.string.folder_new_more)) {
            choose { vm.folderNaming = FolderNaming(then = pick.target) }
        }
        if (current != null) {
            PickerRow({ PickerIcon(LucideIcons.FolderOutput) }, stringResource(R.string.folder_take_out)) { choose { vm.takeOutOfFolder(pick.target) } }
        }
        Spacer(Modifier.height(6.dp))
    }
}

@Composable
private fun PickerIcon(icon: ImageVector) {
    Icon(icon, null, tint = LocalGlassInk.current.copy(alpha = 0.85f), modifier = Modifier.size(20.dp))
}

/** A row of the picker, as a menu row: its icon, its words, a tick when it is the one. */
@Composable
private fun PickerRow(icon: @Composable () -> Unit, label: String, ticked: Boolean = false, onClick: () -> Unit) {
    val ink = LocalGlassInk.current
    Row(
        Modifier.fillMaxWidth().pressable(onClick).heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) { icon() }
        Spacer(Modifier.width(12.dp))
        Text(label, style = ClearType.Body, color = ink, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        if (ticked) {
            Spacer(Modifier.width(8.dp))
            Icon(LucideIcons.Check, null, tint = Candy.Sky, modifier = Modifier.size(18.dp))
        }
    }
}

/** Naming a new folder (it opens, or takes in what asked for it), or renaming one. */
@Composable
private fun FolderNameDialog(vm: AppViewModel, naming: FolderNaming) {
    val folder = naming.id?.let(vm.folders::get)
    var name by remember { mutableStateOf(folder?.name.orEmpty()) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        // once the dialog has sprung in far enough for the keyboard not to fight it
        kotlinx.coroutines.delay(120)
        runCatching { focus.requestFocus() }
    }
    val ok = name.isNotBlank()
    fun done() {
        if (!ok || vm.folderNaming != naming) return
        vm.folderNaming = null
        if (folder != null) vm.folders.rename(folder.id, name) else vm.newFolder(name, naming.then)
    }
    GlassDialog(
        onDismiss = { vm.folderNaming = null },
        title = stringResource(if (folder != null) R.string.common_rename else R.string.folder_new),
        icon = if (folder != null) LucideIcons.Pencil else LucideIcons.FolderPlus,
        accent = if (folder != null) Candy.Grape else Candy.Lime,
        confirm = stringResource(if (folder != null) R.string.common_done else R.string.common_create),
        confirmEnabled = ok,
        onConfirm = { done() },
        dismiss = stringResource(R.string.common_cancel),
    ) {
        GlassTextField(
            name, { name = it.take(80) }, stringResource(R.string.folder_name_hint), focus = focus,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { done() }),
        )
    }
}

/** A folder's icon: one of the emoji, or a picture of the owner's own. */
@Composable
private fun FolderIconSheet(vm: AppViewModel, folder: Folder, onPicture: () -> Unit) {
    val c = clear
    GlassSheet({ vm.folderIconFor = null }, stringResource(R.string.folder_icon_title), folder.name) {
        Column(Modifier.padding(horizontal = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            FolderIcons.All.chunked(4).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { emoji ->
                        val chosen = folder.icon == emoji
                        Box(
                            Modifier.weight(1f).height(58.dp)
                                .pressable({ vm.folders.setIcon(folder.id, emoji); vm.folderIconFor = null }, pressedScale = 0.9f)
                                .clip(RoundedRectangle(18.dp))
                                .background(if (chosen) Candy.Sky.copy(alpha = if (c.dark) 0.28f else 0.16f) else c.ink.copy(alpha = if (c.dark) 0.06f else 0.04f))
                                .then(if (chosen) Modifier.border(2.dp, Candy.Sky, RoundedRectangle(18.dp)) else Modifier),
                            contentAlignment = Alignment.Center,
                        ) { FolderGlyph(folder.copy(icon = emoji), 34.dp) }
                    }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        // the picture it wears now, if it wears one, at the row's end
        val picture = folder.picture
        GlassRow(
            stringResource(R.string.folder_icon_picture), onPicture, icon = LucideIcons.ImagePlus, accent = Candy.Tangerine,
            trailing = {
                if (picture != null) {
                    NoteImage(picture, Modifier.size(34.dp).clip(RoundedRectangle(10.dp)).border(2.dp, Candy.Sky, RoundedRectangle(10.dp)), maxPx = 160)
                }
            },
        )
    }
}

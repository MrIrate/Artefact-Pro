package com.chethan616.clearpdf.ui.desk

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.chethan616.clearpdf.R
import com.chethan616.clearpdf.notes.LinkFolder
import com.chethan616.clearpdf.notes.LinkLibrary
import com.chethan616.clearpdf.notes.SavedLink
import com.chethan616.clearpdf.ui.AppViewModel
import com.chethan616.clearpdf.ui.LucideIcons
import com.chethan616.clearpdf.ui.WebLinkPreview
import com.chethan616.clearpdf.ui.copyWebLink
import com.chethan616.clearpdf.ui.glass.GlassCard
import com.chethan616.clearpdf.ui.glass.GlassDialog
import com.chethan616.clearpdf.ui.glass.GlassIcon
import com.chethan616.clearpdf.ui.glass.GlassMenu
import com.chethan616.clearpdf.ui.glass.GlassMenuItem
import com.chethan616.clearpdf.ui.glass.GlassPill
import com.chethan616.clearpdf.ui.glass.GlassRow
import com.chethan616.clearpdf.ui.glass.GlassTextField
import com.chethan616.clearpdf.ui.glass.HeaderGlassButton
import com.chethan616.clearpdf.ui.glass.LocalGlassInk
import com.chethan616.clearpdf.ui.glass.RoundedRectangle
import com.chethan616.clearpdf.ui.glass.pressable
import com.chethan616.clearpdf.ui.openWebLink
import com.chethan616.clearpdf.ui.previewAddress
import com.chethan616.clearpdf.ui.theme.Candy
import com.chethan616.clearpdf.ui.theme.ClearType
import com.chethan616.clearpdf.ui.theme.clear
import java.net.URI
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private sealed interface LinkDialog {
    data class Edit(val link: SavedLink?) : LinkDialog
    data class NameFolder(val folder: LinkFolder?) : LinkDialog
    data class Move(val link: SavedLink) : LinkDialog
    data class DeleteLink(val link: SavedLink) : LinkDialog
    data class DeleteFolder(val folder: LinkFolder) : LinkDialog
    data class Preview(val url: String) : LinkDialog
}

/** The link library is entered from Home and uses its own local folders. */
@Composable
internal fun SavedLinksScreen(vm: AppViewModel) {
    val context = LocalContext.current
    val store = vm.savedLinks
    val library = store.data
    val c = clear
    val scope = rememberCoroutineScope()
    var folderId by rememberSaveable { mutableStateOf<String?>(null) }
    val folder = library?.folders?.firstOrNull { it.id == folderId }
    var dialog by remember { mutableStateOf<LinkDialog?>(null) }
    var saving by remember { mutableStateOf(false) }
    var loadFailed by remember { mutableStateOf(false) }
    var loadAttempt by remember { mutableIntStateOf(0) }

    LaunchedEffect(store, loadAttempt) {
        try {
            store.load()
            loadFailed = false
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            loadFailed = true
        }
    }

    fun dismiss() { if (!saving) dialog = null }
    fun back() {
        if (saving) return
        if (dialog != null) dialog = null
        else if (folderId != null) folderId = null
        else vm.savedLinksOpen = false
    }
    BackHandler(enabled = vm.savedLinksOpen && vm.document == null && vm.toolScreen == null) { back() }

    fun update(change: (LinkLibrary) -> LinkLibrary) {
        if (saving) return
        saving = true
        scope.launch {
            try {
                store.update(change)
                dialog = null
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                vm.tell(context.getString(R.string.saved_links_save_error))
            } finally {
                saving = false
            }
        }
    }

    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(top = 12.dp)) {
        ScreenHeader(
            eyebrow = if (folder == null) null else stringResource(R.string.saved_links),
            title = folder?.name ?: stringResource(R.string.saved_links),
            onBack = { back() },
            titleStyle = ClearType.Headline,
        ) {
            if (library != null) {
                if (folder == null) {
                    HeaderGlassButton(
                        onClick = { dialog = LinkDialog.NameFolder(null) },
                        label = stringResource(R.string.folder_new),
                    ) { GlassIcon(LucideIcons.FolderPlus, null, Modifier.size(21.dp)) }
                }
                GlassPill(onClick = { dialog = LinkDialog.Edit(null) }, tint = Candy.Sky) {
                    Text(stringResource(R.string.edit_add_link), style = ClearType.BodyStrong, color = LocalGlassInk.current)
                }
            }
        }
        if (loadFailed) {
            Text(stringResource(R.string.saved_links_load_error), style = ClearType.Body, color = c.ink, modifier = Modifier.padding(24.dp))
            GlassPill(onClick = { loadAttempt++ }, modifier = Modifier.padding(horizontal = 24.dp)) {
                Text(stringResource(R.string.saved_links_retry), style = ClearType.BodyStrong, color = LocalGlassInk.current)
            }
        }
        if (library != null) key(folder?.id) {
            val links = library.links.filter { it.folder == folder?.id }
            val folders = if (folder == null) library.folders else emptyList()
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, top = 20.dp, end = 16.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(folders, key = { it.id }) { item ->
                    LinkRow(
                        item.name, null, LucideIcons.FolderOpen,
                        onOpen = { folderId = item.id },
                        menu = listOf(
                            GlassMenuItem(stringResource(R.string.common_rename), LucideIcons.Pencil) { dialog = LinkDialog.NameFolder(item) },
                            GlassMenuItem(stringResource(R.string.folder_delete), LucideIcons.Trash2, destructive = true) { dialog = LinkDialog.DeleteFolder(item) },
                        ),
                    )
                }
                items(links, key = { it.id }) { link ->
                    val host = remember(link.url) { URI(link.url).host ?: link.url }
                    LinkRow(
                        link.title.ifBlank { host },
                        if (link.title.isBlank()) link.url else host,
                        LucideIcons.Link,
                        onOpen = { openWebLink(context, link.url) },
                        menu = listOf(
                            GlassMenuItem(stringResource(R.string.web_preview), LucideIcons.Search) { dialog = LinkDialog.Preview(link.url) },
                            GlassMenuItem(stringResource(R.string.web_copy), LucideIcons.Copy) {
                                copyWebLink(context, link.url)
                                vm.tell(context.getString(R.string.msg_copied))
                            },
                            GlassMenuItem(stringResource(R.string.home_open_with), LucideIcons.ExternalLink) { openWebLink(context, link.url, chooseApp = true) },
                            GlassMenuItem(stringResource(R.string.preview_edit), LucideIcons.Pencil) { dialog = LinkDialog.Edit(link) },
                            GlassMenuItem(stringResource(R.string.folder_move), LucideIcons.FolderOpen) { dialog = LinkDialog.Move(link) },
                            GlassMenuItem(stringResource(R.string.common_delete), LucideIcons.Trash2, destructive = true) { dialog = LinkDialog.DeleteLink(link) },
                        ),
                    )
                }
                if (folders.isEmpty() && links.isEmpty()) {
                    item {
                        Text(stringResource(R.string.saved_links_empty), style = ClearType.Body, color = c.inkSoft, modifier = Modifier.padding(8.dp))
                    }
                }
            }
        }
    }

    when (val active = dialog) {
        null -> Unit
        is LinkDialog.Preview -> WebLinkPreview(active.url, ::dismiss)
        is LinkDialog.Edit -> EditSavedLink(active.link, saving, ::dismiss) { title, url ->
            val id = active.link?.id ?: UUID.randomUUID().toString()
            update { current ->
                val existing = current.links.firstOrNull { it.id == id }
                val target = if (active.link == null) folder?.id?.takeIf { id -> current.folders.any { it.id == id } } else existing?.folder
                val link = SavedLink(id, url, title, target)
                current.copy(links = if (active.link == null) listOf(link) + current.links
                else current.links.map { if (it.id == id) link else it })
            }
        }
        is LinkDialog.NameFolder -> {
            var name by remember(active) { mutableStateOf(active.folder?.name.orEmpty()) }
            GlassDialog(
                onDismiss = ::dismiss,
                title = stringResource(if (active.folder == null) R.string.folder_new else R.string.common_rename),
                confirm = stringResource(R.string.common_save),
                confirmEnabled = name.isNotBlank() && !saving,
                onConfirm = {
                    val id = active.folder?.id ?: UUID.randomUUID().toString()
                    val named = LinkFolder(id, name.trim())
                    update { current ->
                        current.copy(folders = if (active.folder == null) {
                            current.folders + named
                        } else current.folders.map { if (it.id == id) named else it })
                    }
                },
                dismiss = stringResource(R.string.common_cancel),
            ) { GlassTextField(name, { name = it }, stringResource(R.string.folder_name_hint)) }
        }
        is LinkDialog.Move -> {
            fun move(id: String?) = update { current ->
                if (id != null && current.folders.none { it.id == id }) current
                else current.copy(links = current.links.map { if (it.id == active.link.id) it.copy(folder = id) else it })
            }
            GlassDialog(onDismiss = ::dismiss, title = stringResource(R.string.folder_move), dismiss = stringResource(R.string.common_cancel)) {
                LazyColumn(Modifier.heightIn(max = 280.dp)) {
                    item { GlassRow(stringResource(R.string.saved_links_no_folder), onClick = { move(null) }, icon = LucideIcons.Link) }
                    items(library?.folders.orEmpty(), key = { it.id }) { item ->
                        GlassRow(item.name, onClick = { move(item.id) }, icon = LucideIcons.FolderOpen)
                    }
                }
            }
        }
        is LinkDialog.DeleteLink -> GlassDialog(
            onDismiss = ::dismiss,
            title = stringResource(R.string.saved_links_delete),
            confirm = stringResource(R.string.common_delete),
            confirmEnabled = !saving,
            onConfirm = { update { current -> current.copy(links = current.links.filterNot { it.id == active.link.id }) } },
            dismiss = stringResource(R.string.common_cancel),
            destructive = true,
        )
        is LinkDialog.DeleteFolder -> GlassDialog(
            onDismiss = ::dismiss,
            title = stringResource(R.string.folder_delete_title),
            confirm = stringResource(R.string.common_delete),
            confirmEnabled = !saving,
            onConfirm = {
                update { current ->
                    current.copy(
                        folders = current.folders.filterNot { it.id == active.folder.id },
                        links = current.links.map { if (it.folder == active.folder.id) it.copy(folder = null) else it },
                    )
                }
            },
            dismiss = stringResource(R.string.common_cancel),
            destructive = true,
        ) {
            Text(stringResource(R.string.saved_links_delete_folder_body), style = ClearType.Body, color = c.ink)
        }
    }
}

@Composable
private fun EditSavedLink(link: SavedLink?, saving: Boolean, dismiss: () -> Unit, save: (String, String) -> Unit) {
    var title by remember(link) { mutableStateOf(link?.title.orEmpty()) }
    var address by remember(link) { mutableStateOf(link?.url.orEmpty()) }
    val url = remember(address) { previewAddress(address.trim()) }
    val invalid = address.isNotBlank() && url == null
    GlassDialog(
        onDismiss = dismiss,
        title = stringResource(if (link == null) R.string.edit_add_link else R.string.saved_links_edit),
        confirm = stringResource(R.string.common_save),
        confirmEnabled = url != null && !saving,
        onConfirm = { url?.let { save(title.trim(), it) } },
        dismiss = stringResource(R.string.common_cancel),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            GlassTextField(
                address, { address = it }, stringResource(R.string.edit_link_address),
                error = invalid,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            )
            if (invalid) Text(stringResource(R.string.saved_links_invalid), style = ClearType.Caption, color = clear.inkSoft)
            GlassTextField(title, { title = it }, stringResource(R.string.saved_links_title_hint))
        }
    }
}

@Composable
private fun LinkRow(title: String, detail: String?, icon: ImageVector, onOpen: () -> Unit, menu: List<GlassMenuItem>) {
    val c = clear
    var anchor by remember { mutableStateOf(Rect.Zero) }
    var showing by remember { mutableStateOf(false) }
    GlassCard(Modifier.fillMaxWidth(), shape = RoundedRectangle(22.dp), wash = c.frost, blur = 8.dp) {
        Row(Modifier.padding(start = 14.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f).heightIn(min = 60.dp).pressable(onOpen, { showing = true })
                    .padding(vertical = 10.dp, horizontal = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GlassIcon(icon, null, Modifier.size(22.dp), tint = c.ink)
                Column(Modifier.weight(1f)) {
                    Text(title, style = ClearType.BodyStrong, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (detail != null) Text(detail, style = ClearType.Caption, color = c.inkSoft, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            HeaderGlassButton(
                onClick = { showing = true },
                label = stringResource(R.string.common_more_options),
                modifier = Modifier.onGloballyPositioned { anchor = it.boundsInWindow() },
            ) { GlassIcon(LucideIcons.Ellipsis, null, Modifier.size(19.dp)) }
        }
    }
    if (showing) GlassMenu(anchor, { showing = false }, menu)
}

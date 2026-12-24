package com.chethan616.clearpdf.ui.qr

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.chethan616.clearpdf.R
import com.chethan616.clearpdf.ui.theme.clear
import kotlinx.coroutines.*
import java.io.File

private fun preferences(context: Context) = context.getSharedPreferences("qr-library-settings", 0)

internal suspend fun recordScan(context: Context, content: String) {
    if (preferences(context).getBoolean("history", false)) withContext(Dispatchers.IO) {
        QrLibrary.get(context).record(content)
    }
}

@Composable
internal fun SaveQr(content: String, style: QrStyle = QrStyle(), design: Boolean = false) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var naming by rememberSaveable { mutableStateOf(false) }
    var name by rememberSaveable { mutableStateOf("") }
    val label = stringResource(if (design) R.string.qr_save_design else R.string.qr_save_code)
    TextButton({ naming = true }) { Text(label) }
    if (naming) AlertDialog(onDismissRequest = { naming = false }, title = { Text(label) }, text = {
        OutlinedTextField(name, { name = it.take(100) }, singleLine = true, label = { Text(stringResource(R.string.qr_name)) })
    }, confirmButton = { TextButton({
        val key = name.trim()
        naming = false
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val library = QrLibrary.get(context)
                    if (design) library.saveDesign(key, style) else library.save(key, content, style)
                }
                android.widget.Toast.makeText(context, R.string.qr_saved, 0).show()
            } catch (e: android.database.SQLException) {
                android.widget.Toast.makeText(context, R.string.qr_export_failed, 0).show()
            }
        }
    }, enabled = name.isNotBlank()) { Text(stringResource(R.string.qr_save)) } },
        dismissButton = { TextButton({ naming = false }) { Text(stringResource(android.R.string.cancel)) } })
}

@Composable
internal fun QrShelf(open: (String, QrStyle) -> Unit, notify: (String) -> Unit) {
    val context = LocalContext.current
    val db = remember { QrLibrary.get(context) }
    val scope = rememberCoroutineScope()
    var revision by remember { mutableIntStateOf(0) }
    var codes by remember { mutableStateOf(emptyList<SavedQr>()) }
    var designs by remember { mutableStateOf(emptyList<SavedDesign>()) }
    var history by remember { mutableStateOf(emptyList<String>()) }
    var keep by remember { mutableStateOf(preferences(context).getBoolean("history", false)) }
    LaunchedEffect(revision) {
        val data = withContext(Dispatchers.IO) { Triple(db.codes(), db.designs(), db.history()) }
        codes = data.first; designs = data.second; history = data.third
    }
    fun update(block: () -> Unit) { scope.launch { withContext(Dispatchers.IO) { block() }; revision++ } }
    var batch by rememberSaveable { mutableStateOf(false) }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        com.chethan616.clearpdf.ui.home.DeskChip(stringResource(R.string.qr_collection), !batch) { batch = false }
        com.chethan616.clearpdf.ui.home.DeskChip(stringResource(R.string.qr_batch), batch) { batch = true }
    }
    if (batch) {
        DeskPanel(stringResource(R.string.qr_batch), com.chethan616.clearpdf.ui.theme.Tone.Butter) { BatchPanel(designs, notify) }
        return
    }
    DeskPanel(stringResource(R.string.qr_collection)) {
    if (codes.isEmpty()) Text(stringResource(R.string.qr_library_empty), color = clear.inkSoft)
    for (item in codes) {
        TextButton({ open(item.content, item.style) }) { Text(item.name) }
        Row {
            FilterChip(item.favorite, { update { db.favorite(item) } }, { Text(stringResource(R.string.qr_favorite)) })
            TextButton({ update { db.remove(item.id) } }) { Text(stringResource(R.string.common_delete)) }
        }
    }
    for (item in designs) Row {
        Text(item.name, Modifier.weight(1f), color = clear.ink)
        TextButton({ update { db.removeDesign(item.name) } }) { Text(stringResource(R.string.qr_delete_design)) }
    }
    Row {
        Text(stringResource(R.string.qr_history), Modifier.weight(1f), color = clear.ink)
        Switch(keep, { keep = it; preferences(context).edit().putBoolean("history", it).apply() })
    }
    if (history.isNotEmpty()) {
        history.forEach { TextButton({ open(it, QrStyle()) }) { Text(it, maxLines = 2, overflow = TextOverflow.Ellipsis) } }
        TextButton({ update { db.clearHistory() } }) { Text(stringResource(R.string.qr_clear_history)) }
    }
    }
}

@Composable
private fun BatchPanel(designs: List<SavedDesign>, notify: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var styleName by rememberSaveable { mutableStateOf("") }
    val style = designs.firstOrNull { it.name == styleName }?.style ?: QrStyle()
    var sheets by rememberSaveable { mutableStateOf(false) }
    var pending by rememberSaveable { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    fun deliver(uri: Uri?) {
        val file = pending?.let(::File) ?: return
        pending = null
        if (uri == null) { file.delete(); return }
        scope.launch {
            busy = true
            try {
                withContext(Dispatchers.IO) {
                    requireNotNull(context.contentResolver.openOutputStream(uri, "wt")).use { out -> file.inputStream().use { it.copyTo(out) } }
                }; notify(context.getString(R.string.qr_saved))
            } catch (e: java.io.IOException) { notify(context.getString(R.string.qr_export_failed)) }
            finally { file.delete(); busy = false }
        }
    }
    val zip = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip"), ::deliver)
    val pdf = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf"), ::deliver)
    val source = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            busy = true
            val file = File.createTempFile("qr-batch-", ".tmp", context.cacheDir)
            try {
                withContext(Dispatchers.IO) {
                    val text = requireNotNull(context.contentResolver.openInputStream(uri)).bufferedReader(Charsets.UTF_8).use {
                        val buffer = CharArray(8192)
                        buildString {
                            while (true) {
                                val count = it.read(buffer)
                                if (count < 0) break
                                require(length + count <= 1048576)
                                append(buffer, 0, count)
                            }
                        }
                    }
                    batchExport(context, csvRows(text), style, file, sheets)
                }
                pending = file.path
                if (sheets) pdf.launch("qr-labels.pdf") else zip.launch("qr-images.zip")
            } catch (e: CancellationException) { file.delete(); throw e }
            catch (e: Exception) { file.delete(); notify(context.getString(R.string.qr_batch_failed)) }
            finally { busy = false }
        }
    }
    Text(stringResource(R.string.qr_batch_hint), color = clear.ink)
    if (designs.isNotEmpty()) {
        FilterChip(styleName.isEmpty(), { styleName = "" }, { Text(stringResource(R.string.qr_default_style)) })
        designs.forEach { FilterChip(styleName == it.name, { styleName = it.name }, { Text(it.name) }) }
    }
    Row {
        FilterChip(!sheets, { sheets = false }, { Text(stringResource(R.string.qr_zip)) })
        FilterChip(sheets, { sheets = true }, { Text(stringResource(R.string.qr_sheet)) })
    }
    Button({ source.launch(arrayOf("text/*", "application/csv", "application/octet-stream", "application/vnd.ms-excel")) }, enabled = !busy) {
        Text(stringResource(R.string.qr_import))
    }
    if (busy) LinearProgressIndicator()
}

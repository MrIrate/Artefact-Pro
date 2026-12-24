package com.chethan616.clearpdf.ui.qr

import android.content.ClipData
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.chethan616.clearpdf.R
import com.chethan616.clearpdf.ui.AppViewModel
import com.chethan616.clearpdf.ui.theme.clear
import kotlinx.coroutines.*
import java.io.File

internal val styleSaver = listSaver<QrStyle, Any>(
    save = { listOf(it.ink, it.paper, it.rounded, it.logo, it.caption, it.frame) },
    restore = { QrStyle(it[0] as String, it[1] as String, it[2] as Boolean, it[3] as String, it[4] as String, it[5] as Boolean) }
)

@Composable
internal fun QrPreview(vm: AppViewModel, content: String, initialStyle: QrStyle) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var style by rememberSaveable(stateSaver = styleSaver) { mutableStateOf(initialStyle) }
    var resolution by rememberSaveable { mutableIntStateOf(768) }
    var mm by rememberSaveable { mutableStateOf("40") }
    var page by rememberSaveable { mutableStateOf("1") }
    var horizontal by rememberSaveable { mutableFloatStateOf(.5f) }
    var vertical by rememberSaveable { mutableFloatStateOf(.5f) }
    var staged by rememberSaveable { mutableStateOf<String?>(null) }
    var original by rememberSaveable { mutableStateOf<String?>(null) }
    var working by remember { mutableStateOf(false) }
    var tested by remember(style, content, resolution) { mutableStateOf(false) }
    var invalid by remember(style, content, resolution) { mutableStateOf(false) }
    var image by remember(style, content, resolution) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(content, style, resolution) {
        delay(160)
        image = withContext(Dispatchers.Default) { runCatching { artwork(context, content, style, resolution) }.getOrNull() }
        invalid = image == null
    }
    fun task(block: suspend () -> Unit) {
        working = true
        scope.launch {
            try { block() } catch (e: CancellationException) { throw e }
            catch (e: Exception) { vm.tell(e.localizedMessage ?: context.getString(R.string.qr_export_failed)) }
            finally { working = false }
        }
    }
    fun save(uri: Uri?) {
        val file = staged?.let(::File) ?: return
        staged = null
        val source = original
        original = null
        if (uri == null) { file.delete(); return }
        if (uri.toString() == source) {
            file.delete()
            vm.tell(context.getString(R.string.qr_copy_only))
            return
        }
        task {
            try { withContext(Dispatchers.IO) {
                requireNotNull(context.contentResolver.openOutputStream(uri, "wt")).use { out -> file.inputStream().use { it.copyTo(out) } }
            }; vm.tell(context.getString(R.string.qr_saved)) } finally { file.delete() }
        }
    }
    val png = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png"), ::save)
    val pdf = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf"), ::save)
    suspend fun preparePdf(source: Uri?, bitmap: Bitmap) {
        val file = File.createTempFile("qr-", ".pdf", context.cacheDir)
        try {
            withContext(Dispatchers.IO) {
                val width = mm.toFloat() * 72f / 25.4f
                val number = if (source == null) 1 else page.toInt()
                val rect = if (source == null) printQr(file, bitmap, width)
                    else stampQr(context, requireNotNull(vm.engine), source, file, bitmap, number, width, horizontal, vertical)
                check(checkPdf(file, number, rect, content)) { context.getString(R.string.qr_retry_style) }
            }
            staged = file.path
            original = source?.toString()
            pdf.launch("qr-copy.pdf")
        } catch (e: Exception) { file.delete(); throw e }
    }
    val pickPdf = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) task {
            // The document picker can recreate the activity and its in-memory preview.
            val bitmap = image ?: withContext(Dispatchers.Default) { artwork(context, content, style, resolution) }
            preparePdf(uri, bitmap)
        }
    }
    val pickLogo = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) task {
            context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            style = style.copy(logo = uri.toString())
        }
    }
    var designs by remember { mutableStateOf(emptyList<SavedDesign>()) }
    var choosing by remember { mutableStateOf(false) }
    TextButton({ scope.launch {
        designs = withContext(Dispatchers.IO) { QrLibrary.get(context).designs() }
        choosing = true
    } }) { Text(stringResource(R.string.qr_choose_design)) }
    if (choosing) {
        if (designs.isEmpty()) Text(stringResource(R.string.qr_no_designs), color = clear.inkSoft)
        designs.forEach { TextButton({ style = it.style; choosing = false }) { Text(it.name) } }
    }
    DeskPanel(stringResource(R.string.qr_preview), com.chethan616.clearpdf.ui.theme.Tone.Sky) {
    image?.let { Image(it.asImageBitmap(), stringResource(R.string.qr_preview), Modifier.fillMaxWidth().height(240.dp)) }
    }
    if (invalid) Text(stringResource(R.string.qr_retry_style), color = clear.ink)
    DeskPanel(stringResource(R.string.qr_appearance)) {
    Row { listOf("17212B", "17477C", "19523D").forEachIndexed { i, color ->
        TextButton({ style = style.copy(ink = color, paper = "FFFFFF") }) {
            Text(stringResource(listOf(R.string.prefs_color_black, R.string.prefs_color_blue, R.string.prefs_color_green)[i]))
        }
    } }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        HexColor(style.ink, R.string.qr_ink, Modifier.weight(1f)) { style = style.copy(ink = it) }
        HexColor(style.paper, R.string.qr_paper, Modifier.weight(1f)) { style = style.copy(paper = it) }
    }
    Row {
        FilterChip(style.rounded, { style = style.copy(rounded = !style.rounded) }, { Text(stringResource(R.string.qr_rounded)) })
        FilterChip(style.frame, { style = style.copy(frame = !style.frame) }, { Text(stringResource(R.string.qr_frame)) })
    }
    Row {
        TextButton({ pickLogo.launch(arrayOf("image/*")) }) { Text(stringResource(R.string.qr_logo)) }
        if (style.logo.isNotEmpty()) TextButton({ style = style.copy(logo = "") }) { Text(stringResource(R.string.sign_remove)) }
    }
    OutlinedTextField(style.caption, { style = style.copy(caption = it.take(100)) }, singleLine = true,
        label = { Text(stringResource(R.string.qr_caption)) })
    Row { listOf(512, 768, 1536).forEach { FilterChip(it == resolution, { resolution = it }, { Text(stringResource(R.string.qr_pixels, it)) }) } }
    }
    val current = image
    Button({
        if (current != null) task {
            val result = withContext(Dispatchers.Default) { readsAs(current, content) }
            tested = result
            invalid = !result
        }
    }, enabled = current != null && !working) { Text(stringResource(R.string.qr_test)) }
    if (tested && current != null) {
        Text(stringResource(R.string.qr_pass), color = clear.ink)
        SaveQr(content, style)
        SaveQr(content, style, design = true)
        fun makePng(share: Boolean) = task {
            val file = withContext(Dispatchers.IO) {
                val dir = if (share) File(context.cacheDir, "share").apply { mkdirs() } else context.cacheDir
                val f = File.createTempFile("qr-", ".png", dir)
                try { f.outputStream().use { check(current.compress(Bitmap.CompressFormat.PNG, 100, it)) }; f }
                catch (e: Exception) { f.delete(); throw e }
            }
            if (share) {
                val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
                val intent = Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM, uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                intent.clipData = ClipData.newRawUri("QR", uri)
                context.startActivity(Intent.createChooser(intent, null))
            } else { staged = file.path; png.launch("qr-code.png") }
        }
        Row {
            TextButton({ makePng(false) }, enabled = !working) { Text(stringResource(R.string.qr_png)) }
            TextButton({ makePng(true) }, enabled = !working) { Text(stringResource(R.string.qr_share)) }
        }
        DeskPanel(stringResource(R.string.qr_output)) {
        OutlinedTextField(mm, { mm = it.take(5) }, singleLine = true, label = { Text(stringResource(R.string.qr_mm)) })
        val validSize = mm.toFloatOrNull()?.let { it in 10f..180f } == true
        Button({ task { preparePdf(null, current) } }, enabled = validSize && !working) { Text(stringResource(R.string.qr_pdf)) }
        OutlinedTextField(page, { page = it.filter(Char::isDigit).take(6) }, singleLine = true,
            label = { Text(stringResource(R.string.viewer_enter_page_number)) })
        Text(stringResource(R.string.qr_x, (horizontal * 100).toInt()), color = clear.ink)
        Slider(horizontal, { horizontal = it })
        Text(stringResource(R.string.qr_y, (vertical * 100).toInt()), color = clear.ink)
        Slider(vertical, { vertical = it })
        OutlinedButton({ pickPdf.launch(arrayOf("application/pdf")) }, enabled = validSize && !working && (page.toIntOrNull() ?: 0) > 0) {
            Text(stringResource(R.string.qr_insert))
        }
    }
    }
    if (working) LinearProgressIndicator()
}

@Composable
private fun HexColor(value: String, label: Int, modifier: Modifier, change: (String) -> Unit) {
    OutlinedTextField(value, { text ->
        val hex = text.removePrefix("#")
        if (hex.length <= 6 && hex.all { it.digitToIntOrNull(16) != null }) change(hex)
    }, modifier, singleLine = true, label = { Text(stringResource(label)) })
}

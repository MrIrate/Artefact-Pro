package com.chethan616.clearpdf.ui.pro

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.chethan616.clearpdf.core.MobileSession
import com.chethan616.clearpdf.core.QrPackResult
import com.chethan616.clearpdf.core.ZipEntryInfo
import com.chethan616.clearpdf.core.qrPackFile
import com.chethan616.clearpdf.core.qrUnpackChunks
import com.chethan616.clearpdf.core.supportedConvertTargets
import com.chethan616.clearpdf.core.zipCreate
import com.chethan616.clearpdf.core.zipExtract
import com.chethan616.clearpdf.core.zipList
import com.chethan616.clearpdf.engine.DocumentTypes
import com.chethan616.clearpdf.ui.AppViewModel
import com.chethan616.clearpdf.ui.theme.clear
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private object ProSessionHolder {
    private val mutex = Mutex()
    private val session: MobileSession by lazy {
        MobileSession().apply { setLocale(Locale.getDefault().toLanguageTag()) }
    }

    suspend fun convert(inputPath: String, targetFormat: String, outputPath: String): String =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                session.convertFile(inputPath, targetFormat, outputPath)
            }
        }
}

private data class StagedFile(val name: String, val file: File, val sizeBytes: Long)
private data class SavedOutput(val name: String, val localFile: File, val savedUri: Uri, val mime: String)

private fun proStageUri(context: Context, vm: AppViewModel, uri: Uri, bucket: String): StagedFile {
    val rawName = vm.files.displayName(uri).ifBlank { "file.bin" }
    val safe = rawName.replace(Regex("[^A-Za-z0-9._ -]"), "_")
    val dir = File(context.cacheDir, "pro_stage/$bucket/${System.currentTimeMillis()}").apply { mkdirs() }
    val dest = File(dir, safe)
    context.contentResolver.openInputStream(uri)?.use { input ->
        dest.outputStream().use { output -> input.copyTo(output) }
    } ?: error("Could not read selected file")
    return StagedFile(safe, dest, dest.length())
}

private fun proMimeForExt(ext: String): String = when (ext.lowercase(Locale.ROOT)) {
    "pdf" -> "application/pdf"
    "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
    "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
    "rtf" -> "application/rtf"
    "html", "htm" -> "text/html"
    "csv" -> "text/csv"
    "md", "markdown" -> "text/markdown"
    "txt" -> "text/plain"
    "zip" -> "application/zip"
    "jpg", "jpeg" -> "image/jpeg"
    "png" -> "image/png"
    else -> "application/octet-stream"
}

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1024 * 1024 -> String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0))
    bytes >= 1024 -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
    else -> "$bytes B"
}

private fun shareLocalFile(context: Context, vm: AppViewModel, file: File, name: String, mime: String) {
    val uri = vm.files.shareable(file, name)
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = mime
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    runCatching {
        context.startActivity(Intent.createChooser(intent, "Share $name"))
    }
}

private fun renderQrBitmap(content: String, sizePx: Int = 720): Bitmap {
    val hints = mapOf(
        EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.L,
        EncodeHintType.MARGIN to 2,
        EncodeHintType.CHARACTER_SET to "ISO-8859-1",
    )
    val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
    val w = matrix.width
    val h = matrix.height
    val pixels = IntArray(w * h)
    for (y in 0 until h) {
        val rowOffset = y * w
        for (x in 0 until w) {
            pixels[rowOffset + x] = if (matrix[x, y]) AndroidColor.BLACK else AndroidColor.WHITE
        }
    }
    return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
        setPixels(pixels, 0, w, 0, 0, w, h)
    }
}

@Composable
private fun ProScreenScaffold(
    title: String,
    subtitle: String,
    onBack: () -> Unit,
    content: @Composable () -> Unit,
) {
    BackHandler { onBack() }
    val c = clear
    val bg = if (c.dark) Color(0xFF0E1320) else Color(0xFFF6F8FC)
    val titleColor = if (c.dark) Color.White else Color(0xFF0F172A)
    val subColor = if (c.dark) Color(0xFF94A3B8) else Color(0xFF475569)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(bg)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedButton(
                onClick = onBack,
                shape = RoundedCornerShape(12.dp),
            ) {
                Text("← Back", fontWeight = FontWeight.SemiBold)
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(title, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, color = titleColor)
                Text(subtitle, fontSize = 12.sp, color = subColor)
            }
        }
        Spacer(Modifier.height(14.dp))
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            content()
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun ProCard(content: @Composable () -> Unit) {
    val c = clear
    val cardBg = if (c.dark) Color(0xFF172033) else Color.White
    val border = if (c.dark) Color.White.copy(alpha = 0.10f) else Color(0xFFE2E8F0)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(cardBg)
            .border(1.dp, border, RoundedCornerShape(18.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        content()
    }
}

/**
 * 1. UNIVERSAL OFFLINE DOCUMENT CONVERTER
 * PDF <-> DOCX <-> XLSX <-> RTF <-> HTML <-> CSV <-> MD <-> TXT + Image -> PDF
 */
@Composable
fun ProConvertScreen(vm: AppViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val c = clear
    val ink = if (c.dark) Color.White else Color(0xFF0F172A)
    val muted = if (c.dark) Color(0xFF94A3B8) else Color(0xFF64748B)

    var selected by remember { mutableStateOf<StagedFile?>(null) }
    var targets by remember { mutableStateOf<List<String>>(emptyList()) }
    var chosenTarget by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var result by remember { mutableStateOf<SavedOutput?>(null) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            busy = true
            error = null
            result = null
            runCatching {
                val staged = withContext(Dispatchers.IO) { proStageUri(context, vm, uri, "conv_in") }
                val allowed = withContext(Dispatchers.IO) { supportedConvertTargets(staged.file.absolutePath) }
                selected = staged
                targets = allowed
                chosenTarget = allowed.firstOrNull()
            }.onFailure { error = it.message ?: "Could not load file" }
            busy = false
        }
    }

    ProScreenScaffold(
        title = "Convert Any File",
        subtitle = "100% Offline • PDF ↔ DOCX ↔ XLSX ↔ RTF ↔ HTML ↔ Image",
        onBack = { vm.toolScreen = null },
    ) {
        ProCard {
            Text("Step 1: Select Source File", fontWeight = FontWeight.Bold, color = ink)
            Text(
                "Supports PDF, DOCX, RTF, HTML, XLSX, CSV, MD, TXT, PNG, JPG",
                fontSize = 12.sp,
                color = muted,
            )
            Button(
                onClick = { picker.launch(arrayOf("*/*")) },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
            ) {
                Text(if (selected == null) "Choose File" else "Change File")
            }
            selected?.let { file ->
                Text(
                    "Selected: ${file.name} (${formatBytes(file.sizeBytes)})",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color(0xFF38BDF8),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        if (selected != null && targets.isNotEmpty()) {
            ProCard {
                Text("Step 2: Choose Output Format", fontWeight = FontWeight.Bold, color = ink)
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    targets.forEach { fmt ->
                        FilterChip(
                            selected = chosenTarget == fmt,
                            onClick = { chosenTarget = fmt },
                            label = { Text(fmt.uppercase(Locale.ROOT), fontWeight = FontWeight.Bold) },
                        )
                    }
                }
                Button(
                    onClick = {
                        val src = selected ?: return@Button
                        val fmt = chosenTarget ?: return@Button
                        scope.launch {
                            busy = true
                            error = null
                            result = null
                            runCatching {
                                val stem = src.name.substringBeforeLast('.', src.name).ifBlank { "converted" }
                                val outName = "$stem.$fmt"
                                val outDir = File(context.cacheDir, "pro_conv_out/${System.currentTimeMillis()}").apply { mkdirs() }
                                val outFile = File(outDir, outName)
                                ProSessionHolder.convert(src.file.absolutePath, fmt, outFile.absolutePath)
                                val mime = proMimeForExt(fmt)
                                val savedUri = withContext(Dispatchers.IO) {
                                    vm.files.saveToDownloads(outFile, outName, mime)
                                }
                                result = SavedOutput(outName, outFile, savedUri, mime)
                            }.onFailure {
                                error = it.message ?: "Conversion failed"
                            }
                            busy = false
                        }
                    },
                    enabled = !busy && chosenTarget != null,
                    modifier = Modifier.fillMaxWidth().height(50.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF16A34A), contentColor = Color.White),
                ) {
                    if (busy) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = Color.White)
                        Spacer(Modifier.width(10.dp))
                        Text("Converting Offline...")
                    } else {
                        Text("Convert to ${chosenTarget?.uppercase(Locale.ROOT).orEmpty()} & Save to Downloads", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        error?.let {
            ProCard {
                Text("Error: $it", color = Color(0xFFEF4444), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
        }

        result?.let { out ->
            ProCard {
                Text("✓ Saved to Downloads!", color = Color(0xFF22C55E), fontWeight = FontWeight.ExtraBold, fontSize = 16.sp)
                Text("${out.name} (${formatBytes(out.localFile.length())})", color = ink, fontSize = 13.sp)
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (DocumentTypes.isOpenable(out.mime, out.name)) {
                        Button(
                            onClick = {
                                vm.toolScreen = null
                                vm.open(out.savedUri)
                            },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp),
                        ) {
                            Text("Open in App")
                        }
                    }
                    OutlinedButton(
                        onClick = { shareLocalFile(context, vm, out.localFile, out.name, out.mime) },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Text("Share")
                    }
                }
            }
        }
    }
}

/**
 * 2. OFFLINE RUST+RAYON ZIP STUDIO (CREATE, INSPECT & SAFE EXTRACT)
 */
@Composable
fun ProZipScreen(vm: AppViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val c = clear
    val ink = if (c.dark) Color.White else Color(0xFF0F172A)
    val muted = if (c.dark) Color(0xFF94A3B8) else Color(0xFF64748B)

    var mode by remember { mutableIntStateOf(0) } // 0 = Create ZIP, 1 = Extract ZIP
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    // Create ZIP state
    var pickedFiles by remember { mutableStateOf<List<StagedFile>>(emptyList()) }
    var zipName by remember { mutableStateOf("Artefact_Bundle.zip") }
    var createdZip by remember { mutableStateOf<SavedOutput?>(null) }

    // Extract ZIP state
    var selectedZip by remember { mutableStateOf<StagedFile?>(null) }
    var zipEntries by remember { mutableStateOf<List<ZipEntryInfo>>(emptyList()) }
    var extractedFiles by remember { mutableStateOf<List<SavedOutput>>(emptyList()) }

    val multiPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            busy = true
            error = null
            createdZip = null
            runCatching {
                val staged = withContext(Dispatchers.IO) {
                    uris.mapIndexed { idx, uri -> proStageUri(context, vm, uri, "zip_in_$idx") }
                }
                pickedFiles = staged
            }.onFailure { error = it.message ?: "Failed to read selected files" }
            busy = false
        }
    }

    val zipPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            busy = true
            error = null
            extractedFiles = emptyList()
            runCatching {
                val staged = withContext(Dispatchers.IO) { proStageUri(context, vm, uri, "zip_open") }
                val entries = withContext(Dispatchers.IO) { zipList(staged.file.absolutePath) }
                selectedZip = staged
                zipEntries = entries
            }.onFailure { error = it.message ?: "Could not inspect ZIP file" }
            busy = false
        }
    }

    ProScreenScaffold(
        title = "ZIP Studio",
        subtitle = "Parallel Rust + Rayon Archive Creator & Safe Extractor",
        onBack = { vm.toolScreen = null },
    ) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            FilterChip(
                selected = mode == 0,
                onClick = { mode = 0; error = null },
                label = { Text("Create ZIP", fontWeight = FontWeight.Bold) },
                modifier = Modifier.weight(1f),
            )
            FilterChip(
                selected = mode == 1,
                onClick = { mode = 1; error = null },
                label = { Text("Extract / View ZIP", fontWeight = FontWeight.Bold) },
                modifier = Modifier.weight(1f),
            )
        }

        if (mode == 0) {
            ProCard {
                Text("Create .zip Archive", fontWeight = FontWeight.Bold, color = ink)
                Button(
                    onClick = { multiPicker.launch(arrayOf("*/*")) },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Text(if (pickedFiles.isEmpty()) "Select Files to Zip" else "Reselect Files (${pickedFiles.size})")
                }
                if (pickedFiles.isNotEmpty()) {
                    pickedFiles.forEach { f ->
                        Text("• ${f.name} (${formatBytes(f.sizeBytes)})", fontSize = 12.sp, color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    OutlinedTextField(
                        value = zipName,
                        onValueChange = { zipName = it },
                        label = { Text("ZIP Filename") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Button(
                        onClick = {
                            scope.launch {
                                busy = true
                                error = null
                                createdZip = null
                                runCatching {
                                    val cleanName = zipName.trim().ifBlank { "Artefact_Bundle.zip" }
                                        .let { if (it.endsWith(".zip", ignoreCase = true)) it else "$it.zip" }
                                    val outDir = File(context.cacheDir, "pro_zip_out/${System.currentTimeMillis()}").apply { mkdirs() }
                                    val outZip = File(outDir, cleanName)
                                    withContext(Dispatchers.IO) {
                                        zipCreate(pickedFiles.map { it.file.absolutePath }, outZip.absolutePath)
                                    }
                                    val savedUri = withContext(Dispatchers.IO) {
                                        vm.files.saveToDownloads(outZip, cleanName, "application/zip")
                                    }
                                    createdZip = SavedOutput(cleanName, outZip, savedUri, "application/zip")
                                }.onFailure { error = it.message ?: "ZIP creation failed" }
                                busy = false
                            }
                        },
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF16A34A), contentColor = Color.White),
                    ) {
                        Text(if (busy) "Compressing..." else "Create ZIP & Save to Downloads", fontWeight = FontWeight.Bold)
                    }
                }
            }

            createdZip?.let { out ->
                ProCard {
                    Text("✓ ZIP Created in Downloads!", color = Color(0xFF22C55E), fontWeight = FontWeight.ExtraBold)
                    Text("${out.name} (${formatBytes(out.localFile.length())})", color = ink, fontSize = 13.sp)
                    OutlinedButton(
                        onClick = { shareLocalFile(context, vm, out.localFile, out.name, "application/zip") },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Text("Share ZIP")
                    }
                }
            }
        } else {
            ProCard {
                Text("Inspect & Extract .zip", fontWeight = FontWeight.Bold, color = ink)
                Button(
                    onClick = { zipPicker.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream", "*/*")) },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Text(if (selectedZip == null) "Choose .zip File" else "Change .zip File")
                }
                selectedZip?.let { z ->
                    Text("${z.name} • ${zipEntries.size} entries", color = Color(0xFF38BDF8), fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    zipEntries.take(25).forEach { e ->
                        Text(
                            text = if (e.isDir) "📁 ${e.name}" else "📄 ${e.name} (${formatBytes(e.uncompressedBytes.toLong())})",
                            fontSize = 12.sp,
                            color = muted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (zipEntries.size > 25) {
                        Text("...and ${zipEntries.size - 25} more items", fontSize = 12.sp, color = muted)
                    }
                    Button(
                        onClick = {
                            scope.launch {
                                busy = true
                                error = null
                                extractedFiles = emptyList()
                                runCatching {
                                    val outDir = File(context.cacheDir, "pro_unzip/${System.currentTimeMillis()}").apply { mkdirs() }
                                    val report = withContext(Dispatchers.IO) {
                                        zipExtract(z.file.absolutePath, outDir.absolutePath)
                                    }
                                    val saved = withContext(Dispatchers.IO) {
                                        report.outputFiles.mapNotNull { path ->
                                            val f = File(path)
                                            if (!f.isFile) return@mapNotNull null
                                            val ext = f.extension
                                            val mime = proMimeForExt(ext)
                                            val uri = vm.files.saveToDownloads(f, f.name, mime)
                                            SavedOutput(f.name, f, uri, mime)
                                        }
                                    }
                                    extractedFiles = saved
                                }.onFailure { error = it.message ?: "Extraction failed" }
                                busy = false
                            }
                        },
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF16A34A), contentColor = Color.White),
                    ) {
                        Text(if (busy) "Extracting..." else "Extract All to Downloads", fontWeight = FontWeight.Bold)
                    }
                }
            }

            if (extractedFiles.isNotEmpty()) {
                ProCard {
                    Text("✓ Extracted ${extractedFiles.size} file(s) to Downloads", color = Color(0xFF22C55E), fontWeight = FontWeight.ExtraBold)
                    extractedFiles.forEach { item ->
                        HorizontalDivider(color = muted.copy(alpha = 0.2f))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(item.name, color = ink, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(formatBytes(item.localFile.length()), color = muted, fontSize = 11.sp)
                            }
                            if (DocumentTypes.isOpenable(item.mime, item.name)) {
                                Button(
                                    onClick = {
                                        vm.toolScreen = null
                                        vm.open(item.savedUri)
                                    },
                                    shape = RoundedCornerShape(10.dp),
                                ) {
                                    Text("Open", fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
            }
        }

        error?.let {
            ProCard {
                Text("Error: $it", color = Color(0xFFEF4444), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

/**
 * 3. PURE OFFLINE FILE <-> QR PACK (SINGLE QR <= 1.6 KB, ANIMATED MULTI-QR <= 250 KB + CRC32)
 */
@Composable
fun ProQrFileScreen(vm: AppViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val c = clear
    val ink = if (c.dark) Color.White else Color(0xFF0F172A)
    val muted = if (c.dark) Color(0xFF94A3B8) else Color(0xFF64748B)

    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var infoMsg by remember { mutableStateOf<String?>(null) }

    var pack by remember { mutableStateOf<QrPackResult?>(null) }
    var frameIndex by remember { mutableIntStateOf(0) }
    var playing by remember { mutableStateOf(true) }
    var fps by remember { mutableIntStateOf(3) }
    var currentBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var currentImage by remember { mutableStateOf<ImageBitmap?>(null) }

    var receivedFile by remember { mutableStateOf<SavedOutput?>(null) }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            busy = true
            error = null
            infoMsg = null
            receivedFile = null
            pack = null
            currentBitmap = null
            currentImage = null
            runCatching {
                val staged = withContext(Dispatchers.IO) { proStageUri(context, vm, uri, "qr_pack") }
                val res = withContext(Dispatchers.IO) { qrPackFile(staged.file.absolutePath) }
                pack = res
                frameIndex = 0
                playing = !res.isSingleQr
            }.onFailure { error = it.message ?: "Could not encode file as Offline QR" }
            busy = false
        }
    }

    val multiScanner = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        if (res.resultCode != Activity.RESULT_OK) return@rememberLauncherForActivityResult
        val chunks = res.data?.getStringArrayListExtra(ProMultiQrScannerActivity.EXTRA_CHUNKS) ?: return@rememberLauncherForActivityResult
        scope.launch {
            busy = true
            error = null
            infoMsg = null
            runCatching {
                val outDir = File(context.cacheDir, "pro_qr_recv/${System.currentTimeMillis()}").apply { mkdirs() }
                val unpacked = withContext(Dispatchers.IO) {
                    qrUnpackChunks(chunks, outDir.absolutePath)
                }
                val outFile = File(unpacked.outputPath)
                val mime = proMimeForExt(outFile.extension)
                val savedUri = withContext(Dispatchers.IO) {
                    vm.files.saveToDownloads(outFile, unpacked.fileName, mime)
                }
                receivedFile = SavedOutput(unpacked.fileName, outFile, savedUri, mime)
            }.onFailure { error = it.message ?: "Failed to restore file from QR chunks" }
            busy = false
        }
    }

    // Re-render current QR frame bitmap whenever pack or frameIndex changes
    LaunchedEffect(pack, frameIndex) {
        val activePack = pack ?: return@LaunchedEffect
        val chunkText = activePack.chunks.getOrNull(frameIndex) ?: return@LaunchedEffect
        val bmp = withContext(Dispatchers.Default) { renderQrBitmap(chunkText, 720) }
        currentBitmap = bmp
        currentImage = bmp.asImageBitmap()
    }

    // Smooth auto-play loop for multi-QR files
    LaunchedEffect(pack, playing, fps) {
        val activePack = pack ?: return@LaunchedEffect
        val total = activePack.chunks.size
        if (total <= 1 || !playing) return@LaunchedEffect
        while (true) {
            delay(1000L / fps.coerceIn(1, 8))
            frameIndex = (frameIndex + 1) % total
        }
    }

    ProScreenScaffold(
        title = "Offline File ↔ QR",
        subtitle = "Zero Internet • Single QR (≤1.6 KB) & Animated Multi-QR (≤250 KB)",
        onBack = { vm.toolScreen = null },
    ) {
        ProCard {
            Text("Send or Receive Any File via QR", fontWeight = FontWeight.Bold, color = ink)
            Text(
                "Images are auto-optimized so large photos fit inside the 250 KB offline QR limit.",
                fontSize = 12.sp,
                color = muted,
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = { filePicker.launch(arrayOf("*/*")) },
                    enabled = !busy,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Text("File → QR", fontWeight = FontWeight.Bold)
                }
                Button(
                    onClick = {
                        multiScanner.launch(Intent(context, ProMultiQrScannerActivity::class.java))
                    },
                    enabled = !busy,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF7C3AED), contentColor = Color.White),
                ) {
                    Text("Scan QR → File", fontWeight = FontWeight.Bold)
                }
            }
        }

        if (busy) {
            ProCard {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                    Text("Processing with Rust engine...", color = ink, fontSize = 13.sp)
                }
            }
        }

        pack?.let { p ->
            val total = p.totalChunks.toInt().coerceAtLeast(1)
            ProCard {
                Text(
                    text = if (p.isSingleQr) "✓ Single Static Offline QR" else "▶ Animated Multi-QR ($total frames)",
                    color = Color(0xFF22C55E),
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 15.sp,
                )
                Text(
                    text = "${p.fileName} • ${formatBytes(p.originalBytes.toLong())} → ${formatBytes(p.compressedBytes.toLong())} compressed • CRC32: ${p.crc32Hex}",
                    color = muted,
                    fontSize = 12.sp,
                )
                if (p.imageOptimized) {
                    Text("★ Photo auto-compressed to fit offline QR cleanly", color = Color(0xFF38BDF8), fontSize = 12.sp)
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color.White)
                        .padding(14.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    val img = currentImage
                    if (img != null) {
                        Image(
                            bitmap = img,
                            contentDescription = "Offline File QR Frame",
                            modifier = Modifier.size(270.dp),
                            contentScale = ContentScale.Fit,
                        )
                    } else {
                        Box(Modifier.size(270.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                        }
                    }
                }

                if (total > 1) {
                    Text(
                        "Frame ${frameIndex + 1} / $total  (Scan with Artefact Pro on other phone)",
                        color = ink,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp,
                    )
                    LinearProgressIndicator(
                        progress = { (frameIndex + 1).toFloat() / total.toFloat() },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { playing = false; frameIndex = (frameIndex - 1 + total) % total },
                            modifier = Modifier.weight(1f),
                        ) { Text("Prev") }
                        Button(
                            onClick = { playing = !playing },
                            modifier = Modifier.weight(1.2f),
                        ) { Text(if (playing) "⏸ Pause" else "▶ Play") }
                        OutlinedButton(
                            onClick = { playing = false; frameIndex = (frameIndex + 1) % total },
                            modifier = Modifier.weight(1f),
                        ) { Text("Next") }
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(2, 3, 5).forEach { speed ->
                            FilterChip(
                                selected = fps == speed,
                                onClick = { fps = speed },
                                label = { Text("${speed} fps") },
                            )
                        }
                    }
                } else {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(
                            onClick = {
                                val bmp = currentBitmap ?: return@Button
                                scope.launch {
                                    runCatching {
                                        val pngFile = withContext(Dispatchers.IO) {
                                            val f = File(context.cacheDir, "pro_qr_img/${System.currentTimeMillis()}.png").apply {
                                                parentFile?.mkdirs()
                                            }
                                            FileOutputStream(f).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                                            vm.files.saveToPictures(f, "QR_${p.fileName}.png", "image/png")
                                            f
                                        }
                                        infoMsg = "Saved QR image to Pictures/Artefact (${pngFile.name})"
                                    }.onFailure { error = it.message ?: "Could not save QR image" }
                                }
                            },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp),
                        ) {
                            Text("Save QR PNG")
                        }
                        OutlinedButton(
                            onClick = {
                                val bmp = currentBitmap ?: return@OutlinedButton
                                scope.launch {
                                    runCatching {
                                        val f = withContext(Dispatchers.IO) {
                                            File(context.cacheDir, "pro_qr_share/${System.currentTimeMillis()}.png").apply {
                                                parentFile?.mkdirs()
                                                FileOutputStream(this).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                                            }
                                        }
                                        shareLocalFile(context, vm, f, "QR_${p.fileName}.png", "image/png")
                                    }.onFailure { error = it.message ?: "Share failed" }
                                }
                            },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp),
                        ) {
                            Text("Share QR")
                        }
                    }
                }
            }
        }

        receivedFile?.let { out ->
            ProCard {
                Text("✓ File Restored from Offline QR!", color = Color(0xFF22C55E), fontWeight = FontWeight.ExtraBold, fontSize = 16.sp)
                Text("${out.name} (${formatBytes(out.localFile.length())}) saved to Downloads", color = ink, fontSize = 13.sp)
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (DocumentTypes.isOpenable(out.mime, out.name)) {
                        Button(
                            onClick = {
                                vm.toolScreen = null
                                vm.open(out.savedUri)
                            },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp),
                        ) {
                            Text("Open File")
                        }
                    }
                    OutlinedButton(
                        onClick = { shareLocalFile(context, vm, out.localFile, out.name, out.mime) },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Text("Share")
                    }
                }
            }
        }

        infoMsg?.let {
            ProCard { Text(it, color = Color(0xFF22C55E), fontSize = 13.sp, fontWeight = FontWeight.SemiBold) }
        }
        error?.let {
            ProCard { Text("Error: $it", color = Color(0xFFEF4444), fontSize = 13.sp, fontWeight = FontWeight.SemiBold) }
        }
    }
}

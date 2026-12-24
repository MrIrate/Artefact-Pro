package com.chethan616.clearpdf.ui.home

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.widget.Toast
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.chethan616.clearpdf.R
import com.chethan616.clearpdf.ui.glass.GlassPill
import com.chethan616.clearpdf.ui.glass.GlassSheet
import com.chethan616.clearpdf.ui.glass.GlassTextField
import com.chethan616.clearpdf.ui.theme.ClearType
import com.chethan616.clearpdf.ui.theme.clear
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class ContactQr(val name: String, val phone: String, val email: String, val link: String) {
    fun vCard(): String {
        fun escape(s: String) = s.replace("\\", "\\\\").replace("\r\n", "\n").replace('\r', '\n')
            .replace("\n", "\\n").replace(";", "\\;").replace(",", "\\,")
        return buildList {
            add("BEGIN:VCARD")
            add("VERSION:3.0")
            add("N:${escape(name)};;;;")
            add("FN:${escape(name)}")
            if (phone.isNotEmpty()) add("TEL:${escape(phone)}")
            if (email.isNotEmpty()) add("EMAIL:${escape(email)}")
            if (link.isNotEmpty()) add("URL:${escape(link)}")
            add("END:VCARD")
        }.joinToString("\r\n", postfix = "\r\n")
    }

    fun bitmap(): Bitmap {
        val matrix = QRCodeWriter().encode(vCard(), BarcodeFormat.QR_CODE, 768, 768,
            mapOf(EncodeHintType.CHARACTER_SET to "UTF-8", EncodeHintType.MARGIN to 4))
        val pixels = IntArray(matrix.width * matrix.height) { i ->
            if (matrix[i % matrix.width, i / matrix.width]) android.graphics.Color.BLACK else android.graphics.Color.WHITE
        }
        return Bitmap.createBitmap(pixels, matrix.width, matrix.height, Bitmap.Config.ARGB_8888)
    }
}

@Synchronized
private fun shareIntent(context: Context, image: Bitmap, contact: ContactQr): Intent {
    val dir = File(context.cacheDir, "contact-qr").apply { mkdirs() }
    val digest = java.security.MessageDigest.getInstance("SHA-256").digest(contact.vCard().toByteArray())
    val file = File(dir, digest.joinToString("") { "%02x".format(it) } + ".png")
    if (!file.exists()) {
        val tmp = File.createTempFile("contact-", ".tmp", dir)
        try {
            tmp.outputStream().use { check(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            check(tmp.renameTo(file))
        } finally {
            tmp.delete()
        }
    }
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    return Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM, uri).apply {
        clipData = ClipData.newUri(context.contentResolver, "QR", uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
}

internal fun savedContactQr(context: Context): ContactQr {
    val prefs = context.getSharedPreferences("my_contact_qr", Context.MODE_PRIVATE)
    return ContactQr(prefs.getString("name", "").orEmpty(), prefs.getString("phone", "").orEmpty(),
        prefs.getString("email", "").orEmpty(), prefs.getString("link", "").orEmpty())
}

@Composable
internal fun MyQrSheet(close: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("my_contact_qr", Context.MODE_PRIVATE) }
    var saved by remember { mutableStateOf(savedContactQr(context)) }
    var editing by rememberSaveable { mutableStateOf(saved.name.isBlank()) }
    var name by rememberSaveable { mutableStateOf(saved.name) }
    var phone by rememberSaveable { mutableStateOf(saved.phone) }
    var email by rememberSaveable { mutableStateOf(saved.email) }
    var link by rememberSaveable { mutableStateOf(saved.link) }
    val scope = rememberCoroutineScope()
    GlassSheet(close, title = stringResource(R.string.my_qr)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            if (editing) {
                Text(stringResource(R.string.my_qr_hint), color = clear.inkSoft)
                Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(vertical = 12.dp)) {
                    GlassTextField(name, { name = it.take(100) }, stringResource(R.string.common_your_name))
                    GlassTextField(phone, { phone = it.take(50) }, stringResource(R.string.my_qr_phone), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone))
                    GlassTextField(email, { email = it.take(160) }, stringResource(R.string.sign_section_email), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email))
                    GlassTextField(link, { link = it.take(240) }, stringResource(R.string.my_qr_link), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                }
                if (name.isNotBlank()) GlassPill(onClick = {
                    saved = ContactQr(name.trim(), phone.trim(), email.trim(), link.trim())
                    prefs.edit().putString("name", saved.name).putString("phone", saved.phone)
                        .putString("email", saved.email).putString("link", saved.link).apply()
                    editing = false
                }) { Text(stringResource(R.string.my_qr_show), color = clear.ink) }
            } else {
                val bitmap by produceState<Bitmap?>(null, saved) { value = withContext(Dispatchers.Default) { saved.bitmap() } }
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
                    .background(Brush.linearGradient(listOf(Color(0xff173d49), Color(0xff185a58), Color(0xff27334e))))
                    .drawBehind {
                        for (radius in listOf(50.dp, 78.dp, 106.dp)) drawCircle(Color.White.copy(alpha = .12f),
                            radius.toPx(), Offset(size.width, 0f), style = Stroke(1.dp.toPx()))
                    }.padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(saved.name, style = ClearType.Title, color = Color.White)
                    Text(stringResource(R.string.my_qr_scan), style = ClearType.Caption, color = Color.White)
                    bitmap?.let { Image(it.asImageBitmap(), stringResource(R.string.my_qr), Modifier.size(204.dp)) }
                    listOf(saved.phone, saved.email, saved.link).filter { it.isNotEmpty() }.forEach {
                        Text(it, style = ClearType.Caption, color = Color.White)
                    }
                }
                Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GlassPill(onClick = { editing = true }) { Text(stringResource(R.string.my_qr_edit), color = clear.ink) }
                    bitmap?.let { image -> GlassPill(onClick = { scope.launch {
                        try {
                            val intent = withContext(Dispatchers.IO) { shareIntent(context, image, saved) }
                            context.startActivity(Intent.createChooser(intent, null))
                        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                        catch (_: Exception) { Toast.makeText(context, R.string.my_qr_error, Toast.LENGTH_SHORT).show() }
                    } }) { Text(stringResource(R.string.my_qr_share), color = clear.ink) } }
                }
            }
        }
    }
}

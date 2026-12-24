package com.chethan616.clearpdf.ui.qr

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.chethan616.clearpdf.R
import com.chethan616.clearpdf.ui.AppViewModel
import com.chethan616.clearpdf.ui.desk.ScreenHeader
import com.chethan616.clearpdf.ui.theme.clear

@Composable
internal fun CodeToolkit(vm: AppViewModel) {
    val context = LocalContext.current
    var type by rememberSaveable { mutableStateOf(QrType.Link) }
    var payload by rememberSaveable { mutableStateOf<String?>(null) }
    var library by rememberSaveable { mutableStateOf(false) }
    var initialStyle by rememberSaveable(stateSaver = styleSaver) { mutableStateOf(QrStyle()) }
    var picking by rememberSaveable { mutableStateOf(true) }
    val close = { if (payload != null) payload = null else if (library) library = false else if (!picking) picking = true else vm.toolScreen = null }
    BackHandler(onBack = close)
    QrDesk {
    Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ScreenHeader(null, stringResource(if (picking || payload != null) R.string.code_title else type.title), onBack = close)
        val content = payload
        if (content != null) {
            QrPreview(vm, content, initialStyle)
            TextButton({ payload = null }) { Text(stringResource(if (library) R.string.qr_library else R.string.qr_edit_content)) }
        } else if (library) {
            QrShelf({ value, style -> initialStyle = style; payload = value }, { vm.tell(it) })
        } else {
            if (picking) OutlinedButton({ library = true }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.qr_library)) }
            if (picking) TypeGrid { type = it; picking = false }
        }
        key(type) {
            var fields by rememberSaveable {
                val values = if (type == QrType.Contact) {
                    val contact = com.chethan616.clearpdf.ui.home.savedContactQr(context)
                    arrayOf(contact.name, contact.phone, contact.email, contact.link)
                } else Array(type.fields.size) { "" }
                mutableStateOf(values)
            }
            var security by rememberSaveable { mutableStateOf("WPA") }
            var error by rememberSaveable { mutableStateOf(false) }
            if (!picking && content == null && !library) {
                DeskPanel(stringResource(R.string.qr_details)) {
                if (type == QrType.Wifi) {
                    Text(stringResource(R.string.qr_wifi_hint), color = clear.ink)
                    Row { listOf("WPA", "WEP", "nopass").forEach {
                        FilterChip(security == it, { security = it }, { Text(if (it == "nopass") stringResource(R.string.qr_open_network) else it) })
                    } }
                }
                type.fields.forEachIndexed { i, label ->
                    if (!(type == QrType.Wifi && i == 1 && security == "nopass")) {
                        OutlinedTextField(fields[i], { next ->
                            fields = fields.copyOf().also { it[i] = next.take(4096) }; error = false
                        }, Modifier.fillMaxWidth(), label = { Text(stringResource(label)) })
                    }
                }
                }
                if (error) Text(stringResource(R.string.qr_invalid), color = clear.ink)
                Button({
                    initialStyle = QrStyle()
                    payload = runCatching { type.encode(fields.toList(), security) }.getOrNull()
                    error = payload == null
                }) { Text(stringResource(R.string.qr_generate)) }
            }
        }
    }
    }
}

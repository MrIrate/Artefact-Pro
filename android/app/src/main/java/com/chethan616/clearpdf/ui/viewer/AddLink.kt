package com.chethan616.clearpdf.ui.viewer

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.chethan616.clearpdf.R
import com.chethan616.clearpdf.ui.AppViewModel
import com.chethan616.clearpdf.ui.OpenDocument
import com.chethan616.clearpdf.ui.glass.GlassDialog
import com.chethan616.clearpdf.ui.glass.GlassTextField
import com.chethan616.clearpdf.ui.home.scannedWebLink
import com.chethan616.clearpdf.ui.theme.clear

/** Both points are in displayed page coordinates, regardless of zoom or drag direction. */
internal fun linkBounds(a: PagePoint, b: PagePoint) =
    Rect(minOf(a.x, b.x), minOf(a.y, b.y), maxOf(a.x, b.x), maxOf(a.y, b.y))

@Composable
internal fun AddLinkOverlay(vm: AppViewModel, doc: OpenDocument) {
    val viewer = doc.viewer
    var start by remember(doc) { mutableStateOf<PagePoint?>(null) }
    var end by remember(doc) { mutableStateOf<PagePoint?>(null) }
    var choosing by remember(doc) { mutableStateOf(false) }
    Canvas(Modifier.fillMaxSize().pointerInput(doc, choosing) {
        if (choosing) return@pointerInput
        awaitEachGesture {
            val down = awaitFirstDown()
            val at = viewer.screenToPage(down.position) ?: return@awaitEachGesture
            down.consume()
            start = at
            end = at
            do {
                val event = awaitPointerEvent()
                val point = event.changes.singleOrNull() ?: break
                if (point.id != down.id || point.isConsumed) break
                end = viewer.screenToPageOf(at.page, point.position)
                point.consume()
                if (!point.pressed) {
                    val to = end
                    choosing = to != null && kotlin.math.abs(to.x - at.x) >= 2f && kotlin.math.abs(to.y - at.y) >= 2f
                    break
                }
            } while (true)
            if (!choosing) { start = null; end = null }
        }
    }) {
        val a = start ?: return@Canvas
        val b = end ?: return@Canvas
        val rect = linkBounds(a, b)
        val tl = viewer.pageToScreen(a.page, rect.left, rect.top)
        val br = viewer.pageToScreen(a.page, rect.right, rect.bottom)
        val color = Color(0xff448aff)
        val size = Size(br.x - tl.x, br.y - tl.y)
        drawRect(color.copy(alpha = .2f), tl, size)
        drawRect(color, tl, size, style = Stroke(2.dp.toPx()))
    }
    if (!choosing) return
    val a = start ?: return
    val b = end ?: return
    var web by rememberSaveable { mutableStateOf(true) }
    var url by rememberSaveable { mutableStateOf("") }
    var number by rememberSaveable { mutableStateOf("") }
    val address = scannedWebLink(url.trim())
    val page = number.toIntOrNull()?.takeIf { it in 1..doc.pageCount }
    val close = { vm.editMode = EditMode.Select }
    GlassDialog(onDismiss = close, title = stringResource(R.string.edit_add_link),
        dismiss = stringResource(R.string.common_cancel), confirm = stringResource(R.string.edit_add_link),
        confirmEnabled = if (web) address != null else page != null, onConfirm = {
            val destination = if (web) "url" to address else "to_page" to page
            val rect = linkBounds(a, b)
            vm.runTool(doc, "link_add", mapOf(destination, "page" to a.page + 1,
                "rect" to listOf(rect.left, rect.top, rect.right, rect.bottom)))
            close()
        }) {
        for (isWeb in listOf(true, false)) {
            Row(Modifier.fillMaxWidth().selectable(selected = web == isWeb, role = Role.RadioButton,
                onClick = { web = isWeb }).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected = web == isWeb, onClick = null)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(if (isWeb) R.string.edit_link_web else R.string.edit_link_page), color = clear.ink)
            }
        }
        if (web) GlassTextField(url, { url = it }, stringResource(R.string.edit_link_address),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
        else GlassTextField(number, { number = it }, stringResource(R.string.edit_link_number, doc.pageCount),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
    }
}

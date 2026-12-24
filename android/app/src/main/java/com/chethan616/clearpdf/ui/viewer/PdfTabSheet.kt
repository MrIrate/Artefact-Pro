package com.chethan616.clearpdf.ui.viewer

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.chethan616.clearpdf.R
import com.chethan616.clearpdf.ui.AppViewModel
import com.chethan616.clearpdf.ui.FilePickKind
import com.chethan616.clearpdf.ui.LucideIcons
import com.chethan616.clearpdf.ui.OpenDocument
import com.chethan616.clearpdf.ui.PdfSheet
import com.chethan616.clearpdf.ui.SheetDivider
import com.chethan616.clearpdf.ui.SheetTitle
import com.chethan616.clearpdf.ui.glass.GlassPill
import com.chethan616.clearpdf.ui.glass.LocalGlassInk
import com.chethan616.clearpdf.ui.glass.RoundedRectangle
import com.chethan616.clearpdf.ui.pdfColors
import com.chethan616.clearpdf.ui.theme.ClearType

@Composable
internal fun PdfTabSheet(vm: AppViewModel, current: OpenDocument, onDismiss: () -> Unit) {
    val colors = pdfColors
    PdfSheet(onDismiss = onDismiss, dim = true) {
        SheetTitle(stringResource(R.string.pdf_tabs))
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 12.dp)) {
            for (doc in vm.openDocuments) {
                val active = doc === current
                Row(
                    Modifier.fillMaxWidth().clip(RoundedRectangle(12.dp))
                        .background(if (active) colors.accent.copy(alpha = 0.14f) else Color.Transparent)
                        .selectable(selected = active, role = Role.Tab, onClick = {
                            vm.switchPdf(doc)
                            onDismiss()
                        }).heightIn(min = 58.dp).padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(LucideIcons.FileText, null, tint = if (active) colors.accent else colors.icon)
                    Column(Modifier.weight(1f)) {
                        Text(doc.name, style = ClearType.BodyStrong, color = colors.text,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val page = (doc.pendingPage ?: doc.viewer.currentPage) + 1
                        Text(stringResource(R.string.desk_page_of, page, doc.pageCount),
                            style = ClearType.Caption, color = colors.textSecondary)
                    }
                    if (active) Icon(LucideIcons.Check, null, tint = colors.accent)
                }
            }
        }
        SheetDivider()
        GlassPill(
            onClick = {
                onDismiss()
                vm.pickFiles(FilePickKind.PdfTab)
            },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            tint = colors.button,
        ) {
            Icon(LucideIcons.Plus, null, tint = LocalGlassInk.current, modifier = Modifier.size(18.dp))
            Text(stringResource(R.string.pdf_open_tab), style = ClearType.BodyStrong, color = LocalGlassInk.current)
        }
    }
}

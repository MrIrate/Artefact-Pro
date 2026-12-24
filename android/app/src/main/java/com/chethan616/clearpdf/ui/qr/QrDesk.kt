package com.chethan616.clearpdf.ui.qr

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.chethan616.clearpdf.ui.LucideIcons
import com.chethan616.clearpdf.ui.home.cardPaint
import com.chethan616.clearpdf.ui.theme.*

@Composable
internal fun QrDesk(content: @Composable () -> Unit) {
    val c = clear
    val paper = c.tone(Tone.Paper)
    val accent = c.tone(Tone.Sky)
    val base = if (c.dark) darkColorScheme() else lightColorScheme()
    MaterialTheme(colorScheme = base.copy(primary = accent.accent, onPrimary = accent.top,
        surface = paper.top, onSurface = c.ink, onSurfaceVariant = c.inkSoft,
        secondaryContainer = accent.top, onSecondaryContainer = accent.ink), content = content)
}

@Composable
internal fun DeskPanel(title: String, tone: Tone = Tone.Paper, body: @Composable ColumnScope.() -> Unit) {
    val paint = clear.tone(tone)
    Column(Modifier.fillMaxWidth().cardPaint(paint).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(title, style = if (clear.clean) ClearType.BodyStrong else ClearType.Title, color = paint.ink)
        body()
    }
}

@Composable
internal fun TypeGrid(select: (QrType) -> Unit) {
    val icons = listOf(LucideIcons.Link, LucideIcons.FileText, LucideIcons.UserRound, LucideIcons.Network,
        LucideIcons.MessageSquareText, LucideIcons.Hash, LucideIcons.MessagesSquare, LucideIcons.Pin, LucideIcons.Clock)
    val tones = listOf(Tone.Sky, Tone.Butter, Tone.Blush, Tone.Sage, Tone.Lavender, Tone.Peach, Tone.Orchid, Tone.Sky, Tone.Butter)
    QrType.entries.chunked(2).forEach { row ->
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            row.forEach { type ->
                val paint = clear.tone(tones[type.ordinal])
                Row(Modifier.weight(1f).cardPaint(paint).clickable { select(type) }
                    .heightIn(min = 72.dp).padding(14.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(icons[type.ordinal], null, Modifier.size(23.dp), tint = paint.accent)
                    Text(stringResource(type.title), style = ClearType.BodyStrong, color = paint.ink)
                }
            }
            if (row.size == 1) Spacer(Modifier.weight(1f))
        }
    }
}

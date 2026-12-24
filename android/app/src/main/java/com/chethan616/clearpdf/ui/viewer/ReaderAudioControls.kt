package com.chethan616.clearpdf.ui.viewer

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.chethan616.clearpdf.AudioCommand
import com.chethan616.clearpdf.LocalAudio
import com.chethan616.clearpdf.R
import com.chethan616.clearpdf.ui.LucideIcons
import com.chethan616.clearpdf.ui.SheetCircleButton
import com.chethan616.clearpdf.ui.pdfColors
import com.chethan616.clearpdf.ui.glass.glass
import com.chethan616.clearpdf.ui.theme.ClearType
import com.chethan616.clearpdf.ui.theme.clear

@Composable
internal fun ReaderAudioControls() {
    val track = LocalAudio.track ?: return
    val context = LocalContext.current
    val colors = pdfColors
    val shape = RoundedCornerShape(24.dp)
    val surface = if (clear.clean) Modifier.background(colors.surface, shape) else Modifier.glass(shape)
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp).then(surface).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(track.title, Modifier.weight(1f), style = ClearType.Label, color = colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
        SheetCircleButton(LucideIcons.ChevronLeft, stringResource(R.string.viewer_find_previous), { LocalAudio.command(context, AudioCommand.Previous) })
        SheetCircleButton(if (LocalAudio.playing) LucideIcons.Pause else LucideIcons.Play,
            stringResource(if (LocalAudio.playing) R.string.common_pause else R.string.common_play), { LocalAudio.command(context, AudioCommand.Toggle) })
        SheetCircleButton(LucideIcons.ChevronRight, stringResource(R.string.viewer_find_next), { LocalAudio.command(context, AudioCommand.Next) })
        SheetCircleButton(LucideIcons.RotateCcw, stringResource(if (LocalAudio.looping) R.string.audio_disable_loop else R.string.audio_enable_loop),
            { LocalAudio.command(context, AudioCommand.Loop) }, tint = if (LocalAudio.looping) colors.accent else colors.text)
        SheetCircleButton(LucideIcons.X, stringResource(R.string.service_action_stop), { LocalAudio.command(context, AudioCommand.Stop) })
    }
}

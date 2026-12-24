package com.chethan616.clearpdf.ui.home

import android.content.Context
import com.chethan616.clearpdf.AudioTrack
import com.chethan616.clearpdf.LocalAudio
import com.chethan616.clearpdf.R
import com.chethan616.clearpdf.notes.Note
import com.chethan616.clearpdf.ui.AppViewModel

internal fun playDeskAudio(context: Context, vm: AppViewModel, note: Note) {
    val tracks = vm.notes.all.mapNotNull { entry ->
        entry.audio?.let { name ->
            AudioTrack(entry.id, entry.title.ifBlank { context.getString(R.string.voice_note) }, vm.notes.file(name))
        }
    }
    LocalAudio.select(context, note.id, tracks)
}

package com.chethan616.clearpdf.ui

import android.app.NotificationManager
import android.content.Intent
import android.graphics.pdf.PdfDocument
import android.media.session.MediaController
import android.media.session.MediaSession
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasAnySibling
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.core.content.FileProvider
import androidx.lifecycle.SavedStateHandle
import androidx.test.platform.app.InstrumentationRegistry
import com.chethan616.clearpdf.LocalAudio
import com.chethan616.clearpdf.LocalAudioService
import com.chethan616.clearpdf.R
import com.chethan616.clearpdf.ui.viewer.VoiceRecorder
import java.io.File
import java.io.RandomAccessFile
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class LocalAudioTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun clean() = playWhileReading(clean = true)
    @Test fun liquidGlass() = playWhileReading(clean = false)

    private fun playWhileReading(clean: Boolean) {
        val activity = ui.activity
        val context = activity.applicationContext
        val dir = File(context.cacheDir, "share/test-${UUID.randomUUID()}").apply { mkdirs() }
        val wav = File(dir, "Study track.wav")
        RandomAccessFile(wav, "rw").use {
            val size = 16_000L * 2 * 120
            VoiceRecorder.writeWavHeader(it, size, 16_000)
            val tone = ByteArray(32_000)
            for (sample in 0 until 16_000) {
                val amplitude = (1000 * kotlin.math.sin(2 * Math.PI * 440 * sample / 16_000)).toInt()
                tone[2 * sample] = amplitude.toByte()
                tone[2 * sample + 1] = (amplitude shr 8).toByte()
            }
            repeat(120) { _ -> it.write(tone) }
        }
        val second = wav.copyTo(File(dir, "Lecture track.wav"))
        val pdf = File(dir, "Study.pdf")
        val document = PdfDocument()
        try {
            document.finishPage(document.startPage(PdfDocument.PageInfo.Builder(400, 600, 1).create()))
            pdf.outputStream().use(document::writeTo)
        } finally {
            document.close()
        }
        val vm = ui.runOnUiThread {
            AppViewModel(activity.application, SavedStateHandle()).apply {
                finishOnboarding()
                updateCleanAppearance(clean)
            }
        }
        ui.setContent { ClearApp(vm, {}, {}) }
        try {
            ui.waitUntil(15_000) { vm.notes.loaded }
            for (source in listOf(second, wav)) {
                ui.runOnIdle {
                    vm.onAudioPicked(FileProvider.getUriForFile(context, "${context.packageName}.files", source))
                }
                ui.waitUntil(15_000) { vm.notes.all.any { it.title == source.nameWithoutExtension } }
            }
            ui.onNodeWithText(wav.nameWithoutExtension).performClick()
            ui.waitUntil(15_000) { LocalAudio.playing && LocalAudio.positionMs > 0 }
            val track = LocalAudio.track
            ui.runOnIdle { vm.open(Uri.fromFile(pdf)) }
            ui.waitUntil(30_000) { vm.document?.name == pdf.name && !vm.opening }
            ui.onNodeWithContentDescription(context.getString(R.string.viewer_find_next)).performClick()
            ui.waitUntil(10_000) { LocalAudio.track?.title == second.nameWithoutExtension && LocalAudio.playing }
            ui.onNodeWithContentDescription(context.getString(R.string.viewer_find_previous)).performClick()
            ui.waitUntil(10_000) { LocalAudio.track == track && LocalAudio.playing }
            ui.onNodeWithContentDescription(context.getString(R.string.common_pause)).performClick()
            ui.waitUntil(5_000) { !LocalAudio.playing }
            ui.onNode(hasText(wav.nameWithoutExtension) and hasAnySibling(
                hasContentDescription(context.getString(R.string.audio_enable_loop))
            )).assertIsDisplayed()
            ui.onNodeWithContentDescription(context.getString(R.string.audio_enable_loop)).performClick()
            ui.waitUntil(5_000) { LocalAudio.looping }
            ui.onNodeWithContentDescription(context.getString(R.string.common_play)).performClick()
            ui.waitUntil(5_000) { LocalAudio.playing }
            val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
            automation.executeShellCommand("input keyevent KEYCODE_HOME").close()
            ui.waitUntil(10_000) { !activity.hasWindowFocus() }
            val at = LocalAudio.positionMs
            ui.waitUntil(10_000) { LocalAudio.positionMs > at + 1000 }
            assertEquals(track, LocalAudio.track)
            val notification = context.getSystemService(NotificationManager::class.java).activeNotifications
                .first { it.notification.extras.containsKey(android.app.Notification.EXTRA_MEDIA_SESSION) }.notification
            val token = notification.extras.getParcelable<MediaSession.Token>(android.app.Notification.EXTRA_MEDIA_SESSION)!!
            val transport = MediaController(context, token).transportControls
            transport.pause()
            ui.waitUntil(5_000) { !LocalAudio.playing }
            transport.play()
            ui.waitUntil(5_000) { LocalAudio.playing }
            transport.stop()
            ui.waitUntil(5_000) { LocalAudio.track == null }
        } finally {
            context.stopService(Intent(context, LocalAudioService::class.java))
            ui.runOnUiThread { vm.notes.all.filter { it.title in setOf(wav.nameWithoutExtension, second.nameWithoutExtension) }.forEach { vm.notes.delete(it.id) } }
            dir.deleteRecursively()
        }
    }
}

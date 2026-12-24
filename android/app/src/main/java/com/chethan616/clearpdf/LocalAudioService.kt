package com.chethan616.clearpdf

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.MediaPlayer
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File

internal enum class AudioCommand { Toggle, Previous, Next, Loop, Stop }

internal data class AudioTrack(val id: String, val title: String, val file: File)

/** Home and the reader observe the same session without owning its lifetime. */
internal object LocalAudio {
    var track by mutableStateOf<AudioTrack?>(null)
        internal set
    var playing by mutableStateOf(false)
        internal set
    var durationMs by mutableIntStateOf(0)
        internal set
    var positionMs by mutableIntStateOf(0)
        internal set
    var looping by mutableStateOf(false)
        internal set
    internal var queue = emptyList<AudioTrack>()
    fun select(context: Context, id: String, tracks: List<AudioTrack>) {
        queue = tracks
        context.startForegroundService(Intent(context, LocalAudioService::class.java).putExtra("id", id))
    }
    fun command(context: Context, action: AudioCommand) {
        context.startService(Intent(context, LocalAudioService::class.java).setAction(action.name))
    }
}

class LocalAudioService : Service() {
    private lateinit var session: MediaSession
    private val manager by lazy { getSystemService(AudioManager::class.java) }
    private val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
    private val focus by lazy {
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(attributes)
            .setOnAudioFocusChangeListener { change ->
                if (change < 0 && !destroyed) pause()
            }.build()
    }
    private val noisy = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = pause()
    }
    private val handler = Handler(Looper.getMainLooper())
    private var player: MediaPlayer? = null
    private var prepared = false
    private var autoplay = false
    private var destroyed = false
    private val tick = object : Runnable {
        override fun run() {
            if (LocalAudio.playing) {
                LocalAudio.positionMs = player?.currentPosition ?: 0
                handler.postDelayed(this, 250)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel("localAudio", getString(R.string.desk_filter_audio), NotificationManager.IMPORTANCE_LOW))
        registerReceiver(noisy, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
        session = MediaSession(this, "Artefact local audio").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() = play()
                override fun onPause() = pause()
                override fun onStop() = stopSelf()
                override fun onSkipToPrevious() = skip(-1)
                override fun onSkipToNext() = skip(1)
                override fun onSeekTo(pos: Long) {
                    if (prepared) {
                        player?.seekTo(pos.coerceIn(0, LocalAudio.durationMs.toLong()), MediaPlayer.SEEK_CLOSEST)
                    }
                }
            })
            setPlaybackToLocal(attributes)
            isActive = true
        }
    }

    override fun onBind(intent: Intent?) = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val id = intent?.getStringExtra("id")
        if (id != null) {
            publish(foreground = true)
            val selected = LocalAudio.queue.firstOrNull { it.id == id }
            if (selected == null) stopSelf()
            else if (LocalAudio.track?.id == id) toggle() else load(selected)
        } else if (LocalAudio.track == null) {
            stopSelf()
        } else when (intent?.action) {
            AudioCommand.Toggle.name -> toggle()
            AudioCommand.Previous.name -> skip(-1)
            AudioCommand.Next.name -> skip(1)
            AudioCommand.Loop.name -> {
                LocalAudio.looping = !LocalAudio.looping
                if (prepared) player?.isLooping = LocalAudio.looping
            }
            else -> stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun skip(step: Int) {
        val index = LocalAudio.queue.indexOfFirst { it.id == LocalAudio.track?.id }
        LocalAudio.queue.getOrNull(index + step)?.let(::load)
    }

    private fun load(track: AudioTrack) {
        handler.removeCallbacks(tick)
        player?.release()
        LocalAudio.track = track
        LocalAudio.playing = false
        LocalAudio.positionMs = 0
        LocalAudio.durationMs = 0
        prepared = false
        autoplay = true
        val p = MediaPlayer()
        player = p
        try {
            p.setAudioAttributes(attributes)
            p.setDataSource(track.file.absolutePath)
            p.setOnPreparedListener {
                if (!destroyed && player === it) {
                    prepared = true
                    LocalAudio.durationMs = it.duration
                    it.isLooping = LocalAudio.looping
                    if (autoplay) play() else publish()
                }
            }
            p.setOnCompletionListener {
                if (!destroyed && player === it) {
                    val index = LocalAudio.queue.indexOfFirst { entry -> entry.id == track.id }
                    val next = LocalAudio.queue.getOrNull(index + 1)
                    if (next != null && index >= 0) load(next) else stopSelf()
                }
            }
            p.setOnErrorListener { failed, _, _ ->
                if (!destroyed && player === failed) fail()
                true
            }
            p.setOnSeekCompleteListener {
                if (!destroyed && player === it) {
                    LocalAudio.positionMs = it.currentPosition
                    publish()
                }
            }
            p.prepareAsync()
            publish()
        } catch (_: Exception) { fail() }
    }

    private fun fail() {
        Toast.makeText(this, R.string.audio_playback_failed, Toast.LENGTH_SHORT).show()
        stopSelf()
    }
    private fun toggle() {
        if (LocalAudio.playing || (!prepared && autoplay)) pause() else play()
    }
    private fun play() {
        autoplay = true
        if (!prepared || LocalAudio.playing) return
        publish(foreground = true) // Foreground playback is required before requesting focus on Android 15+.
        if (manager.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            pause()
            return
        }
        player?.start()
        LocalAudio.playing = true
        tick.run()
        publish()
    }
    private fun pause() {
        autoplay = false
        if (LocalAudio.playing) player?.pause()
        LocalAudio.playing = false
        handler.removeCallbacks(tick)
        manager.abandonAudioFocusRequest(focus)
        publish()
    }

    private fun publish(foreground: Boolean = LocalAudio.playing || (!prepared && autoplay)) {
        val playing = LocalAudio.playing
        val title = LocalAudio.track?.title ?: getString(R.string.desk_filter_audio)
        session.setMetadata(MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, title)
            .putLong(MediaMetadata.METADATA_KEY_DURATION, LocalAudio.durationMs.toLong()).build())
        session.setPlaybackState(PlaybackState.Builder()
            .setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or
                PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS or PlaybackState.ACTION_SEEK_TO or PlaybackState.ACTION_STOP)
            .setState(if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED, LocalAudio.positionMs.toLong(), if (playing) 1f else 0f).build())
        fun command(action: AudioCommand) = PendingIntent.getService(this, 0, Intent(this, LocalAudioService::class.java)
            .setAction(action.name), PendingIntent.FLAG_IMMUTABLE)
        val notification = Notification.Builder(this, "localAudio").setSmallIcon(R.drawable.ic_stat_read_aloud)
            .setContentTitle(title).setOnlyAlertOnce(true).setShowWhen(false).setOngoing(playing)
            .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE))
            .setDeleteIntent(command(AudioCommand.Stop))
            .addAction(android.R.drawable.ic_media_previous, getString(R.string.viewer_find_previous), command(AudioCommand.Previous))
            .addAction(if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
                getString(if (playing) R.string.common_pause else R.string.common_play), command(AudioCommand.Toggle))
            .addAction(android.R.drawable.ic_media_next, getString(R.string.viewer_find_next), command(AudioCommand.Next))
            .setStyle(Notification.MediaStyle().setMediaSession(session.sessionToken).setShowActionsInCompactView(0, 1, 2)).build()
        if (foreground) {
            startForeground(NOTIFICATION_ID, notification)
        } else {
            stopForeground(STOP_FOREGROUND_DETACH)
            getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification)
        }
    }

    private companion object { const val NOTIFICATION_ID = 290 }

    override fun onTaskRemoved(rootIntent: Intent?) = stopSelf()
    override fun onDestroy() {
        destroyed = true
        handler.removeCallbacks(tick)
        getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
        unregisterReceiver(noisy)
        manager.abandonAudioFocusRequest(focus)
        player?.release()
        player = null
        session.release()
        LocalAudio.playing = false
        LocalAudio.track = null
        LocalAudio.positionMs = 0
        LocalAudio.durationMs = 0
        LocalAudio.looping = false
        LocalAudio.queue = emptyList()
        super.onDestroy()
    }
}

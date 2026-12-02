package com.example.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.random.Random

data class AudioTrackItem(
    val recordId: Long,
    val uri: String,
    val title: String,
    val author: String,
    val thumbnailUrl: String?
)

data class AudioPlaybackState(
    val recordId: Long? = null,
    val title: String = "",
    val author: String = "",
    val thumbnailUrl: String? = null,
    val isPlaying: Boolean = false,
    val isLooping: Boolean = false,
    val isShuffle: Boolean = false,
    val queueSize: Int = 0,
    val currentIndex: Int = 0
)

class AudioPlaybackService : Service() {

    private var mediaPlayer: MediaPlayer? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PLAY_QUEUE -> {
                val idx = intent.getIntExtra(EXTRA_INDEX, 0)
                playTrackAtIndex(idx)
            }
            ACTION_TOGGLE -> {
                val mp = mediaPlayer
                if (mp != null) {
                    if (mp.isPlaying) {
                        mp.pause()
                        _state.value = _state.value.copy(isPlaying = false)
                    } else {
                        mp.start()
                        _state.value = _state.value.copy(isPlaying = true)
                    }
                    updateNotification()
                }
            }
            ACTION_NEXT -> playNextTrack()
            ACTION_PREV -> playPrevTrack()
            ACTION_TOGGLE_LOOP -> {
                val nextLoop = !_state.value.isLooping
                mediaPlayer?.isLooping = nextLoop
                _state.value = _state.value.copy(isLooping = nextLoop)
                updateNotification()
            }
            ACTION_TOGGLE_SHUFFLE -> {
                _state.value = _state.value.copy(isShuffle = !_state.value.isShuffle)
                updateNotification()
            }
            ACTION_STOP -> stopPlaybackAndSelf()
        }
        return START_NOT_STICKY
    }

    private fun playNextTrack() {
        val q = currentQueue
        if (q.isEmpty()) return
        val cur = _state.value.currentIndex
        val nextIdx = if (_state.value.isShuffle && q.size > 1) {
            var r = Random.nextInt(q.size)
            if (r == cur) r = (cur + 1) % q.size
            r
        } else {
            (cur + 1) % q.size
        }
        playTrackAtIndex(nextIdx)
    }

    private fun playPrevTrack() {
        val q = currentQueue
        if (q.isEmpty()) return
        val cur = _state.value.currentIndex
        val prevIdx = if (cur - 1 < 0) q.size - 1 else cur - 1
        playTrackAtIndex(prevIdx)
    }

    private fun playTrackAtIndex(index: Int) {
        val q = currentQueue
        if (q.isEmpty()) {
            stopPlaybackAndSelf()
            return
        }
        val safeIdx = index.coerceIn(0, q.lastIndex)
        val track = q[safeIdx]

        runCatching {
            mediaPlayer?.stop()
            mediaPlayer?.release()
        }
        mediaPlayer = null

        val loop = _state.value.isLooping
        val shuffle = _state.value.isShuffle

        _state.value = AudioPlaybackState(
            recordId = track.recordId,
            title = track.title,
            author = track.author,
            thumbnailUrl = track.thumbnailUrl,
            isPlaying = true,
            isLooping = loop,
            isShuffle = shuffle,
            queueSize = q.size,
            currentIndex = safeIdx
        )
        // Promote immediately so Android 12+ never throws ForegroundServiceDidNotStartInTimeException
        promoteToForeground()

        val prepared = runCatching {
            val mp = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .build()
                )
                isLooping = loop
                setOnPreparedListener {
                    start()
                    _state.value = _state.value.copy(isPlaying = true)
                    updateNotification()
                }
                setOnCompletionListener {
                    if (!_state.value.isLooping) {
                        if (currentQueue.size > 1) {
                            playNextTrack()
                        } else {
                            _state.value = _state.value.copy(isPlaying = false)
                            updateNotification()
                        }
                    }
                }
                setOnErrorListener { _, _, _ ->
                    stopPlaybackAndSelf()
                    true
                }
                setDataSource(applicationContext, Uri.parse(track.uri))
                prepareAsync()
            }
            mediaPlayer = mp
        }
        if (prepared.isFailure) {
            stopPlaybackAndSelf()
        }
    }

    private fun promoteToForeground() {
        val notif = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } else {
            startForeground(NOTIF_ID, notif)
        }
    }

    private fun updateNotification() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIF_ID, buildNotification())
    }

    private fun buildNotification(): Notification {
        ensureChannel()
        val s = _state.value
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        fun servicePi(reqCode: Int, action: String) = PendingIntent.getService(
            this,
            reqCode,
            Intent(this, AudioPlaybackService::class.java).apply { this.action = action },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(s.title.ifBlank { "ClipVault Audio" })
            .setContentText(
                if (s.queueSize > 1) "${s.currentIndex + 1}/${s.queueSize} • ${s.author}"
                else s.author.ifBlank { "กำลังเล่นเสียงในพื้นหลัง" }
            )
            .setOngoing(s.isPlaying)
            .setOnlyAlertOnce(true)
            .setContentIntent(openIntent)

        if (s.queueSize > 1) {
            builder.addAction(0, "ก่อนหน้า", servicePi(3, ACTION_PREV))
        }
        builder.addAction(0, if (s.isPlaying) "พัก" else "เล่น", servicePi(1, ACTION_TOGGLE))
        if (s.queueSize > 1) {
            builder.addAction(0, "ถัดไป", servicePi(4, ACTION_NEXT))
        }
        builder.addAction(0, "ปิด", servicePi(2, ACTION_STOP))
        return builder.build()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val channel = NotificationChannel(
                CHANNEL_ID,
                "เล่นเสียงในพื้นหลัง",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "ควบคุมการเล่นไฟล์เสียงเมื่อปิดหน้าจอ"
                setShowBadge(false)
            }
            nm.createNotificationChannel(channel)
        }
    }

    private fun stopPlaybackAndSelf() {
        runCatching {
            mediaPlayer?.stop()
            mediaPlayer?.release()
        }
        mediaPlayer = null
        currentQueue = emptyList()
        _state.value = AudioPlaybackState()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        stopSelf()
    }

    override fun onDestroy() {
        runCatching {
            mediaPlayer?.stop()
            mediaPlayer?.release()
        }
        mediaPlayer = null
        _state.value = AudioPlaybackState()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "clipvault_audio_playback"
        private const val NOTIF_ID = 2042
        private const val ACTION_PLAY_QUEUE = "com.example.clipvault.AUDIO_PLAY_QUEUE"
        private const val ACTION_TOGGLE = "com.example.clipvault.AUDIO_TOGGLE"
        private const val ACTION_NEXT = "com.example.clipvault.AUDIO_NEXT"
        private const val ACTION_PREV = "com.example.clipvault.AUDIO_PREV"
        private const val ACTION_TOGGLE_LOOP = "com.example.clipvault.AUDIO_TOGGLE_LOOP"
        private const val ACTION_TOGGLE_SHUFFLE = "com.example.clipvault.AUDIO_TOGGLE_SHUFFLE"
        private const val ACTION_STOP = "com.example.clipvault.AUDIO_STOP"
        private const val EXTRA_INDEX = "extra_index"

        @Volatile
        private var currentQueue: List<AudioTrackItem> = emptyList()

        private val _state = MutableStateFlow(AudioPlaybackState())
        val state: StateFlow<AudioPlaybackState> = _state.asStateFlow()

        fun play(context: Context, recordId: Long, uri: String, title: String, author: String, thumb: String?) {
            playQueue(context, listOf(AudioTrackItem(recordId, uri, title, author, thumb)), 0)
        }

        fun playQueue(context: Context, tracks: List<AudioTrackItem>, startIndex: Int = 0) {
            if (tracks.isEmpty()) return
            currentQueue = tracks
            runCatching {
                val intent = Intent(context, AudioPlaybackService::class.java).apply {
                    action = ACTION_PLAY_QUEUE
                    putExtra(EXTRA_INDEX, startIndex)
                }
                ContextCompat.startForegroundService(context, intent)
            }
        }

        fun togglePlayPause(context: Context) = sendAction(context, ACTION_TOGGLE)
        fun next(context: Context) = sendAction(context, ACTION_NEXT)
        fun prev(context: Context) = sendAction(context, ACTION_PREV)
        fun toggleLoop(context: Context) = sendAction(context, ACTION_TOGGLE_LOOP)
        fun toggleShuffle(context: Context) = sendAction(context, ACTION_TOGGLE_SHUFFLE)
        fun stop(context: Context) = sendAction(context, ACTION_STOP)

        private fun sendAction(context: Context, action: String) {
            runCatching {
                context.startService(
                    Intent(context, AudioPlaybackService::class.java).apply { this.action = action }
                )
            }
        }
    }
}

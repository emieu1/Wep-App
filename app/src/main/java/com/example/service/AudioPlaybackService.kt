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

data class AudioPlaybackState(
    val recordId: Long? = null,
    val title: String = "",
    val author: String = "",
    val thumbnailUrl: String? = null,
    val isPlaying: Boolean = false
)

class AudioPlaybackService : Service() {

    private var mediaPlayer: MediaPlayer? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PLAY -> {
                val uriStr = intent.getStringExtra(EXTRA_URI) ?: return START_NOT_STICKY
                val recordId = intent.getLongExtra(EXTRA_RECORD_ID, -1L)
                val title = intent.getStringExtra(EXTRA_TITLE) ?: "ClipVault Audio"
                val author = intent.getStringExtra(EXTRA_AUTHOR) ?: ""
                val thumb = intent.getStringExtra(EXTRA_THUMB)
                startAudio(recordId, Uri.parse(uriStr), title, author, thumb)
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
            ACTION_STOP -> {
                stopPlaybackAndSelf()
            }
        }
        return START_NOT_STICKY
    }

    private fun startAudio(
        recordId: Long,
        uri: Uri,
        title: String,
        author: String,
        thumb: String?
    ) {
        runCatching {
            mediaPlayer?.stop()
            mediaPlayer?.release()
        }
        mediaPlayer = null

        val mp = MediaPlayer().apply {
            setAudioAttributes(
                AudioAttributes.Builder()
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .build()
            )
            setOnPreparedListener {
                start()
                _state.value = AudioPlaybackState(
                    recordId = recordId,
                    title = title,
                    author = author,
                    thumbnailUrl = thumb,
                    isPlaying = true
                )
                promoteToForeground()
            }
            setOnCompletionListener {
                _state.value = _state.value.copy(isPlaying = false)
                updateNotification()
            }
            setOnErrorListener { _, _, _ ->
                stopPlaybackAndSelf()
                true
            }
            setDataSource(applicationContext, uri)
            prepareAsync()
        }
        mediaPlayer = mp
        _state.value = AudioPlaybackState(
            recordId = recordId,
            title = title,
            author = author,
            thumbnailUrl = thumb,
            isPlaying = true
        )
        promoteToForeground()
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
        val toggleIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, AudioPlaybackService::class.java).apply { action = ACTION_TOGGLE },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, AudioPlaybackService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val toggleLabel = if (s.isPlaying) "พัก" else "เล่นต่อ"
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(s.title.ifBlank { "ClipVault Audio" })
            .setContentText(s.author.ifBlank { if (s.isPlaying) "กำลังเล่นเสียงในพื้นหลัง" else "หยุดชั่วคราว" })
            .setOngoing(s.isPlaying)
            .setOnlyAlertOnce(true)
            .setContentIntent(openIntent)
            .addAction(0, toggleLabel, toggleIntent)
            .addAction(0, "ปิด", stopIntent)
            .build()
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
        private const val ACTION_PLAY = "com.example.clipvault.AUDIO_PLAY"
        private const val ACTION_TOGGLE = "com.example.clipvault.AUDIO_TOGGLE"
        private const val ACTION_STOP = "com.example.clipvault.AUDIO_STOP"
        private const val EXTRA_RECORD_ID = "extra_record_id"
        private const val EXTRA_URI = "extra_uri"
        private const val EXTRA_TITLE = "extra_title"
        private const val EXTRA_AUTHOR = "extra_author"
        private const val EXTRA_THUMB = "extra_thumb"

        private val _state = MutableStateFlow(AudioPlaybackState())
        val state: StateFlow<AudioPlaybackState> = _state.asStateFlow()

        fun play(context: Context, recordId: Long, uri: String, title: String, author: String, thumb: String?) {
            runCatching {
                val intent = Intent(context, AudioPlaybackService::class.java).apply {
                    action = ACTION_PLAY
                    putExtra(EXTRA_RECORD_ID, recordId)
                    putExtra(EXTRA_URI, uri)
                    putExtra(EXTRA_TITLE, title)
                    putExtra(EXTRA_AUTHOR, author)
                    putExtra(EXTRA_THUMB, thumb)
                }
                ContextCompat.startForegroundService(context, intent)
            }
        }

        fun togglePlayPause(context: Context) {
            runCatching {
                context.startService(
                    Intent(context, AudioPlaybackService::class.java).apply { action = ACTION_TOGGLE }
                )
            }
        }

        fun stop(context: Context) {
            runCatching {
                context.startService(
                    Intent(context, AudioPlaybackService::class.java).apply { action = ACTION_STOP }
                )
            }
        }
    }
}

package com.example.data.download

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.content.ContextCompat

class DownloadForegroundService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                } else {
                    @Suppress("DEPRECATION")
                    stopForeground(true)
                }
                stopSelf()
                return START_NOT_STICKY
            }
            else -> {
                val title = intent?.getStringExtra(EXTRA_TITLE) ?: "ClipVault"
                val status = intent?.getStringExtra(EXTRA_STATUS) ?: "กำลังดาวน์โหลด…"
                val progress = intent?.getIntExtra(EXTRA_PROGRESS, 0) ?: 0
                val indeterminate = intent?.getBooleanExtra(EXTRA_INDETERMINATE, true) ?: true

                val notification = DownloadNotificationHelper.buildProgressNotification(
                    context = this,
                    title = title,
                    statusText = status,
                    progressPercent = progress,
                    indeterminate = indeterminate
                )
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    startForeground(
                        DownloadNotificationHelper.FOREGROUND_NOTIFICATION_ID,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                    )
                } else {
                    startForeground(DownloadNotificationHelper.FOREGROUND_NOTIFICATION_ID, notification)
                }
            }
        }
        return START_NOT_STICKY
    }

    companion object {
        private const val ACTION_START = "com.example.clipvault.ACTION_START_DOWNLOAD_SERVICE"
        private const val ACTION_STOP = "com.example.clipvault.ACTION_STOP_DOWNLOAD_SERVICE"
        private const val EXTRA_TITLE = "extra_title"
        private const val EXTRA_STATUS = "extra_status"
        private const val EXTRA_PROGRESS = "extra_progress"
        private const val EXTRA_INDETERMINATE = "extra_indeterminate"

        fun start(context: Context, title: String, status: String = "กำลังเริ่มดาวน์โหลด…") {
            runCatching {
                val intent = Intent(context, DownloadForegroundService::class.java).apply {
                    action = ACTION_START
                    putExtra(EXTRA_TITLE, title)
                    putExtra(EXTRA_STATUS, status)
                    putExtra(EXTRA_PROGRESS, 0)
                    putExtra(EXTRA_INDETERMINATE, true)
                }
                ContextCompat.startForegroundService(context, intent)
            }
        }

        fun stop(context: Context) {
            runCatching {
                val intent = Intent(context, DownloadForegroundService::class.java).apply {
                    action = ACTION_STOP
                }
                context.startService(intent)
            }
        }
    }
}

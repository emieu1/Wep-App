package com.example.data.download

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R

object DownloadNotificationHelper {
    const val CHANNEL_PROGRESS = "clipvault_download_progress"
    const val CHANNEL_DONE = "clipvault_download_done"
    const val FOREGROUND_NOTIFICATION_ID = 2001

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val progressChannel = NotificationChannel(
                CHANNEL_PROGRESS,
                "กำลังดาวน์โหลด",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "แสดงความคืบหน้าการดาวน์โหลดไฟล์ในพื้นหลัง"
                setShowBadge(false)
            }
            val doneChannel = NotificationChannel(
                CHANNEL_DONE,
                "ดาวน์โหลดเสร็จสิ้น",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "แจ้งเตือนเมื่อบันทึกวิดีโอหรือรูปภาพลงเครื่องเรียบร้อย"
            }
            nm.createNotificationChannel(progressChannel)
            nm.createNotificationChannel(doneChannel)
        }
    }

    fun buildProgressNotification(
        context: Context,
        title: String,
        statusText: String,
        progressPercent: Int,
        indeterminate: Boolean
    ): Notification {
        ensureChannels(context)
        val openAppIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentIntent = PendingIntent.getActivity(
            context,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(context, CHANNEL_PROGRESS)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title.take(48))
            .setContentText(statusText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(100, progressPercent.coerceIn(0, 100), indeterminate)
            .setContentIntent(contentIntent)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .build()
    }

    fun updateProgress(
        context: Context,
        title: String,
        statusText: String,
        progressPercent: Int,
        indeterminate: Boolean
    ) {
        if (!canPostNotifications(context)) return
        val notif = buildProgressNotification(context, title, statusText, progressPercent, indeterminate)
        runCatching {
            NotificationManagerCompat.from(context).notify(FOREGROUND_NOTIFICATION_ID, notif)
        }
    }

    fun showCompleted(
        context: Context,
        recordId: Long,
        title: String,
        savedUri: String?,
        mimeType: String
    ) {
        if (!canPostNotifications(context)) return
        ensureChannels(context)

        val tapIntent = if (!savedUri.isNullOrBlank()) {
            Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(Uri.parse(savedUri), mimeType)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        } else {
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            (recordId % Int.MAX_VALUE).toInt(),
            tapIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notif = NotificationCompat.Builder(context, CHANNEL_DONE)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("บันทึกเรียบร้อยแล้ว")
            .setContentText(title.take(64))
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()

        runCatching {
            NotificationManagerCompat.from(context).notify(3000 + (recordId % 1000).toInt(), notif)
        }
    }

    fun showFailed(context: Context, recordId: Long, title: String, reason: String) {
        if (!canPostNotifications(context)) return
        ensureChannels(context)
        val notif = NotificationCompat.Builder(context, CHANNEL_DONE)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("ดาวน์โหลดไม่สำเร็จ")
            .setContentText("${title.take(36)} • $reason")
            .setAutoCancel(true)
            .build()
        runCatching {
            NotificationManagerCompat.from(context).notify(4000 + (recordId % 1000).toInt(), notif)
        }
    }

    fun canPostNotifications(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }
}

package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AlternateEmail
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Public
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.model.DownloadStatus
import com.example.model.MediaPlatform
import com.example.ui.theme.DirectLinkBlue
import com.example.ui.theme.DisplayFontFamily
import com.example.ui.theme.FacebookBlue
import com.example.ui.theme.InstagramOrange
import com.example.ui.theme.InstagramPurple
import com.example.ui.theme.PinterestRed
import com.example.ui.theme.RedditOrange
import com.example.ui.theme.ThreadsGray
import com.example.ui.theme.TikTokCyan
import com.example.ui.theme.TikTokPink
import com.example.ui.theme.TwitterSlate
import com.example.ui.theme.YouTubeRed
import java.util.Locale

fun platformColor(platform: MediaPlatform): Color = when (platform) {
    MediaPlatform.YOUTUBE -> YouTubeRed
    MediaPlatform.TIKTOK -> TikTokPink
    MediaPlatform.INSTAGRAM -> InstagramPurple
    MediaPlatform.TWITTER -> TwitterSlate
    MediaPlatform.FACEBOOK -> FacebookBlue
    MediaPlatform.THREADS -> ThreadsGray
    MediaPlatform.PINTEREST -> PinterestRed
    MediaPlatform.REDDIT -> RedditOrange
    MediaPlatform.BILIBILI -> Color(0xFF00A1D6)
    MediaPlatform.SOUNDCLOUD -> Color(0xFFFF5500)
    MediaPlatform.VIMEO -> Color(0xFF1AB7EA)
    MediaPlatform.TWITCH -> Color(0xFF9146FF)
    MediaPlatform.DIRECT -> DirectLinkBlue
}

fun platformGradient(platform: MediaPlatform): Brush = when (platform) {
    MediaPlatform.YOUTUBE -> Brush.horizontalGradient(listOf(YouTubeRed, Color(0xFFFF5E62)))
    MediaPlatform.TIKTOK -> Brush.horizontalGradient(listOf(TikTokCyan, TikTokPink))
    MediaPlatform.INSTAGRAM -> Brush.horizontalGradient(listOf(InstagramOrange, InstagramPurple))
    MediaPlatform.TWITTER -> Brush.horizontalGradient(listOf(Color(0xFF2B2B30), TwitterSlate))
    MediaPlatform.FACEBOOK -> Brush.horizontalGradient(listOf(FacebookBlue, Color(0xFF00C6FF)))
    MediaPlatform.THREADS -> Brush.horizontalGradient(listOf(Color(0xFF3A3A40), ThreadsGray))
    MediaPlatform.PINTEREST -> Brush.horizontalGradient(listOf(PinterestRed, Color(0xFFFF4D6D)))
    MediaPlatform.REDDIT -> Brush.horizontalGradient(listOf(RedditOrange, Color(0xFFFF8717)))
    MediaPlatform.BILIBILI -> Brush.horizontalGradient(listOf(Color(0xFF00A1D6), Color(0xFFFB7299)))
    MediaPlatform.SOUNDCLOUD -> Brush.horizontalGradient(listOf(Color(0xFFFF5500), Color(0xFFFF8800)))
    MediaPlatform.VIMEO -> Brush.horizontalGradient(listOf(Color(0xFF1AB7EA), Color(0xFF0066CC)))
    MediaPlatform.TWITCH -> Brush.horizontalGradient(listOf(Color(0xFF9146FF), Color(0xFF6441A5)))
    MediaPlatform.DIRECT -> Brush.horizontalGradient(listOf(DirectLinkBlue, Color(0xFF06B6D4)))
}

fun platformIcon(platform: MediaPlatform): ImageVector = when (platform) {
    MediaPlatform.YOUTUBE -> Icons.Filled.PlayArrow
    MediaPlatform.TIKTOK -> Icons.Filled.MusicNote
    MediaPlatform.INSTAGRAM -> Icons.Filled.CameraAlt
    MediaPlatform.TWITTER -> Icons.Filled.AlternateEmail
    MediaPlatform.FACEBOOK -> Icons.Filled.Public
    MediaPlatform.THREADS -> Icons.Filled.AlternateEmail
    MediaPlatform.PINTEREST -> Icons.Filled.CameraAlt
    MediaPlatform.REDDIT -> Icons.Filled.Public
    MediaPlatform.BILIBILI -> Icons.Filled.PlayArrow
    MediaPlatform.SOUNDCLOUD -> Icons.Filled.MusicNote
    MediaPlatform.VIMEO -> Icons.Filled.PlayArrow
    MediaPlatform.TWITCH -> Icons.Filled.PlayArrow
    MediaPlatform.DIRECT -> Icons.Filled.Link
}

@Composable
fun PlatformPill(
    platform: MediaPlatform,
    modifier: Modifier = Modifier
) {
    val accent = platformColor(platform)
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(999.dp),
        color = accent.copy(alpha = 0.16f),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.45f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(16.dp)
                    .clip(CircleShape)
                    .background(platformGradient(platform)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = platformIcon(platform),
                    contentDescription = platform.displayName,
                    tint = Color.White,
                    modifier = Modifier.size(11.dp)
                )
            }
            Text(
                text = platform.displayName,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontFamily = DisplayFontFamily,
                    fontWeight = FontWeight.Bold
                ),
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

fun formatFileSize(bytes: Long?): String {
    if (bytes == null || bytes <= 0L) return "ไม่ทราบขนาด"
    val kb = bytes / 1024.0
    val mb = kb / 1024.0
    val gb = mb / 1024.0
    return when {
        gb >= 1.0 -> String.format(Locale.US, "%.2f GB", gb)
        mb >= 1.0 -> String.format(Locale.US, "%.1f MB", mb)
        kb >= 1.0 -> String.format(Locale.US, "%.0f KB", kb)
        else -> "$bytes B"
    }
}

fun formatSpeed(bytesPerSec: Long): String {
    if (bytesPerSec <= 0L) return ""
    val kb = bytesPerSec / 1024.0
    val mb = kb / 1024.0
    return when {
        mb >= 1.0 -> String.format(Locale.US, "%.1f MB/s", mb)
        kb >= 1.0 -> String.format(Locale.US, "%.0f KB/s", kb)
        else -> "$bytesPerSec B/s"
    }
}

fun formatDuration(seconds: Long): String {
    if (seconds <= 0L) return ""
    val hrs = seconds / 3600
    val mins = (seconds % 3600) / 60
    val secs = seconds % 60
    return if (hrs > 0) {
        String.format(Locale.US, "%d:%02d:%02d", hrs, mins, secs)
    } else {
        String.format(Locale.US, "%d:%02d", mins, secs)
    }
}

fun statusLabelThai(status: DownloadStatus): String = when (status) {
    DownloadStatus.QUEUED -> "รอคิวดาวน์โหลด…"
    DownloadStatus.DOWNLOADING_VIDEO -> "กำลังดาวน์โหลดวิดีโอ…"
    DownloadStatus.DOWNLOADING_AUDIO -> "กำลังดาวน์โหลดแทร็กเสียง…"
    DownloadStatus.MUXING -> "กำลังรวมภาพและเสียงในเครื่อง…"
    DownloadStatus.SAVING -> "กำลังบันทึกลงคลังเครื่อง…"
    DownloadStatus.COMPLETED -> "บันทึกเรียบร้อย"
    DownloadStatus.FAILED -> "ดาวน์โหลดไม่สำเร็จ"
    DownloadStatus.CANCELLED -> "ยกเลิกแล้ว"
}

package com.example.ui.screens

import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.widget.MediaController
import android.widget.VideoView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.example.R
import com.example.data.local.DownloadRecordEntity
import com.example.ui.components.PlatformPill
import com.example.ui.components.formatDuration
import com.example.ui.components.formatFileSize
import com.example.ui.theme.DisplayFontFamily

@Composable
fun InAppMediaPlayerDialog(
    record: DownloadRecordEntity,
    onDismiss: () -> Unit,
    onShare: () -> Unit,
    onOpenExternal: () -> Unit,
    onToggleFavorite: () -> Unit = {},
    onTogglePrivate: () -> Unit = {},
    onEnterPiP: () -> Unit = {},
    onExtractAudio: () -> Unit = {},
    onTrimVideo: (Long, Long) -> Unit = { _, _ -> }
) {
    val mediaUri = remember(record.savedUri) {
        record.savedUri?.let { Uri.parse(it) }
    }
    var videoViewRef: VideoView? = remember { null }
    var mediaPlayerRef by remember { mutableStateOf<MediaPlayer?>(null) }
    var isFullscreen by remember { mutableStateOf(record.isImage) }

    // Video Speed & Loop state
    val speedOptions = listOf(0.5f, 1.0f, 1.25f, 1.5f, 2.0f)
    var currentSpeed by remember { mutableFloatStateOf(1.0f) }
    var isLooping by remember { mutableStateOf(false) }

    // On-Device Video Trimmer state
    var showTrimmer by remember { mutableStateOf(false) }
    var videoDurationMs by remember { mutableLongStateOf((record.durationSeconds * 1000L).coerceAtLeast(10_000L)) }
    var trimRange by remember { mutableStateOf(0f..1f) }

    // Pinch-to-Zoom & Pan state for Pro Image Viewer
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    val transformState = rememberTransformableState { zoomChange, offsetChange, _ ->
        val newScale = (scale * zoomChange).coerceIn(1f, 4.5f)
        scale = newScale
        offset = if (newScale > 1.02f) offset + offsetChange else Offset.Zero
    }

    DisposableEffect(record.id) {
        onDispose {
            runCatching { videoViewRef?.stopPlayback() }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        BackHandler { onDismiss() }

        Surface(
            modifier = Modifier
                .then(
                    if (isFullscreen) Modifier.fillMaxSize()
                    else Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp)
                )
                .testTag("in_app_player_dialog"),
            shape = if (isFullscreen) RoundedCornerShape(0.dp) else RoundedCornerShape(26.dp),
            color = if (isFullscreen) Color.Black else MaterialTheme.colorScheme.surface
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                // Top bar
                val iconTint = if (isFullscreen) Color.White else MaterialTheme.colorScheme.onSurface
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    PlatformPill(platform = record.platformEnum)

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = onToggleFavorite, modifier = Modifier.size(38.dp)) {
                            Icon(
                                imageVector = if (record.isFavorite) Icons.Filled.Star else Icons.Outlined.StarBorder,
                                contentDescription = "ติดดาว",
                                tint = if (record.isFavorite) Color(0xFFFFD60A) else iconTint
                            )
                        }
                        IconButton(onClick = onTogglePrivate, modifier = Modifier.size(38.dp)) {
                            Icon(
                                imageVector = if (record.isPrivate) Icons.Filled.Lock else Icons.Filled.LockOpen,
                                contentDescription = "ห้องลับ",
                                tint = if (record.isPrivate) MaterialTheme.colorScheme.primary else iconTint
                            )
                        }
                        if (!record.isImage && !record.isAudioOnly) {
                            IconButton(onClick = onEnterPiP, modifier = Modifier.size(38.dp)) {
                                Icon(
                                    imageVector = Icons.Filled.PictureInPictureAlt,
                                    contentDescription = "PiP",
                                    tint = iconTint
                                )
                            }
                        }
                        if (!record.isAudioOnly) {
                            IconButton(
                                onClick = { isFullscreen = !isFullscreen },
                                modifier = Modifier.size(38.dp)
                            ) {
                                Icon(
                                    imageVector = if (isFullscreen) Icons.Filled.FullscreenExit else Icons.Filled.Fullscreen,
                                    contentDescription = "เต็มจอ",
                                    tint = iconTint
                                )
                            }
                        }
                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier
                                .size(38.dp)
                                .testTag("close_player_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Close,
                                contentDescription = stringResource(R.string.action_close),
                                tint = iconTint
                            )
                        }
                    }
                }

                // Media Surface
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(
                            if (isFullscreen) Modifier.weight(1f)
                            else Modifier.aspectRatio(if (record.isImage) 4f / 5f else 16f / 9f)
                        )
                        .background(Color.Black)
                        .clipToBounds(),
                    contentAlignment = Alignment.Center
                ) {
                    if (record.isImage) {
                        AsyncImage(
                            model = mediaUri ?: record.thumbnailUrl,
                            contentDescription = record.title,
                            modifier = Modifier
                                .fillMaxSize()
                                .transformable(state = transformState)
                                .pointerInput(Unit) {
                                    detectTapGestures(
                                        onDoubleTap = {
                                            if (scale > 1.2f) {
                                                scale = 1f
                                                offset = Offset.Zero
                                            } else {
                                                scale = 2.5f
                                            }
                                        }
                                    )
                                }
                                .graphicsLayer(
                                    scaleX = scale,
                                    scaleY = scale,
                                    translationX = offset.x,
                                    translationY = offset.y
                                ),
                            contentScale = ContentScale.Fit
                        )
                    } else if (mediaUri != null) {
                        AndroidView(
                            modifier = Modifier.fillMaxSize(),
                            factory = { ctx ->
                                VideoView(ctx).apply {
                                    videoViewRef = this
                                    val controller = MediaController(ctx)
                                    controller.setAnchorView(this)
                                    setMediaController(controller)
                                    setVideoURI(mediaUri)
                                    setOnPreparedListener { mp ->
                                        mediaPlayerRef = mp
                                        mp.isLooping = isLooping
                                        if (mp.duration > 0) {
                                            videoDurationMs = mp.duration.toLong()
                                        }
                                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                                            runCatching { mp.playbackParams = mp.playbackParams.setSpeed(currentSpeed) }
                                        }
                                        start()
                                    }
                                }
                            }
                        )
                    }
                }

                // Video Pro Controls: Speed, Loop, Extract Audio, Trim
                if (!record.isImage && !record.isAudioOnly) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(if (isFullscreen) Color(0xFF0E0E11) else MaterialTheme.colorScheme.surface)
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // Speed cycle pill
                        Surface(
                            modifier = Modifier
                                .clip(CircleShape)
                                .clickable {
                                    val idx = speedOptions.indexOf(currentSpeed)
                                    val next = speedOptions[(idx + 1) % speedOptions.size]
                                    currentSpeed = next
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                                        runCatching {
                                            mediaPlayerRef?.let { mp ->
                                                mp.playbackParams = mp.playbackParams.setSpeed(next)
                                            }
                                        }
                                    }
                                },
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceVariant
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(Icons.Filled.Speed, contentDescription = null, modifier = Modifier.size(14.dp))
                                Text("${currentSpeed}x", style = MaterialTheme.typography.labelSmall)
                            }
                        }

                        // Loop toggle pill
                        Surface(
                            modifier = Modifier
                                .clip(CircleShape)
                                .clickable {
                                    isLooping = !isLooping
                                    mediaPlayerRef?.isLooping = isLooping
                                },
                            shape = CircleShape,
                            color = if (isLooping) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    Icons.Filled.Repeat,
                                    contentDescription = null,
                                    tint = if (isLooping) Color.White else MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    "วนซ้ำ",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (isLooping) Color.White else MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }

                        // Extract Audio (.m4a) pill
                        Surface(
                            modifier = Modifier
                                .clip(CircleShape)
                                .clickable(onClick = onExtractAudio),
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceVariant
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(Icons.Filled.Audiotrack, contentDescription = null, modifier = Modifier.size(14.dp))
                                Text("แยกเสียง", style = MaterialTheme.typography.labelSmall)
                            }
                        }

                        // Trim video pill
                        Surface(
                            modifier = Modifier
                                .clip(CircleShape)
                                .clickable { showTrimmer = !showTrimmer },
                            shape = CircleShape,
                            color = if (showTrimmer) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    Icons.Filled.ContentCut,
                                    contentDescription = null,
                                    tint = if (showTrimmer) Color.White else MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    "ตัดคลิป",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (showTrimmer) Color.White else MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }

                    // Expandable On-Device Video Trimmer
                    if (showTrimmer) {
                        val startMs = (trimRange.start * videoDurationMs).toLong()
                        val endMs = (trimRange.endInclusive * videoDurationMs).toLong()
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "เริ่ม ${formatDuration(startMs / 1000L).ifBlank { "0:00" }}",
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = DisplayFontFamily),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "จบ ${formatDuration(endMs / 1000L).ifBlank { "0:00" }}",
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = DisplayFontFamily),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                            RangeSlider(
                                value = trimRange,
                                onValueChange = { trimRange = it }
                            )
                            Button(
                                onClick = {
                                    showTrimmer = false
                                    onTrimVideo(startMs, endMs)
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(42.dp),
                                shape = CircleShape,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.primary,
                                    contentColor = Color.White
                                )
                            ) {
                                Text("บันทึกคลิปที่ตัดลงเครื่อง", style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }
                }

                // Metadata + Actions
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(if (isFullscreen) Color(0xFF0E0E11) else MaterialTheme.colorScheme.surface)
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(
                            text = record.title,
                            style = MaterialTheme.typography.titleMedium,
                            color = if (isFullscreen) Color.White else MaterialTheme.colorScheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${record.qualityLabel} • ${formatFileSize(record.fileSizeBytes)}",
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = DisplayFontFamily),
                            color = if (isFullscreen) Color(0xFF8E8E93) else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        FilledTonalButton(
                            onClick = onShare,
                            modifier = Modifier
                                .weight(1f)
                                .height(46.dp)
                                .testTag("player_share_button"),
                            shape = CircleShape
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Share,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(stringResource(R.string.action_share))
                        }

                        FilledTonalButton(
                            onClick = onOpenExternal,
                            modifier = Modifier
                                .weight(1f)
                                .height(46.dp)
                                .testTag("player_open_external_button"),
                            shape = CircleShape
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(stringResource(R.string.action_open_external), maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}

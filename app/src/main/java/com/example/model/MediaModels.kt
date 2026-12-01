package com.example.model

enum class MediaPlatform(val displayName: String) {
    YOUTUBE("YouTube"),
    TIKTOK("TikTok"),
    INSTAGRAM("Instagram"),
    TWITTER("X"),
    FACEBOOK("Facebook"),
    THREADS("Threads"),
    PINTEREST("Pinterest"),
    REDDIT("Reddit"),
    BILIBILI("Bilibili"),
    SOUNDCLOUD("SoundCloud"),
    VIMEO("Vimeo"),
    TWITCH("Twitch"),
    DIRECT("Direct Link")
}

enum class DownloadStatus {
    QUEUED,
    DOWNLOADING_VIDEO,
    DOWNLOADING_AUDIO,
    MUXING,
    SAVING,
    COMPLETED,
    FAILED,
    CANCELLED;

    val isActive: Boolean
        get() = this == QUEUED ||
            this == DOWNLOADING_VIDEO ||
            this == DOWNLOADING_AUDIO ||
            this == MUXING ||
            this == SAVING
}

data class QualityOption(
    val id: String,
    val label: String,
    val resolutionHeight: Int,
    val fps: Int? = null,
    val mimeType: String,
    val fileExtension: String,
    val fileSizeBytes: Long? = null,
    val bitrateKbps: Int? = null,
    val videoUrl: String,
    val audioUrl: String? = null,
    val isAudioOnly: Boolean = false,
    val isImage: Boolean = false,
    val requiresMuxing: Boolean = false,
    val badgeText: String? = null,
    val requestHeaders: Map<String, String> = emptyMap()
)

data class SubtitleTrack(
    val languageCode: String,
    val label: String,
    val url: String
)

data class PlaylistVideoItem(
    val videoId: String,
    val title: String,
    val author: String,
    val thumbnailUrl: String?,
    val durationText: String
) {
    val videoUrl: String get() = "https://www.youtube.com/watch?v=$videoId"
}

data class ExtractedMedia(
    val sourceUrl: String,
    val platform: MediaPlatform,
    val title: String,
    val author: String,
    val durationSeconds: Long = 0L,
    val thumbnailUrl: String? = null,
    val videoQualities: List<QualityOption>,
    val audioQualities: List<QualityOption>,
    val imageQualities: List<QualityOption> = emptyList(),
    val subtitles: List<SubtitleTrack> = emptyList()
)

data class DownloadProgressState(
    val recordId: Long,
    val status: DownloadStatus,
    val progress: Float = 0f,
    val bytesDownloaded: Long = 0L,
    val totalBytes: Long = -1L,
    val speedBytesPerSec: Long = 0L
)

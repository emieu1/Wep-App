package com.example.data.extractor

import android.content.Context
import com.example.model.ExtractedMedia
import com.example.model.MediaPlatform
import com.example.model.QualityOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

class MediaExtractorOrchestrator(context: Context? = null) {

    val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val webViewExtractor = context?.applicationContext?.let { WebViewMediaExtractor(it) }
    private val youTubeExtractor = YouTubeExtractor(httpClient, webViewExtractor)
    private val tikTokExtractor = TikTokExtractor(httpClient, webViewExtractor)
    private val instagramExtractor = InstagramExtractor(httpClient, webViewExtractor)
    private val twitterExtractor = TwitterExtractor(httpClient)
    private val facebookExtractor = FacebookExtractor(httpClient, webViewExtractor)
    private val threadsExtractor = ThreadsExtractor(httpClient)
    private val pinterestExtractor = PinterestExtractor(httpClient)
    private val redditExtractor = RedditExtractor(httpClient)
    private val extraPlatformsExtractor = ExtraPlatformsExtractor(httpClient)

    suspend fun extract(rawInput: String): Result<ExtractedMedia> {
        val url = UrlParser.extractFirstUrl(rawInput)
            ?: return Result.failure(IllegalArgumentException("ไม่พบลิงก์ที่ถูกต้อง กรุณาวางลิงก์ที่รองรับ"))

        val platform = UrlParser.detectPlatform(url)
            ?: return Result.failure(IllegalArgumentException("รองรับ 12 แพลตฟอร์ม: YT, TikTok, IG, X, FB, Threads, Pinterest, Reddit, Bilibili, SoundCloud, Vimeo, Twitch"))

        return when (platform) {
            MediaPlatform.YOUTUBE -> youTubeExtractor.extract(url)
            MediaPlatform.TIKTOK -> tikTokExtractor.extract(url)
            MediaPlatform.INSTAGRAM -> instagramExtractor.extract(url)
            MediaPlatform.TWITTER -> twitterExtractor.extract(url)
            MediaPlatform.FACEBOOK -> facebookExtractor.extract(url)
            MediaPlatform.THREADS -> threadsExtractor.extract(url)
            MediaPlatform.PINTEREST -> pinterestExtractor.extract(url)
            MediaPlatform.REDDIT -> redditExtractor.extract(url)
            MediaPlatform.BILIBILI -> extraPlatformsExtractor.extractBilibili(url)
            MediaPlatform.SOUNDCLOUD -> extraPlatformsExtractor.extractSoundCloud(url)
            MediaPlatform.VIMEO -> extraPlatformsExtractor.extractVimeo(url)
            MediaPlatform.TWITCH -> extraPlatformsExtractor.extractTwitchClip(url)
            MediaPlatform.DIRECT -> extractDirectLink(url)
        }
    }

    suspend fun extractYouTubePlaylist(playlistId: String): Result<List<com.example.model.PlaylistVideoItem>> {
        return youTubeExtractor.extractPlaylist(playlistId)
    }

    suspend fun fetchYouTubeSubtitle(track: com.example.model.SubtitleTrack, asSrt: Boolean): Result<String> {
        return youTubeExtractor.fetchSubtitleContent(track, asSrt)
    }

    private suspend fun extractDirectLink(url: String): Result<ExtractedMedia> = withContext(Dispatchers.IO) {
        try {
            val request = Request.Builder().url(url).head().build()
            var contentLength: Long? = null
            var contentType: String? = null
            runCatching {
                httpClient.newCall(request).execute().use { resp ->
                    contentLength = resp.header("Content-Length")?.toLongOrNull()?.takeIf { it > 0 }
                    contentType = resp.header("Content-Type")
                }
            }
            val cleanName = url.substringBefore('?').substringAfterLast('/').ifBlank { "Direct Video" }
            val ext = cleanName.substringAfterLast('.', "mp4").lowercase()
            val isAudio = ext == "mp3" || ext == "m4a" || (contentType?.startsWith("audio/") == true)
            val mime = contentType?.substringBefore(';') ?: if (isAudio) "audio/mp4" else "video/mp4"

            val option = QualityOption(
                id = "direct_source",
                label = if (isAudio) "ไฟล์เสียงต้นฉบับ (${ext.uppercase()})" else "วิดีโอต้นฉบับ (${ext.uppercase()})",
                resolutionHeight = if (isAudio) 0 else 1080,
                mimeType = mime,
                fileExtension = ext,
                fileSizeBytes = contentLength,
                videoUrl = url,
                isAudioOnly = isAudio,
                badgeText = "ลิงก์โดยตรง"
            )

            Result.success(
                ExtractedMedia(
                    sourceUrl = url,
                    platform = MediaPlatform.DIRECT,
                    title = cleanName.substringBeforeLast('.').ifBlank { "Direct Media" },
                    author = "Direct URL",
                    videoQualities = if (isAudio) emptyList() else listOf(option),
                    audioQualities = if (isAudio) listOf(option) else emptyList()
                )
            )
        } catch (e: Exception) {
            Result.failure(IllegalStateException("ไม่สามารถเข้าถึงไฟล์จากลิงก์นี้ได้: ${e.message}"))
        }
    }
}

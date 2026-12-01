package com.example.data.extractor

import com.example.model.ExtractedMedia
import com.example.model.MediaPlatform
import com.example.model.QualityOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray

class RedditExtractor(
    private val client: OkHttpClient
) {
    private val ua = "android:com.aistudio.clipvault:v2.2 (by /u/clipvault)"

    suspend fun extract(sourceUrl: String): Result<ExtractedMedia> = withContext(Dispatchers.IO) {
        runCatching {
            // Resolve short links (redd.it / /s/...)
            val resolved = resolveUrl(sourceUrl)
            val cleanBase = resolved.substringBefore('?').trimEnd('/')
            val jsonUrl = if (cleanBase.endsWith(".json")) cleanBase else "$cleanBase.json"

            val req = Request.Builder()
                .url(jsonUrl)
                .header("User-Agent", ua)
                .header("Accept", "application/json")
                .build()

            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IllegalStateException("ไม่สามารถดึงข้อมูลจาก Reddit ได้ (HTTP ${resp.code})")
                }
                val raw = resp.body?.string()?.trim() ?: throw IllegalStateException("ไม่พบข้อมูล Reddit")
                val arr = JSONArray(raw)
                val postData = arr.optJSONObject(0)
                    ?.optJSONObject("data")
                    ?.optJSONArray("children")
                    ?.optJSONObject(0)
                    ?.optJSONObject("data")
                    ?: throw IllegalStateException("ไม่พบโพสต์ Reddit")

                val title = postData.optString("title").ifBlank { "Reddit Post" }
                val author = postData.optString("subreddit_name_prefixed").ifBlank {
                    postData.optString("author", "Reddit")
                }
                val thumb = postData.optString("thumbnail").takeIf { it.startsWith("http") }

                val videoOptions = mutableListOf<QualityOption>()
                val imageOptions = mutableListOf<QualityOption>()

                // Reddit hosted video (with optional DASH_audio.mp4 muxing!)
                val redditVideo = postData.optJSONObject("secure_media")?.optJSONObject("reddit_video")
                    ?: postData.optJSONObject("media")?.optJSONObject("reddit_video")
                if (redditVideo != null) {
                    val fallbackUrl = redditVideo.optString("fallback_url").replace("&amp;", "&")
                    val height = redditVideo.optInt("height", 720)
                    val hasAudio = redditVideo.optBoolean("has_audio", true)
                    if (fallbackUrl.startsWith("http")) {
                        val basePrefix = fallbackUrl.substringBeforeLast('/')
                        val audioUrl = if (hasAudio) {
                            listOf("$basePrefix/DASH_AUDIO_128.mp4", "$basePrefix/DASH_audio.mp4")
                                .firstOrNull { isUrlReachable(it) }
                        } else null

                        videoOptions.add(
                            QualityOption(
                                id = "rd_vid_${height}",
                                label = "${height}p HD (MP4)",
                                resolutionHeight = height,
                                mimeType = "video/mp4",
                                fileExtension = "mp4",
                                videoUrl = fallbackUrl,
                                audioUrl = audioUrl,
                                requiresMuxing = audioUrl != null,
                                badgeText = if (audioUrl != null) "รวมภาพ+เสียงในเครื่อง" else "พร้อมเล่นทันที"
                            )
                        )
                    }
                }

                // Reddit gallery images
                val mediaMeta = postData.optJSONObject("media_metadata")
                if (mediaMeta != null) {
                    val keys = mediaMeta.keys()
                    while (keys.hasNext()) {
                        val key = keys.next()
                        val item = mediaMeta.optJSONObject(key) ?: continue
                        val imgUrl = item.optJSONObject("s")?.optString("u")?.replace("&amp;", "&")
                        if (!imgUrl.isNullOrBlank() && imgUrl.startsWith("http")) {
                            val ext = if (imgUrl.contains(".png", true)) "png" else "jpg"
                            imageOptions.add(
                                QualityOption(
                                    id = "rd_gal_${imageOptions.size}",
                                    label = "รูปที่ ${imageOptions.size + 1} (ต้นฉบับ)",
                                    resolutionHeight = 1080,
                                    mimeType = if (ext == "png") "image/png" else "image/jpeg",
                                    fileExtension = ext,
                                    videoUrl = imgUrl,
                                    isImage = true,
                                    badgeText = "ภาพต้นฉบับ"
                                )
                            )
                        }
                    }
                }

                // Single direct Reddit image post
                val directUrl = postData.optString("url_overridden_by_dest").ifBlank { postData.optString("url") }
                val lowerDirect = directUrl.substringBefore('?').lowercase()
                if (imageOptions.isEmpty() && (lowerDirect.endsWith(".jpg") || lowerDirect.endsWith(".jpeg") || lowerDirect.endsWith(".png") || lowerDirect.endsWith(".webp"))) {
                    val ext = lowerDirect.substringAfterLast('.')
                    val mime = when (ext) {
                        "png" -> "image/png"
                        "webp" -> "image/webp"
                        else -> "image/jpeg"
                    }
                    imageOptions.add(
                        QualityOption(
                            id = "rd_img_0",
                            label = "รูปภาพต้นฉบับ",
                            resolutionHeight = 1080,
                            mimeType = mime,
                            fileExtension = ext,
                            videoUrl = directUrl,
                            isImage = true,
                            badgeText = "ภาพต้นฉบับ"
                        )
                    )
                }

                if (videoOptions.isEmpty() && imageOptions.isEmpty()) {
                    throw IllegalStateException("ไม่พบวิดีโอหรือรูปภาพในโพสต์ Reddit นี้")
                }

                ExtractedMedia(
                    sourceUrl = sourceUrl,
                    platform = MediaPlatform.REDDIT,
                    title = title,
                    author = author,
                    durationSeconds = redditVideo?.optLong("duration", 0L) ?: 0L,
                    thumbnailUrl = imageOptions.firstOrNull()?.videoUrl ?: thumb,
                    videoQualities = videoOptions,
                    audioQualities = emptyList(),
                    imageQualities = imageOptions
                )
            }
        }
    }

    private fun resolveUrl(url: String): String {
        return runCatching {
            val req = Request.Builder().url(url).header("User-Agent", ua).build()
            client.newCall(req).execute().use { it.request.url.toString() }
        }.getOrDefault(url)
    }

    private fun isUrlReachable(url: String): Boolean {
        return runCatching {
            val req = Request.Builder().url(url).head().header("User-Agent", ua).build()
            client.newCall(req).execute().use { it.isSuccessful }
        }.getOrDefault(false)
    }
}

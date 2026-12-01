package com.example.data.extractor

import com.example.model.ExtractedMedia
import com.example.model.MediaPlatform
import com.example.model.QualityOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

class ThreadsExtractor(
    private val client: OkHttpClient
) {
    private val desktopUa =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/133.0.0.0 Safari/537.36"

    suspend fun extract(sourceUrl: String): Result<ExtractedMedia> = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url(sourceUrl)
                .header("User-Agent", desktopUa)
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .header("Accept-Language", "en-US,en;q=0.9")
                .header("Sec-Fetch-Mode", "navigate")
                .build()

            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IllegalStateException("ไม่สามารถเข้าถึงโพสต์ Threads ได้ (HTTP ${resp.code})")
                }
                val html = resp.body?.string().orEmpty()
                val headers = mapOf("User-Agent" to desktopUa, "Referer" to "https://www.threads.net/")

                val videoOptions = mutableListOf<QualityOption>()
                val imageOptions = mutableListOf<QualityOption>()
                val seenVideos = mutableSetOf<String>()
                val seenImages = mutableSetOf<String>()

                // Match video_versions or direct mp4 URLs embedded in Threads SSR JSON
                val videoRegex = Regex("""https?:\\?/\\?/[^"'\s\\]+cdninstagram\.com[^"'\s\\]+\.mp4[^"'\s\\]*""")
                videoRegex.findAll(html).forEach { m ->
                    val clean = unescapeUrl(m.value)
                    if (clean.startsWith("http") && seenVideos.add(clean)) {
                        videoOptions.add(
                            QualityOption(
                                id = "th_vid_${videoOptions.size}",
                                label = if (videoOptions.isEmpty()) "HD ต้นฉบับ (MP4)" else "คลิปที่ ${videoOptions.size + 1} (MP4)",
                                resolutionHeight = 1080,
                                mimeType = "video/mp4",
                                fileExtension = "mp4",
                                videoUrl = clean,
                                badgeText = "พร้อมเล่นทันที",
                                requestHeaders = headers
                            )
                        )
                    }
                }

                // Match og:video fallback
                val ogVideo = extractMeta(html, "og:video")
                if (ogVideo != null && seenVideos.add(ogVideo)) {
                    videoOptions.add(
                        QualityOption(
                            id = "th_og_vid",
                            label = "HD ต้นฉบับ (MP4)",
                            resolutionHeight = 1080,
                            mimeType = "video/mp4",
                            fileExtension = "mp4",
                            videoUrl = ogVideo,
                            badgeText = "พร้อมเล่นทันที",
                            requestHeaders = headers
                        )
                    )
                }

                // Match high-res image_versions2 candidates or og:image
                val ogImg = extractMeta(html, "og:image")
                if (ogImg != null && seenImages.add(ogImg)) {
                    imageOptions.add(
                        QualityOption(
                            id = "th_img_0",
                            label = if (videoOptions.isEmpty()) "รูปภาพต้นฉบับ" else "ภาพปก",
                            resolutionHeight = 1080,
                            mimeType = "image/jpeg",
                            fileExtension = "jpg",
                            videoUrl = ogImg,
                            isImage = true,
                            badgeText = if (videoOptions.isEmpty()) "ภาพต้นฉบับ" else "ภาพปก",
                            requestHeaders = headers
                        )
                    )
                }

                val title = extractMeta(html, "og:description")?.takeIf { it.isNotBlank() }
                    ?: extractMeta(html, "og:title")?.takeIf { it.isNotBlank() }
                    ?: "Threads Post"

                if (videoOptions.isEmpty() && imageOptions.isEmpty()) {
                    throw IllegalStateException("ไม่พบวิดีโอหรือรูปภาพในโพสต์ Threads นี้")
                }

                ExtractedMedia(
                    sourceUrl = sourceUrl,
                    platform = MediaPlatform.THREADS,
                    title = title,
                    author = "Threads",
                    thumbnailUrl = ogImg ?: imageOptions.firstOrNull()?.videoUrl,
                    videoQualities = videoOptions.take(5),
                    audioQualities = emptyList(),
                    imageQualities = imageOptions.take(10)
                )
            }
        }
    }

    private fun unescapeUrl(raw: String): String = raw
        .replace("\\u0026", "&")
        .replace("\\/", "/")
        .replace("&amp;", "&")

    private fun extractMeta(html: String, property: String): String? {
        val regex = Regex(
            """<meta[^>]+property=["']$property["'][^>]+content=["']([^"']+)["']""",
            RegexOption.IGNORE_CASE
        )
        return regex.find(html)?.groupValues?.getOrNull(1)?.replace("&amp;", "&")
    }
}

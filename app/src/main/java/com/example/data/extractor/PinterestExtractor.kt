package com.example.data.extractor

import com.example.model.ExtractedMedia
import com.example.model.MediaPlatform
import com.example.model.QualityOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

class PinterestExtractor(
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
                .build()

            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IllegalStateException("ไม่สามารถเข้าถึงพิน Pinterest ได้ (HTTP ${resp.code})")
                }
                val html = resp.body?.string().orEmpty()
                val headers = mapOf("User-Agent" to desktopUa, "Referer" to "https://www.pinterest.com/")

                val videoOptions = mutableListOf<QualityOption>()
                val imageOptions = mutableListOf<QualityOption>()
                val seenVideos = mutableSetOf<String>()
                val seenImages = mutableSetOf<String>()

                // Pinterest MP4 streams (v1.pinimg.com/videos/mc/720p/...mp4)
                val mp4Regex = Regex("""https?://v\d*\.pinimg\.com/videos/[^"'\s\\]+\.mp4""")
                mp4Regex.findAll(html).forEach { m ->
                    val url = m.value.replace("\\/", "/")
                    if (seenVideos.add(url)) {
                        val is720 = url.contains("720p", true)
                        videoOptions.add(
                            QualityOption(
                                id = "pin_vid_${videoOptions.size}",
                                label = if (is720) "720p HD (MP4)" else "HD ต้นฉบับ (MP4)",
                                resolutionHeight = if (is720) 720 else 1080,
                                mimeType = "video/mp4",
                                fileExtension = "mp4",
                                videoUrl = url,
                                badgeText = "พร้อมเล่นทันที",
                                requestHeaders = headers
                            )
                        )
                    }
                }

                // Original full-resolution Pinterest image (i.pinimg.com/originals/...)
                val origImgRegex = Regex("""https?://i\.pinimg\.com/originals/[^"'\s\\]+\.(?:jpg|jpeg|png|webp)""", RegexOption.IGNORE_CASE)
                origImgRegex.findAll(html).take(6).forEach { m ->
                    val url = m.value.replace("\\/", "/")
                    if (seenImages.add(url)) {
                        val lower = url.lowercase()
                        val ext = when {
                            lower.endsWith(".png") -> "png"
                            lower.endsWith(".webp") -> "webp"
                            else -> "jpg"
                        }
                        val mime = when (ext) {
                            "png" -> "image/png"
                            "webp" -> "image/webp"
                            else -> "image/jpeg"
                        }
                        imageOptions.add(
                            QualityOption(
                                id = "pin_orig_${imageOptions.size}",
                                label = if (imageOptions.isEmpty()) "รูปต้นฉบับความชัดสูงสุด" else "รูปที่ ${imageOptions.size + 1} (ต้นฉบับ)",
                                resolutionHeight = 1440,
                                mimeType = mime,
                                fileExtension = ext,
                                videoUrl = url,
                                isImage = true,
                                badgeText = "Original HD",
                                requestHeaders = headers
                            )
                        )
                    }
                }

                // Fallback to og:image upgraded to /originals/
                val ogImg = extractMeta(html, "og:image")
                if (imageOptions.isEmpty() && ogImg != null && ogImg.startsWith("http")) {
                    val upgraded = ogImg.replace(Regex("""/\d+x/"""), "/originals/")
                    imageOptions.add(
                        QualityOption(
                            id = "pin_og_img",
                            label = "รูปภาพต้นฉบับ",
                            resolutionHeight = 1080,
                            mimeType = "image/jpeg",
                            fileExtension = "jpg",
                            videoUrl = upgraded,
                            isImage = true,
                            badgeText = "ภาพต้นฉบับ",
                            requestHeaders = headers
                        )
                    )
                }

                val title = extractMeta(html, "og:title")?.takeIf { it.isNotBlank() } ?: "Pinterest Pin"
                if (videoOptions.isEmpty() && imageOptions.isEmpty()) {
                    throw IllegalStateException("ไม่พบรูปภาพหรือวิดีโอในลิงก์ Pinterest นี้")
                }

                ExtractedMedia(
                    sourceUrl = sourceUrl,
                    platform = MediaPlatform.PINTEREST,
                    title = title,
                    author = "Pinterest",
                    thumbnailUrl = ogImg ?: imageOptions.firstOrNull()?.videoUrl,
                    videoQualities = videoOptions.sortedByDescending { it.resolutionHeight },
                    audioQualities = emptyList(),
                    imageQualities = imageOptions
                )
            }
        }
    }

    private fun extractMeta(html: String, property: String): String? {
        val regex = Regex(
            """<meta[^>]+property=["']$property["'][^>]+content=["']([^"']+)["']""",
            RegexOption.IGNORE_CASE
        )
        return regex.find(html)?.groupValues?.getOrNull(1)?.replace("&amp;", "&")
    }
}

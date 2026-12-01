package com.example.data.extractor

import com.example.model.ExtractedMedia
import com.example.model.MediaPlatform
import com.example.model.QualityOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

class TwitterExtractor(
    private val client: OkHttpClient
) {
    private val ua = "ClipVault-Android/2.1"

    suspend fun extract(sourceUrl: String): Result<ExtractedMedia> = withContext(Dispatchers.IO) {
        val resolved = resolveIfShortLink(sourceUrl)
        val statusId = UrlParser.extractTwitterStatusId(resolved)
            ?: return@withContext Result.failure(
                IllegalArgumentException("ไม่พบรหัสโพสต์ X (Twitter) ในลิงก์นี้")
            )

        // Strategy 1: FxTwitter API (fast, multi-resolution MP4 variants + full-res photos)
        val fxResult = runCatching { extractFromFxTwitter(sourceUrl, statusId) }.getOrNull()
        if (fxResult != null && (fxResult.videoQualities.isNotEmpty() || fxResult.imageQualities.isNotEmpty())) {
            return@withContext Result.success(fxResult)
        }

        // Strategy 2: VxTwitter API fallback
        val vxResult = runCatching { extractFromVxTwitter(sourceUrl, statusId) }.getOrNull()
        if (vxResult != null && (vxResult.videoQualities.isNotEmpty() || vxResult.imageQualities.isNotEmpty())) {
            return@withContext Result.success(vxResult)
        }

        Result.failure(
            IllegalStateException("ไม่สามารถดึงวิดีโอหรือรูปภาพจาก X (Twitter) ได้ (โพสต์อาจไม่มีสื่อหรือเป็นบัญชีส่วนตัว)")
        )
    }

    private fun resolveIfShortLink(url: String): String {
        if (!url.contains("t.co/", ignoreCase = true)) return url
        return runCatching {
            val req = Request.Builder().url(url).header("User-Agent", ua).build()
            client.newCall(req).execute().use { it.request.url.toString() }
        }.getOrDefault(url)
    }

    private fun extractFromFxTwitter(sourceUrl: String, statusId: String): ExtractedMedia? {
        val req = Request.Builder()
            .url("https://api.fxtwitter.com/i/status/$statusId")
            .header("User-Agent", ua)
            .header("Accept", "application/json")
            .build()

        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val raw = resp.body?.string() ?: return null
            val root = JSONObject(raw)
            val tweet = root.optJSONObject("tweet") ?: return null

            val authorObj = tweet.optJSONObject("author")
            val author = authorObj?.optString("name")?.ifBlank {
                authorObj.optString("screen_name")
            } ?: "X User"
            val text = tweet.optString("text").trim().ifBlank { "X Post" }
            val media = tweet.optJSONObject("media") ?: return null

            val videoOptions = mutableListOf<QualityOption>()
            val imageOptions = mutableListOf<QualityOption>()
            var thumbUrl: String? = null
            var durationSec = 0L

            val videos = media.optJSONArray("videos")
            if (videos != null) {
                for (i in 0 until videos.length()) {
                    val v = videos.optJSONObject(i) ?: continue
                    val mainUrl = v.optString("url")
                    val vThumb = v.optString("thumbnail_url").takeIf { it.startsWith("http") }
                    if (thumbUrl == null && vThumb != null) thumbUrl = vThumb
                    val dur = v.optDouble("duration", 0.0).toLong()
                    if (dur > durationSec) durationSec = dur

                    val variants = v.optJSONArray("variants")
                    val mp4Variants = mutableListOf<Triple<String, Int, Int>>()
                    if (variants != null) {
                        for (j in 0 until variants.length()) {
                            val vr = variants.optJSONObject(j) ?: continue
                            val ct = vr.optString("content_type")
                            val vUrl = vr.optString("url")
                            if (ct.contains("mp4", ignoreCase = true) && vUrl.startsWith("http")) {
                                val bitrate = vr.optInt("bitrate", 0)
                                val estHeight = inferHeightFromUrl(vUrl, bitrate)
                                mp4Variants.add(Triple(vUrl, estHeight, bitrate / 1000))
                            }
                        }
                    }

                    if (mp4Variants.isNotEmpty() && videos.length() == 1) {
                        val seenHeights = mutableSetOf<Int>()
                        mp4Variants.sortedByDescending { it.third }.forEachIndexed { idx, (url, h, kbps) ->
                            if (seenHeights.add(h)) {
                                videoOptions.add(
                                    QualityOption(
                                        id = "x_vid_${i}_${h}_$idx",
                                        label = "${h}p ${if (h >= 720) "HD" else "SD"} (MP4)",
                                        resolutionHeight = h,
                                        mimeType = "video/mp4",
                                        fileExtension = "mp4",
                                        bitrateKbps = kbps.takeIf { it > 0 },
                                        videoUrl = url,
                                        badgeText = if (idx == 0) "คุณภาพสูงสุด" else "พร้อมเล่นทันที"
                                    )
                                )
                            }
                        }
                    } else if (mainUrl.startsWith("http")) {
                        val h = minOf(v.optInt("height", 720), v.optInt("width", 1280)).coerceAtLeast(480)
                        videoOptions.add(
                            QualityOption(
                                id = "x_vid_main_$i",
                                label = if (videos.length() > 1) "คลิปที่ ${i + 1} (HD MP4)" else "HD ต้นฉบับ (MP4)",
                                resolutionHeight = if (h >= 1000) 1080 else 720,
                                mimeType = "video/mp4",
                                fileExtension = "mp4",
                                videoUrl = mainUrl,
                                badgeText = "พร้อมเล่นทันที"
                            )
                        )
                    }
                }
            }

            val photos = media.optJSONArray("photos")
            if (photos != null) {
                for (i in 0 until photos.length()) {
                    val p = photos.optJSONObject(i) ?: continue
                    val rawUrl = p.optString("url")
                    if (!rawUrl.startsWith("http")) continue
                    val origUrl = upgradeTwitterImageToOrig(rawUrl)
                    if (thumbUrl == null) thumbUrl = origUrl
                    val w = p.optInt("width", 0)
                    val h = p.optInt("height", 0)
                    val dims = if (w > 0 && h > 0) "${w}×${h}" else "ต้นฉบับ"
                    val isPng = origUrl.contains("format=png", true) || origUrl.substringBefore('?').endsWith(".png", true)
                    imageOptions.add(
                        QualityOption(
                            id = "x_img_$i",
                            label = if (photos.length() == 1) "รูปภาพต้นฉบับ ($dims)" else "รูปที่ ${i + 1} ($dims)",
                            resolutionHeight = maxOf(w, h, 1080),
                            mimeType = if (isPng) "image/png" else "image/jpeg",
                            fileExtension = if (isPng) "png" else "jpg",
                            videoUrl = origUrl,
                            isImage = true,
                            badgeText = "ภาพต้นฉบับ"
                        )
                    )
                }
            }

            if (videoOptions.isEmpty() && imageOptions.isEmpty()) return null

            return ExtractedMedia(
                sourceUrl = sourceUrl,
                platform = MediaPlatform.TWITTER,
                title = text,
                author = author,
                durationSeconds = durationSec,
                thumbnailUrl = thumbUrl,
                videoQualities = videoOptions.sortedByDescending { it.resolutionHeight },
                audioQualities = emptyList(),
                imageQualities = imageOptions
            )
        }
    }

    private fun extractFromVxTwitter(sourceUrl: String, statusId: String): ExtractedMedia? {
        val req = Request.Builder()
            .url("https://api.vxtwitter.com/i/status/$statusId")
            .header("User-Agent", ua)
            .header("Accept", "application/json")
            .build()

        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val raw = resp.body?.string() ?: return null
            val root = JSONObject(raw)
            val author = root.optString("user_name").ifBlank { root.optString("user_screen_name", "X User") }
            val text = root.optString("text").trim().ifBlank { "X Post" }
            val mediaArr = root.optJSONArray("media_extended") ?: return null

            val videoOptions = mutableListOf<QualityOption>()
            val imageOptions = mutableListOf<QualityOption>()
            var thumbUrl: String? = null
            var durationSec = 0L

            for (i in 0 until mediaArr.length()) {
                val item = mediaArr.optJSONObject(i) ?: continue
                val type = item.optString("type").lowercase()
                val url = item.optString("url")
                if (!url.startsWith("http")) continue
                val size = item.optJSONObject("size")
                val w = size?.optInt("width", 0) ?: 0
                val h = size?.optInt("height", 0) ?: 0

                if (type == "video" || type == "gif") {
                    val vThumb = item.optString("thumbnail_url").takeIf { it.startsWith("http") }
                    if (thumbUrl == null && vThumb != null) thumbUrl = vThumb
                    val dur = item.optLong("duration_millis", 0L) / 1000L
                    if (dur > durationSec) durationSec = dur
                    val tier = if (minOf(w, h) >= 1000) 1080 else 720
                    videoOptions.add(
                        QualityOption(
                            id = "vx_vid_$i",
                            label = if (type == "gif") "GIF (MP4)" else "${tier}p HD (MP4)",
                            resolutionHeight = tier,
                            mimeType = "video/mp4",
                            fileExtension = "mp4",
                            videoUrl = url,
                            badgeText = "พร้อมเล่นทันที"
                        )
                    )
                } else {
                    val origUrl = upgradeTwitterImageToOrig(url)
                    if (thumbUrl == null) thumbUrl = origUrl
                    val dims = if (w > 0 && h > 0) "${w}×${h}" else "ต้นฉบับ"
                    val isPng = origUrl.contains("format=png", true) || origUrl.substringBefore('?').endsWith(".png", true)
                    imageOptions.add(
                        QualityOption(
                            id = "vx_img_$i",
                            label = "รูปที่ ${imageOptions.size + 1} ($dims)",
                            resolutionHeight = maxOf(w, h, 1080),
                            mimeType = if (isPng) "image/png" else "image/jpeg",
                            fileExtension = if (isPng) "png" else "jpg",
                            videoUrl = origUrl,
                            isImage = true,
                            badgeText = "ภาพต้นฉบับ"
                        )
                    )
                }
            }

            if (videoOptions.isEmpty() && imageOptions.isEmpty()) return null

            return ExtractedMedia(
                sourceUrl = sourceUrl,
                platform = MediaPlatform.TWITTER,
                title = text,
                author = author,
                durationSeconds = durationSec,
                thumbnailUrl = thumbUrl,
                videoQualities = videoOptions,
                audioQualities = emptyList(),
                imageQualities = imageOptions
            )
        }
    }

    private fun upgradeTwitterImageToOrig(url: String): String {
        if (!url.contains("pbs.twimg.com")) return url
        return if (url.contains("name=")) {
            url.replace(Regex("""name=[^&]+"""), "name=orig")
        } else if (url.contains("?")) {
            "$url&name=orig"
        } else {
            "$url?name=orig"
        }
    }

    private fun inferHeightFromUrl(url: String, bitrate: Int): Int {
        val dimMatch = Regex("""/(\d{3,4})x(\d{3,4})/""").find(url)
        if (dimMatch != null) {
            val w = dimMatch.groupValues[1].toIntOrNull() ?: 720
            val h = dimMatch.groupValues[2].toIntOrNull() ?: 720
            val shortEdge = minOf(w, h)
            return when {
                shortEdge >= 1000 -> 1080
                shortEdge >= 700 -> 720
                shortEdge >= 480 -> 480
                else -> 360
            }
        }
        return when {
            bitrate >= 2_000_000 -> 1080
            bitrate >= 800_000 -> 720
            else -> 480
        }
    }
}

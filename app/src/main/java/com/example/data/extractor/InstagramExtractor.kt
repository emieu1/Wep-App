package com.example.data.extractor

import com.example.model.ExtractedMedia
import com.example.model.MediaPlatform
import com.example.model.QualityOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

class InstagramExtractor(
    private val client: OkHttpClient,
    private val webViewExtractor: WebViewMediaExtractor? = null
) {

    private val mobileUa =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/133.0.0.0 Mobile Safari/537.36"

    suspend fun extract(sourceUrl: String): Result<ExtractedMedia> = withContext(Dispatchers.IO) {
        val shortcode = UrlParser.extractInstagramShortcode(sourceUrl)
            ?: return@withContext Result.failure(
                IllegalArgumentException("ไม่พบรหัสโพสต์หรือ Reels ของ Instagram ในลิงก์นี้")
            )

        // Strategy 1: Instagram public GraphQL POST query
        val graphqlResult = runCatching { extractFromGraphQl(sourceUrl, shortcode) }.getOrNull()
        if (graphqlResult != null && graphqlResult.videoQualities.isNotEmpty()) {
            return@withContext Result.success(graphqlResult)
        }

        // Strategy 2: Instagram captioned embed page HTML parsing
        val embedResult = runCatching { extractFromEmbedPage(sourceUrl, shortcode) }.getOrNull()
        if (embedResult != null && embedResult.videoQualities.isNotEmpty()) {
            return@withContext Result.success(embedResult)
        }

        // Strategy 3: On-device WebView (executes Instagram embed/reel JS & captures MP4 stream)
        if (webViewExtractor != null) {
            val wvResult = runCatching { webViewExtractor.extractInstagram(sourceUrl, shortcode) }.getOrNull()
            if (wvResult != null && wvResult.videoQualities.isNotEmpty()) {
                return@withContext Result.success(wvResult)
            }
        }

        Result.failure(
            IllegalStateException("ไม่สามารถดึงวิดีโอจาก Instagram ได้ (โพสต์อาจเป็นบัญชีส่วนตัวหรือต้องเข้าสู่ระบบ)")
        )
    }

    private fun extractFromGraphQl(sourceUrl: String, shortcode: String): ExtractedMedia? {
        val variables = URLEncoder.encode("""{"shortcode":"$shortcode"}""", "UTF-8")
        val url = "https://www.instagram.com/api/graphql?variables=$variables&doc_id=10015901848480474&lsd=AVqbxe3J_YA"

        val request = Request.Builder()
            .url(url)
            .post(okhttp3.RequestBody.Companion.create(null, ByteArray(0)))
            .header("User-Agent", mobileUa)
            .header("Content-Type", "application/x-www-form-urlencoded")
            .header("X-IG-App-ID", "936619743392459")
            .header("X-FB-LSD", "AVqbxe3J_YA")
            .header("X-ASBD-ID", "129477")
            .header("Sec-Fetch-Site", "same-origin")
            .header("Origin", "https://www.instagram.com")
            .header("Referer", "https://www.instagram.com/reel/$shortcode/")
            .header("Accept", "*/*")
            .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            val raw = response.body?.string() ?: return null
            val root = JSONObject(raw)
            val media = root.optJSONObject("data")?.optJSONObject("xdt_shortcode_media")
                ?: root.optJSONObject("data")?.optJSONObject("shortcode_media")
                ?: return null

            return parseMediaJson(sourceUrl, media)
        }
    }

    private fun extractFromEmbedPage(sourceUrl: String, shortcode: String): ExtractedMedia? {
        val embedUrl = "https://www.instagram.com/p/$shortcode/embed/captioned/"
        val request = Request.Builder()
            .url(embedUrl)
            .header("User-Agent", mobileUa)
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .header("Accept-Language", "th-TH,th;q=0.9,en;q=0.8")
            .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            val html = response.body?.string() ?: return null

            // Try extracting embedded gql_data JSON
            val gqlRegex = Regex(""""gql_data"\s*:\s*(\{.+?\})\s*,\s*"has_next_page"""")
            val gqlMatch = gqlRegex.find(html)
            if (gqlMatch != null) {
                val gqlObj = runCatching { JSONObject(gqlMatch.groupValues[1]) }.getOrNull()
                val media = gqlObj?.optJSONObject("shortcode_media")
                if (media != null) {
                    val parsed = parseMediaJson(sourceUrl, media)
                    if (parsed != null) return parsed
                }
            }

            // Fallback: look for video_url directly inside escaped embed JS/HTML
            val videoUrlRegex = Regex(""""video_url"\s*:\s*"([^"]+)"""")
            val rawVideoUrl = videoUrlRegex.find(html)?.groupValues?.getOrNull(1)
                ?.let { unescapeJsonUrl(it) }
                ?: extractMetaContent(html, "og:video")
                ?: return null

            val thumbUrl = extractMetaContent(html, "og:image")
                ?: Regex(""""display_url"\s*:\s*"([^"]+)"""").find(html)?.groupValues?.getOrNull(1)
                    ?.let { unescapeJsonUrl(it) }

            val title = extractMetaContent(html, "og:title")
                ?.takeIf { it.isNotBlank() }
                ?: "Instagram Reel"

            val headers = mapOf("User-Agent" to mobileUa)
            val size = probeContentLength(rawVideoUrl, headers)

            val quality = QualityOption(
                id = "ig_embed_hd",
                label = "HD ต้นฉบับ (MP4)",
                resolutionHeight = 1080,
                mimeType = "video/mp4",
                fileExtension = "mp4",
                fileSizeBytes = size,
                videoUrl = rawVideoUrl,
                badgeText = "พร้อมเล่นทันที",
                requestHeaders = headers
            )

            return ExtractedMedia(
                sourceUrl = sourceUrl,
                platform = MediaPlatform.INSTAGRAM,
                title = title,
                author = "Instagram",
                durationSeconds = 0L,
                thumbnailUrl = thumbUrl,
                videoQualities = listOf(quality),
                audioQualities = emptyList()
            )
        }
    }

    private fun parseMediaJson(sourceUrl: String, media: JSONObject): ExtractedMedia? {
        val owner = media.optJSONObject("owner")
        val author = owner?.optString("full_name")?.ifBlank {
            owner.optString("username")
        } ?: "Instagram"

        val captionEdges = media.optJSONObject("edge_media_to_caption")?.optJSONArray("edges")
        val caption = captionEdges?.optJSONObject(0)?.optJSONObject("node")?.optString("text")
            ?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: "Instagram Video"

        val thumb = media.optString("display_url").ifBlank {
            media.optString("thumbnail_src")
        }.takeIf { it.isNotBlank() }

        val duration = media.optDouble("video_duration", 0.0).toLong()
        val headers = mapOf("User-Agent" to mobileUa)
        val qualities = mutableListOf<QualityOption>()
        val seenUrls = mutableSetOf<String>()

        // Multi-resolution video_versions array if present
        val versions: JSONArray? = media.optJSONArray("video_versions")
        if (versions != null) {
            val parsedVersions = mutableListOf<Triple<Int, Int, String>>()
            for (i in 0 until versions.length()) {
                val v = versions.optJSONObject(i) ?: continue
                val url = v.optString("url")
                if (url.startsWith("http") && seenUrls.add(url)) {
                    val w = v.optInt("width", 720)
                    val h = v.optInt("height", 1280)
                    parsedVersions.add(Triple(w, h, url))
                }
            }
            val distinctTiers = mutableSetOf<Int>()
            parsedVersions.sortedByDescending { minOf(it.first, it.second) }.forEachIndexed { idx, (w, h, url) ->
                val shortEdge = minOf(w, h)
                val tier = when {
                    shortEdge >= 1000 -> 1080
                    shortEdge >= 700 -> 720
                    shortEdge >= 480 -> 480
                    else -> 360
                }
                if (distinctTiers.add(tier)) {
                    val label = when {
                        tier >= 1080 -> "1080p Full HD"
                        tier >= 720 -> "720p HD"
                        tier >= 480 -> "480p SD"
                        else -> "360p ประหยัดพื้นที่"
                    }
                    qualities.add(
                        QualityOption(
                            id = "ig_ver_${tier}_$idx",
                            label = label,
                            resolutionHeight = tier,
                            mimeType = "video/mp4",
                            fileExtension = "mp4",
                            fileSizeBytes = probeContentLength(url, headers),
                            videoUrl = url,
                            badgeText = if (idx == 0) "คุณภาพสูงสุด" else "พร้อมเล่นทันที",
                            requestHeaders = headers
                        )
                    )
                }
            }
        }

        // Single video_url fallback
        val directVideoUrl = media.optString("video_url")
        if (directVideoUrl.startsWith("http") && seenUrls.add(directVideoUrl)) {
            val dims = media.optJSONObject("dimensions")
            val w = dims?.optInt("width", 720) ?: 720
            val h = dims?.optInt("height", 1280) ?: 1280
            val shortEdge = minOf(w, h)
            val tier = if (shortEdge >= 1000) 1080 else 720
            qualities.add(
                QualityOption(
                    id = "ig_main_mp4",
                    label = if (tier >= 1080) "1080p Full HD (ต้นฉบับ)" else "720p HD (ต้นฉบับ)",
                    resolutionHeight = tier,
                    mimeType = "video/mp4",
                    fileExtension = "mp4",
                    fileSizeBytes = probeContentLength(directVideoUrl, headers),
                    videoUrl = directVideoUrl,
                    badgeText = "พร้อมเล่นทันที",
                    requestHeaders = headers
                )
            )
        }

        // Sidecar carousel video check
        if (qualities.isEmpty()) {
            val sidecar = media.optJSONObject("edge_sidecar_to_children")?.optJSONArray("edges")
            if (sidecar != null) {
                for (i in 0 until sidecar.length()) {
                    val node = sidecar.optJSONObject(i)?.optJSONObject("node") ?: continue
                    val vUrl = node.optString("video_url")
                    if (vUrl.startsWith("http") && seenUrls.add(vUrl)) {
                        qualities.add(
                            QualityOption(
                                id = "ig_slide_$i",
                                label = "คลิปที่ ${i + 1} (HD MP4)",
                                resolutionHeight = 720,
                                mimeType = "video/mp4",
                                fileExtension = "mp4",
                                fileSizeBytes = probeContentLength(vUrl, headers),
                                videoUrl = vUrl,
                                badgeText = "พร้อมเล่นทันที",
                                requestHeaders = headers
                            )
                        )
                    }
                }
            }
        }

        if (qualities.isEmpty()) return null

        return ExtractedMedia(
            sourceUrl = sourceUrl,
            platform = MediaPlatform.INSTAGRAM,
            title = caption,
            author = author,
            durationSeconds = duration,
            thumbnailUrl = thumb,
            videoQualities = qualities.sortedByDescending { it.resolutionHeight },
            audioQualities = emptyList()
        )
    }

    private fun probeContentLength(url: String, headers: Map<String, String>): Long? {
        return try {
            val reqBuilder = Request.Builder().url(url).head()
            headers.forEach { (k, v) -> reqBuilder.header(k, v) }
            client.newCall(reqBuilder.build()).execute().use { resp ->
                resp.header("Content-Length")?.toLongOrNull()?.takeIf { it > 0 }
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun unescapeJsonUrl(raw: String): String {
        return raw
            .replace("\\u0026", "&")
            .replace("\\/", "/")
            .replace("&amp;", "&")
    }

    private fun extractMetaContent(html: String, property: String): String? {
        val regex = Regex(
            """<meta[^>]+property=["']$property["'][^>]+content=["']([^"']+)["']""",
            RegexOption.IGNORE_CASE
        )
        return regex.find(html)?.groupValues?.getOrNull(1)?.replace("&amp;", "&")
    }
}

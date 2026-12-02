package com.example.data.extractor

import com.example.model.ExtractedMedia
import com.example.model.MediaPlatform
import com.example.model.QualityOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

class FacebookExtractor(
    private val client: OkHttpClient,
    private val webViewExtractor: WebViewMediaExtractor? = null
) {
    private val desktopUa =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/133.0.0.0 Safari/537.36"

    suspend fun extract(sourceUrl: String): Result<ExtractedMedia> = withContext(Dispatchers.IO) {
        val resolvedUrl = resolveRedirects(sourceUrl)

        // Strategy 1: Direct desktop HTML parsing for HD/SD native video URLs and photos
        val direct = runCatching { extractFromWebHtml(sourceUrl, resolvedUrl) }.getOrNull()
        if (direct != null && (direct.videoQualities.isNotEmpty() || direct.imageQualities.isNotEmpty())) {
            return@withContext Result.success(direct)
        }

        // Strategy 2: On-device WebView fallback (executes Facebook JS & intercepts fbcdn MP4/images)
        if (webViewExtractor != null) {
            val wvResult = runCatching { webViewExtractor.extractFacebook(sourceUrl, resolvedUrl) }.getOrNull()
            if (wvResult != null && (wvResult.videoQualities.isNotEmpty() || wvResult.imageQualities.isNotEmpty())) {
                return@withContext Result.success(wvResult)
            }
        }

        Result.failure(
            IllegalStateException("ไม่สามารถดึงวิดีโอหรือรูปภาพจาก Facebook ได้ (โพสต์อาจเป็นส่วนตัวหรือต้องเข้าสู่ระบบ)")
        )
    }

    private fun resolveRedirects(url: String): String {
        return runCatching {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", desktopUa)
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .build()
            client.newCall(req).execute().use { it.request.url.toString() }
        }.getOrDefault(url)
    }

    private fun extractFromWebHtml(sourceUrl: String, resolvedUrl: String): ExtractedMedia? {
        val normalizedUrl = resolvedUrl
            .replace("://m.facebook.com", "://www.facebook.com")
            .replace("://mbasic.facebook.com", "://www.facebook.com")

        val fbCookie = CookieVaultManager.getCookieHeader("https://www.facebook.com")
            ?: CookieVaultManager.getCookieHeader("https://m.facebook.com")

        val reqBuilder = Request.Builder()
            .url(normalizedUrl)
            .header("User-Agent", desktopUa)
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .header("Accept-Language", "en-US,en;q=0.9")
            .header("Sec-Fetch-Mode", "navigate")
            .header("Sec-Fetch-Site", "none")
            .header("Sec-Fetch-Dest", "document")
        if (!fbCookie.isNullOrBlank()) {
            reqBuilder.header("Cookie", fbCookie)
        }
        val req = reqBuilder.build()

        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val html = resp.body?.string() ?: return null

            val headers = buildMap {
                put("User-Agent", desktopUa)
                put("Referer", "https://www.facebook.com/")
                if (!fbCookie.isNullOrBlank()) put("Cookie", fbCookie)
            }

            val hdUrl = firstRegexMatch(
                html,
                listOf(
                    """"browser_native_hd_url"\s*:\s*"([^"]+)"""",
                    """"playable_url_quality_hd"\s*:\s*"([^"]+)""""
                )
            )?.let(::unescapeJsonUrl)?.takeIf { it.startsWith("http") }

            val sdUrl = firstRegexMatch(
                html,
                listOf(
                    """"browser_native_sd_url"\s*:\s*"([^"]+)"""",
                    """"playable_url"\s*:\s*"([^"]+)""""
                )
            )?.let(::unescapeJsonUrl)?.takeIf { it.startsWith("http") }

            val ogVideo = extractMetaContent(html, "og:video")
                ?.takeIf { it.startsWith("http") }
            val ogImage = extractMetaContent(html, "og:image")
                ?.takeIf { it.startsWith("http") }
            val title = extractMetaContent(html, "og:title")
                ?.takeIf { it.isNotBlank() && !it.equals("Facebook", ignoreCase = true) }
                ?: "Facebook Video"

            val videoOptions = mutableListOf<QualityOption>()
            val seen = mutableSetOf<String>()

            if (hdUrl != null && seen.add(hdUrl)) {
                videoOptions.add(
                    QualityOption(
                        id = "fb_hd",
                        label = "1080p Full HD (MP4)",
                        resolutionHeight = 1080,
                        mimeType = "video/mp4",
                        fileExtension = "mp4",
                        videoUrl = hdUrl,
                        badgeText = "คุณภาพสูงสุด",
                        requestHeaders = headers
                    )
                )
            }
            if (sdUrl != null && seen.add(sdUrl)) {
                videoOptions.add(
                    QualityOption(
                        id = "fb_sd",
                        label = "720p HD (มาตรฐาน)",
                        resolutionHeight = 720,
                        mimeType = "video/mp4",
                        fileExtension = "mp4",
                        videoUrl = sdUrl,
                        badgeText = "พร้อมเล่นทันที",
                        requestHeaders = headers
                    )
                )
            }
            if (videoOptions.isEmpty() && ogVideo != null && seen.add(ogVideo)) {
                videoOptions.add(
                    QualityOption(
                        id = "fb_og",
                        label = "HD ต้นฉบับ (MP4)",
                        resolutionHeight = 720,
                        mimeType = "video/mp4",
                        fileExtension = "mp4",
                        videoUrl = ogVideo,
                        badgeText = "พร้อมเล่นทันที",
                        requestHeaders = headers
                    )
                )
            }

            val imageOptions = mutableListOf<QualityOption>()
            if (ogImage != null && !ogImage.contains("rsrc.php", ignoreCase = true)) {
                imageOptions.add(
                    QualityOption(
                        id = "fb_img_0",
                        label = if (videoOptions.isEmpty()) "รูปภาพต้นฉบับ" else "ภาพปก",
                        resolutionHeight = 1080,
                        mimeType = "image/jpeg",
                        fileExtension = "jpg",
                        videoUrl = ogImage,
                        isImage = true,
                        badgeText = if (videoOptions.isEmpty()) "ภาพต้นฉบับ" else "ภาพปก",
                        requestHeaders = headers
                    )
                )
            }

            if (videoOptions.isEmpty() && imageOptions.isEmpty()) return null

            return ExtractedMedia(
                sourceUrl = sourceUrl,
                platform = MediaPlatform.FACEBOOK,
                title = title,
                author = "Facebook",
                thumbnailUrl = ogImage,
                videoQualities = videoOptions,
                audioQualities = emptyList(),
                imageQualities = imageOptions
            )
        }
    }

    private fun firstRegexMatch(text: String, patterns: List<String>): String? {
        for (p in patterns) {
            val m = Regex(p).find(text)?.groupValues?.getOrNull(1)
            if (!m.isNullOrBlank()) return m
        }
        return null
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

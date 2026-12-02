package com.example.data.extractor

import com.example.model.ExtractedMedia
import com.example.model.MediaPlatform
import com.example.model.QualityOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder

class TikTokExtractor(
    private val client: OkHttpClient,
    private val webViewExtractor: WebViewMediaExtractor? = null
) {

    private val desktopUa =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/133.0.0.0 Safari/537.36"

    private val mobileUa =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/133.0.0.0 Mobile Safari/537.36"

    suspend fun extract(sourceUrl: String): Result<ExtractedMedia> = withContext(Dispatchers.IO) {
        val resolvedUrl = resolveRedirects(sourceUrl)

        // Strategy 1: Direct on-device HTML rehydration JSON parsing (gives full bitrateInfo quality list + imagePost!)
        val directResult = runCatching { extractFromWebPage(resolvedUrl) }.getOrNull()
        if (directResult != null && (directResult.videoQualities.isNotEmpty() || directResult.imageQualities.isNotEmpty())) {
            return@withContext Result.success(directResult)
        }

        // Strategy 2: Reliable TikWM POST JSON fallback for HD/SD no-watermark + photo slideshow + MP3 audio
        val postFallback = runCatching { extractFromTikWmPost(resolvedUrl) }.getOrNull()
        if (postFallback != null && (postFallback.videoQualities.isNotEmpty() || postFallback.imageQualities.isNotEmpty() || postFallback.audioQualities.isNotEmpty())) {
            return@withContext Result.success(postFallback)
        }

        // Strategy 3: TikWM GET fallback
        val getFallback = runCatching { extractFromTikWm(resolvedUrl) }.getOrNull()
        if (getFallback != null && (getFallback.videoQualities.isNotEmpty() || getFallback.imageQualities.isNotEmpty() || getFallback.audioQualities.isNotEmpty())) {
            return@withContext Result.success(getFallback)
        }

        // Strategy 4: On-device WebView fallback (solves JS/CAPTCHA challenges with real cookies)
        if (webViewExtractor != null) {
            val wvResult = runCatching { webViewExtractor.extractTikTok(sourceUrl, resolvedUrl) }.getOrNull()
            if (wvResult != null && (wvResult.videoQualities.isNotEmpty() || wvResult.imageQualities.isNotEmpty() || wvResult.audioQualities.isNotEmpty())) {
                return@withContext Result.success(wvResult)
            }
        }

        Result.failure(
            IllegalStateException("ไม่สามารถดึงข้อมูลวิดีโอหรือรูปภาพจาก TikTok ได้ กรุณาตรวจสอบว่าโพสต์เป็นสาธารณะ")
        )
    }

    private fun resolveRedirects(url: String): String {
        return try {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", desktopUa)
                .build()
            client.newCall(req).execute().use { resp ->
                resp.request.url.toString()
            }
        } catch (_: Exception) {
            url
        }
    }

    private fun extractFromWebPage(url: String): ExtractedMedia? {
        val vaultCookie = CookieVaultManager.getCookieHeader("https://www.tiktok.com")
            ?: CookieVaultManager.getCookieHeader("https://m.tiktok.com")

        val reqBuilder = Request.Builder()
            .url(url)
            .header("User-Agent", desktopUa)
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .header("Accept-Language", "th-TH,th;q=0.9,en-US;q=0.8")
        if (!vaultCookie.isNullOrBlank()) {
            reqBuilder.header("Cookie", vaultCookie)
        }
        val request = reqBuilder.build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            val responseCookies = response.headers("Set-Cookie")
                .mapNotNull { it.substringBefore(';').takeIf { pair -> pair.contains('=') } }
                .joinToString("; ")
            val mergedCookies = listOfNotNull(
                vaultCookie?.takeIf { it.isNotBlank() },
                responseCookies.takeIf { it.isNotBlank() }
            ).joinToString("; ")
            val html = response.body?.string() ?: return null

            val jsonRaw = extractScriptTagJson(html, "__UNIVERSAL_DATA_FOR_REHYDRATION__")
                ?: return null
            val root = JSONObject(jsonRaw)
            val defaultScope = root.optJSONObject("__DEFAULT_SCOPE__") ?: return null
            val videoDetail = defaultScope.optJSONObject("webapp.video-detail") ?: return null
            val itemStruct = videoDetail.optJSONObject("itemInfo")?.optJSONObject("itemStruct")
                ?: return null

            val desc = itemStruct.optString("desc").ifBlank { "TikTok Video" }
            val authorObj = itemStruct.optJSONObject("author")
            val author = authorObj?.optString("nickname")?.ifBlank {
                authorObj.optString("uniqueId")
            } ?: "TikTok Creator"

            val videoObj = itemStruct.optJSONObject("video")
            val duration = videoObj?.optLong("duration", 0L) ?: 0L
            var cover = videoObj?.optString("originCover")?.ifBlank {
                videoObj.optString("cover")
            }?.takeIf { it.isNotBlank() }

            val downloadHeaders = buildMap {
                put("User-Agent", desktopUa)
                put("Referer", "https://www.tiktok.com/")
                if (mergedCookies.isNotBlank()) put("Cookie", mergedCookies)
            }

            // Parse TikTok Photo Mode / Slideshow (imagePost.images)
            val imageOptions = mutableListOf<QualityOption>()
            val imagePost = itemStruct.optJSONObject("imagePost")
            val imagesArr = imagePost?.optJSONArray("images")
            if (imagesArr != null && imagesArr.length() > 0) {
                for (i in 0 until imagesArr.length()) {
                    val imgItem = imagesArr.optJSONObject(i) ?: continue
                    val urlList = imgItem.optJSONObject("imageURL")?.optJSONArray("urlList") ?: continue
                    val imgUrl = (0 until urlList.length())
                        .mapNotNull { urlList.optString(it).takeIf { u -> u.startsWith("http") } }
                        .firstOrNull { u -> u.contains(".jpeg", true) || u.contains(".jpg", true) }
                        ?: (0 until urlList.length())
                            .mapNotNull { urlList.optString(it).takeIf { u -> u.startsWith("http") } }
                            .firstOrNull()
                        ?: continue

                    if (cover == null) cover = imgUrl
                    val imgW = imgItem.optInt("imageWidth", 0)
                    val imgH = imgItem.optInt("imageHeight", 0)
                    val dimsLabel = if (imgW > 0 && imgH > 0) "${imgW}×${imgH}" else "ต้นฉบับ"
                    val isWebp = imgUrl.substringBefore('?').lowercase().endsWith(".webp")
                    imageOptions.add(
                        QualityOption(
                            id = "tt_img_$i",
                            label = "รูปที่ ${i + 1} ($dimsLabel)",
                            resolutionHeight = maxOf(imgH, imgW, 1080),
                            mimeType = if (isWebp) "image/webp" else "image/jpeg",
                            fileExtension = if (isWebp) "webp" else "jpg",
                            videoUrl = imgUrl,
                            isImage = true,
                            badgeText = "ไร้ลายน้ำ",
                            requestHeaders = downloadHeaders
                        )
                    )
                }
            }

            val videoOptions = mutableListOf<QualityOption>()
            val seenHeights = mutableSetOf<Int>()

            // Parse bitrateInfo for multi-quality selection (e.g. 1080p, 720p, 540p)
            val bitrateInfo = videoObj?.optJSONArray("bitrateInfo")
            if (bitrateInfo != null && imageOptions.isEmpty()) {
                for (i in 0 until bitrateInfo.length()) {
                    val item = bitrateInfo.optJSONObject(i) ?: continue
                    val playAddr = item.optJSONObject("PlayAddr") ?: continue
                    val urlList = playAddr.optJSONArray("UrlList") ?: continue
                    val streamUrl = (0 until urlList.length())
                        .mapNotNull { urlList.optString(it).takeIf { u -> u.startsWith("http") } }
                        .firstOrNull() ?: continue

                    val gearName = item.optString("GearName")
                    val width = playAddr.optInt("Width", videoObj.optInt("width", 576))
                    val height = playAddr.optInt("Height", videoObj.optInt("height", 1024))
                    val qualityTier = inferVerticalQualityTier(width, height, gearName)
                    if (!seenHeights.add(qualityTier)) continue

                    val sizeBytes = playAddr.optString("DataSize").toLongOrNull()
                        ?: playAddr.optLong("DataSize", -1L).takeIf { it > 0 }
                    val bitrateKbps = item.optInt("Bitrate", 0) / 1000

                    videoOptions.add(
                        QualityOption(
                            id = "tt_direct_${qualityTier}_$i",
                            label = qualityLabelForTier(qualityTier),
                            resolutionHeight = qualityTier,
                            mimeType = "video/mp4",
                            fileExtension = "mp4",
                            fileSizeBytes = sizeBytes,
                            bitrateKbps = bitrateKbps.takeIf { it > 0 },
                            videoUrl = streamUrl,
                            isAudioOnly = false,
                            requiresMuxing = false,
                            badgeText = "ไร้ลายน้ำ",
                            requestHeaders = downloadHeaders
                        )
                    )
                }
            }

            if (videoOptions.isEmpty() && imageOptions.isEmpty() && videoObj != null) {
                val playUrl = videoObj.optString("playAddr").ifBlank { videoObj.optString("downloadAddr") }
                if (playUrl.startsWith("http")) {
                    val tier = inferVerticalQualityTier(
                        videoObj.optInt("width", 720),
                        videoObj.optInt("height", 1280),
                        ""
                    )
                    videoOptions.add(
                        QualityOption(
                            id = "tt_play_main",
                            label = qualityLabelForTier(tier),
                            resolutionHeight = tier,
                            mimeType = "video/mp4",
                            fileExtension = "mp4",
                            videoUrl = playUrl,
                            badgeText = "ไร้ลายน้ำ",
                            requestHeaders = downloadHeaders
                        )
                    )
                }
            }

            val audioOptions = mutableListOf<QualityOption>()
            val musicObj = itemStruct.optJSONObject("music")
            val musicUrl = musicObj?.optString("playUrl")
            if (!musicUrl.isNullOrBlank() && musicUrl.startsWith("http")) {
                audioOptions.add(
                    QualityOption(
                        id = "tt_music",
                        label = "เสียงต้นฉบับ (MP3)",
                        resolutionHeight = 0,
                        mimeType = "audio/mpeg",
                        fileExtension = "mp3",
                        videoUrl = musicUrl,
                        isAudioOnly = true,
                        badgeText = "ไฟล์เสียง",
                        requestHeaders = downloadHeaders
                    )
                )
            }

            if (videoOptions.isEmpty() && imageOptions.isEmpty()) return null

            return ExtractedMedia(
                sourceUrl = url,
                platform = MediaPlatform.TIKTOK,
                title = desc,
                author = author,
                durationSeconds = duration,
                thumbnailUrl = cover,
                videoQualities = videoOptions.sortedByDescending { it.resolutionHeight },
                audioQualities = audioOptions,
                imageQualities = imageOptions
            )
        }
    }

    private fun extractFromTikWmPost(url: String): ExtractedMedia? {
        val formBody = okhttp3.FormBody.Builder()
            .add("url", url)
            .add("hd", "1")
            .build()
        val request = Request.Builder()
            .url("https://www.tikwm.com/api/")
            .post(formBody)
            .header("User-Agent", mobileUa)
            .header("Accept", "application/json")
            .header("Origin", "https://www.tikwm.com")
            .header("Referer", "https://www.tikwm.com/")
            .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            val raw = response.body?.string() ?: return null
            return parseTikWmResponse(url, raw)
        }
    }

    private fun extractFromTikWm(url: String): ExtractedMedia? {
        val encoded = URLEncoder.encode(url, "UTF-8")
        val request = Request.Builder()
            .url("https://www.tikwm.com/api/?url=$encoded&hd=1")
            .header("User-Agent", desktopUa)
            .header("Accept", "application/json")
            .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            val raw = response.body?.string() ?: return null
            return parseTikWmResponse(url, raw)
        }
    }

    private fun parseTikWmResponse(url: String, raw: String): ExtractedMedia? {
        val root = JSONObject(raw)
        if (root.optInt("code", -1) != 0) return null
        val data = root.optJSONObject("data") ?: return null

            val title = data.optString("title").ifBlank { "TikTok Video" }
            val authorObj = data.optJSONObject("author")
            val author = authorObj?.optString("nickname")?.ifBlank {
                authorObj.optString("unique_id")
            } ?: "TikTok Creator"
            val duration = data.optLong("duration", 0L)
            val cover = normalizeTikWmUrl(data.optString("origin_cover").ifBlank { data.optString("cover") })

            val headers = mapOf("User-Agent" to desktopUa)
            val imageOptions = mutableListOf<QualityOption>()
            val imagesArr = data.optJSONArray("images")
            if (imagesArr != null && imagesArr.length() > 0) {
                for (i in 0 until imagesArr.length()) {
                    val imgUrl = normalizeTikWmUrl(imagesArr.optString(i)) ?: continue
                    val isWebp = imgUrl.substringBefore('?').lowercase().endsWith(".webp")
                    imageOptions.add(
                        QualityOption(
                            id = "tt_wm_img_$i",
                            label = "รูปที่ ${i + 1} (ต้นฉบับ)",
                            resolutionHeight = 1080,
                            mimeType = if (isWebp) "image/webp" else "image/jpeg",
                            fileExtension = if (isWebp) "webp" else "jpg",
                            videoUrl = imgUrl,
                            isImage = true,
                            badgeText = "ไร้ลายน้ำ",
                            requestHeaders = headers
                        )
                    )
                }
            }

            val videoOptions = mutableListOf<QualityOption>()
            val isPhotoSlideshow = imageOptions.isNotEmpty() && duration == 0L

            if (!isPhotoSlideshow) {
                val hdPlay = normalizeTikWmUrl(data.optString("hdplay"))
                val hdSize = data.optLong("hd_size", -1L).takeIf { it > 0 }
                if (hdPlay != null && !hdPlay.substringBefore('?').endsWith(".mp3", ignoreCase = true)) {
                    videoOptions.add(
                        QualityOption(
                            id = "tt_wm_hd",
                            label = "1080p Full HD",
                            resolutionHeight = 1080,
                            mimeType = "video/mp4",
                            fileExtension = "mp4",
                            fileSizeBytes = hdSize,
                            videoUrl = hdPlay,
                            badgeText = "HD ไร้ลายน้ำ",
                            requestHeaders = headers
                        )
                    )
                }

                val sdPlay = normalizeTikWmUrl(data.optString("play"))
                val sdSize = data.optLong("size", -1L).takeIf { it > 0 }
                if (sdPlay != null && sdPlay != hdPlay && !sdPlay.substringBefore('?').endsWith(".mp3", ignoreCase = true)) {
                    videoOptions.add(
                        QualityOption(
                            id = "tt_wm_sd",
                            label = "720p HD (มาตรฐาน)",
                            resolutionHeight = 720,
                            mimeType = "video/mp4",
                            fileExtension = "mp4",
                            fileSizeBytes = sdSize,
                            videoUrl = sdPlay,
                            badgeText = "ไร้ลายน้ำ",
                            requestHeaders = headers
                        )
                    )
                }

                val wmPlay = normalizeTikWmUrl(data.optString("wmplay"))
                val wmSize = data.optLong("wm_size", -1L).takeIf { it > 0 }
                if (wmPlay != null && !wmPlay.substringBefore('?').endsWith(".mp3", ignoreCase = true)) {
                    videoOptions.add(
                        QualityOption(
                            id = "tt_wm_orig",
                            label = "540p (ต้นฉบับมีลายน้ำ)",
                            resolutionHeight = 540,
                            mimeType = "video/mp4",
                            fileExtension = "mp4",
                            fileSizeBytes = wmSize,
                            videoUrl = wmPlay,
                            badgeText = "ต้นฉบับ",
                            requestHeaders = headers
                        )
                    )
                }
            }

            val audioOptions = mutableListOf<QualityOption>()
            val musicUrl = normalizeTikWmUrl(data.optString("music"))
            if (musicUrl != null) {
                audioOptions.add(
                    QualityOption(
                        id = "tt_wm_audio",
                        label = "เสียงต้นฉบับ (MP3)",
                        resolutionHeight = 0,
                        mimeType = "audio/mpeg",
                        fileExtension = "mp3",
                        videoUrl = musicUrl,
                        isAudioOnly = true,
                        badgeText = "ไฟล์เสียง",
                        requestHeaders = headers
                    )
                )
            }

            return ExtractedMedia(
                sourceUrl = url,
                platform = MediaPlatform.TIKTOK,
                title = title,
                author = author,
                durationSeconds = duration,
                thumbnailUrl = cover ?: imageOptions.firstOrNull()?.videoUrl,
                videoQualities = videoOptions,
                audioQualities = audioOptions,
                imageQualities = imageOptions
            )
    }

    private fun normalizeTikWmUrl(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        return when {
            raw.startsWith("http://") || raw.startsWith("https://") -> raw
            raw.startsWith("/") -> "https://www.tikwm.com$raw"
            else -> null
        }
    }

    private fun extractScriptTagJson(html: String, scriptId: String): String? {
        val idMarker = "id=\"$scriptId\""
        val idIndex = html.indexOf(idMarker)
        if (idIndex == -1) return null
        val contentStart = html.indexOf('>', idIndex)
        if (contentStart == -1) return null
        val contentEnd = html.indexOf("</script>", contentStart)
        if (contentEnd == -1) return null
        return html.substring(contentStart + 1, contentEnd).trim()
    }

    private fun inferVerticalQualityTier(width: Int, height: Int, gearName: String): Int {
        val shortEdge = minOf(width, height)
        return when {
            gearName.contains("1080") || shortEdge >= 1000 -> 1080
            gearName.contains("720") || shortEdge >= 700 -> 720
            gearName.contains("540") || shortEdge >= 500 -> 540
            else -> 480
        }
    }

    private fun qualityLabelForTier(tier: Int): String = when {
        tier >= 1080 -> "1080p Full HD"
        tier >= 720 -> "720p HD"
        tier >= 540 -> "540p ประหยัดพื้นที่"
        else -> "${tier}p"
    }
}

package com.example.data.extractor

import com.example.model.ExtractedMedia
import com.example.model.MediaPlatform
import com.example.model.QualityOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.math.BigInteger
import java.net.URLEncoder

class InstagramExtractor(
    private val client: OkHttpClient,
    private val webViewExtractor: WebViewMediaExtractor? = null
) {

    private val desktopUa =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/133.0.0.0 Safari/537.36"

    private val mobileUa =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/133.0.0.0 Mobile Safari/537.36"

    private val shortcodeAlphabet =
        "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"

    suspend fun extract(sourceUrl: String): Result<ExtractedMedia> = withContext(Dispatchers.IO) {
        // Strategy 0A: Instagram Stories (requires logged-in Cookie Vault session)
        val storyUser = UrlParser.extractInstagramStoryUsername(sourceUrl)
        if (storyUser != null) {
            return@withContext extractStories(sourceUrl, storyUser)
        }

        val shortcode = UrlParser.extractInstagramShortcode(sourceUrl)
            ?: return@withContext Result.failure(
                IllegalArgumentException("ไม่พบรหัสโพสต์, Reels หรือ Stories ของ Instagram ในลิงก์นี้")
            )

        // Strategy 0B: Logged-in Private/Age-Restricted API via Cookie Vault (if user signed in)
        val sessionCookie = CookieVaultManager.getInstagramSessionCookie()
        if (!sessionCookie.isNullOrBlank()) {
            val authResult = runCatching { extractWithSessionCookie(sourceUrl, shortcode, sessionCookie) }.getOrNull()
            if (authResult != null && (authResult.videoQualities.isNotEmpty() || authResult.imageQualities.isNotEmpty())) {
                return@withContext Result.success(authResult)
            }
        }

        // Strategy 1: Logged-out Polaris Desktop GraphQL (supports Reels, Videos, Photos & Carousels)
        val polarisResult = runCatching { extractFromPolarisGraphQl(sourceUrl, shortcode) }.getOrNull()
        if (polarisResult != null && (polarisResult.videoQualities.isNotEmpty() || polarisResult.imageQualities.isNotEmpty())) {
            return@withContext Result.success(polarisResult)
        }

        // Strategy 2: Legacy Instagram public GraphQL POST query
        val graphqlResult = runCatching { extractFromGraphQl(sourceUrl, shortcode) }.getOrNull()
        if (graphqlResult != null && (graphqlResult.videoQualities.isNotEmpty() || graphqlResult.imageQualities.isNotEmpty())) {
            return@withContext Result.success(graphqlResult)
        }

        // Strategy 3: Instagram captioned embed page HTML parsing
        val embedResult = runCatching { extractFromEmbedPage(sourceUrl, shortcode) }.getOrNull()
        if (embedResult != null && (embedResult.videoQualities.isNotEmpty() || embedResult.imageQualities.isNotEmpty())) {
            return@withContext Result.success(embedResult)
        }

        // Strategy 4: On-device WebView (executes Instagram embed/reel JS & captures MP4/image)
        if (webViewExtractor != null) {
            val wvResult = runCatching { webViewExtractor.extractInstagram(sourceUrl, shortcode) }.getOrNull()
            if (wvResult != null && (wvResult.videoQualities.isNotEmpty() || wvResult.imageQualities.isNotEmpty())) {
                return@withContext Result.success(wvResult)
            }
        }

        Result.failure(
            IllegalStateException("ไม่สามารถดึงวิดีโอหรือรูปภาพจาก Instagram ได้ (หากเป็นบัญชีส่วนตัว ให้ล็อกอินใน ตั้งค่า → Cookie Vault ก่อน)")
        )
    }

    private fun extractWithSessionCookie(sourceUrl: String, shortcode: String, sessionCookie: String): ExtractedMedia? {
        val mediaId = shortcodeToMediaId(shortcode)
        if (mediaId == "0") return null
        val cfg = RemoteExtractorConfig.current
        val req = Request.Builder()
            .url("https://www.instagram.com/api/v1/media/$mediaId/info/")
            .header("User-Agent", desktopUa)
            .header("X-IG-App-ID", cfg.igAppId)
            .header("X-ASBD-ID", cfg.igAsbdId)
            .header("Cookie", sessionCookie)
            .header("Referer", "https://www.instagram.com/p/$shortcode/")
            .header("Accept", "*/*")
            .build()

        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val raw = resp.body?.string()?.trim() ?: return null
            if (!raw.startsWith("{")) return null
            val item = JSONObject(raw).optJSONArray("items")?.optJSONObject(0) ?: return null
            return parsePolarisMediaJson(sourceUrl, item)
        }
    }

    private fun extractStories(sourceUrl: String, username: String): Result<ExtractedMedia> {
        val sessionCookie = CookieVaultManager.getInstagramSessionCookie()
            ?: return Result.failure(
                IllegalStateException("การดาวน์โหลด Instagram Stories ต้องล็อกอินก่อนที่ ตั้งค่า → จัดการบัญชี (Cookie Vault)")
            )

        return runCatching {
            val cfg = RemoteExtractorConfig.current
            val profileReq = Request.Builder()
                .url("https://www.instagram.com/api/v1/users/web_profile_info/?username=$username")
                .header("User-Agent", desktopUa)
                .header("X-IG-App-ID", cfg.igAppId)
                .header("Cookie", sessionCookie)
                .header("Referer", "https://www.instagram.com/$username/")
                .build()

            val userId = client.newCall(profileReq).execute().use { resp ->
                if (!resp.isSuccessful) throw IllegalStateException("ไม่สามารถดึงข้อมูลผู้ใช้ @$username ได้")
                val raw = resp.body?.string().orEmpty()
                JSONObject(raw).optJSONObject("data")?.optJSONObject("user")?.optString("id")
                    ?.takeIf { it.isNotBlank() }
                    ?: throw IllegalStateException("ไม่พบผู้ใช้ @$username (คุกกี้อาจหมดอายุ)")
            }

            val storiesReq = Request.Builder()
                .url("https://www.instagram.com/api/v1/feed/reels_media/?reel_ids=$userId")
                .header("User-Agent", desktopUa)
                .header("X-IG-App-ID", cfg.igAppId)
                .header("Cookie", sessionCookie)
                .header("Referer", "https://www.instagram.com/stories/$username/")
                .build()

            client.newCall(storiesReq).execute().use { resp ->
                if (!resp.isSuccessful) throw IllegalStateException("ไม่สามารถดึง Stories ของ @$username ได้")
                val raw = resp.body?.string().orEmpty()
                val items = JSONObject(raw).optJSONArray("reels_media")?.optJSONObject(0)?.optJSONArray("items")
                    ?: throw IllegalStateException("ไม่พบ Stories ที่กำลังแสดงอยู่ของ @$username")

                val headers = mapOf("User-Agent" to desktopUa, "Cookie" to sessionCookie)
                val videoOptions = mutableListOf<QualityOption>()
                val imageOptions = mutableListOf<QualityOption>()
                var thumbUrl: String? = null

                for (i in 0 until items.length()) {
                    val item = items.optJSONObject(i) ?: continue
                    val bestImg = pickBestImageCandidate(item.optJSONObject("image_versions2")?.optJSONArray("candidates"))
                    if (thumbUrl == null && bestImg != null) thumbUrl = bestImg.first
                    val vids = item.optJSONArray("video_versions")
                    if (vids != null && vids.length() > 0) {
                        val bestVid = pickBestVideoVersion(vids, item.optInt("original_width", 720), item.optInt("original_height", 1280))
                        if (bestVid != null) {
                            videoOptions.add(
                                QualityOption(
                                    id = "ig_story_v_$i",
                                    label = "Story วิดีโอ #${videoOptions.size + 1} (HD MP4)",
                                    resolutionHeight = resolutionTier(bestVid.second, bestVid.third),
                                    mimeType = "video/mp4",
                                    fileExtension = "mp4",
                                    videoUrl = bestVid.first,
                                    badgeText = "Story",
                                    requestHeaders = headers
                                )
                            )
                        }
                    } else if (bestImg != null) {
                        imageOptions.add(
                            QualityOption(
                                id = "ig_story_img_$i",
                                label = "Story รูปที่ ${imageOptions.size + 1}",
                                resolutionHeight = maxOf(bestImg.second, bestImg.third, 1080),
                                mimeType = mimeTypeForImageUrl(bestImg.first),
                                fileExtension = extForImageUrl(bestImg.first),
                                videoUrl = bestImg.first,
                                isImage = true,
                                badgeText = "Story",
                                requestHeaders = headers
                            )
                        )
                    }
                }

                if (videoOptions.isEmpty() && imageOptions.isEmpty()) {
                    throw IllegalStateException("ไม่พบสื่อใน Stories ของ @$username")
                }

                ExtractedMedia(
                    sourceUrl = sourceUrl,
                    platform = MediaPlatform.INSTAGRAM,
                    title = "Instagram Stories • @$username",
                    author = "@$username",
                    thumbnailUrl = thumbUrl,
                    videoQualities = videoOptions,
                    audioQualities = emptyList(),
                    imageQualities = imageOptions
                )
            }
        }
    }

    private fun shortcodeToMediaId(shortcode: String): String {
        val trimmed = if (shortcode.length > 28) shortcode.dropLast(28) else shortcode
        var acc = BigInteger.ZERO
        val base = BigInteger.valueOf(64L)
        for (ch in trimmed) {
            val idx = shortcodeAlphabet.indexOf(ch)
            if (idx < 0) continue
            acc = acc.multiply(base).add(BigInteger.valueOf(idx.toLong()))
        }
        return acc.toString()
    }

    private fun extractFromPolarisGraphQl(sourceUrl: String, shortcode: String): ExtractedMedia? {
        val mediaId = shortcodeToMediaId(shortcode)
        if (mediaId == "0") return null

        val cookieJar = LinkedHashMap<String, String>()
        fun absorbCookies(setCookies: List<String>) {
            for (header in setCookies) {
                val pair = header.substringBefore(';').trim()
                val eq = pair.indexOf('=')
                if (eq > 0) {
                    val name = pair.substring(0, eq).trim()
                    val value = pair.substring(eq + 1).trim()
                    if (value.isNotEmpty()) {
                        cookieJar[name] = value
                    }
                }
            }
        }
        fun cookieHeader(): String = cookieJar.entries.joinToString("; ") { "${it.key}=${it.value}" }

        // Step 1: Fetch Instagram homepage to obtain LSD token and initial cookies
        var lsdToken = ""
        val homeReq = Request.Builder()
            .url("https://www.instagram.com/")
            .header("User-Agent", desktopUa)
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .header("Accept-Language", "en-US,en;q=0.9")
            .build()

        client.newCall(homeReq).execute().use { resp ->
            absorbCookies(resp.headers("Set-Cookie"))
            val html = resp.body?.string().orEmpty()
            lsdToken = Regex("""\["LSD",\[\],\{"token":"([^"]+)"""")
                .find(html)?.groupValues?.getOrNull(1)
                ?: Regex("""<script[^>]*\bid="__eqmc"[^>]*>.*?"l":"([^"]+)"""")
                    .find(html)?.groupValues?.getOrNull(1)
                ?: ""
        }

        // Step 2: Request get_ruling_for_content to obtain a valid csrftoken cookie
        val cfg = RemoteExtractorConfig.current
        val rulingReqBuilder = Request.Builder()
            .url("https://www.instagram.com/api/v1/web/get_ruling_for_content/?content_type=MEDIA&target_id=$mediaId")
            .header("User-Agent", desktopUa)
            .header("Accept", "*/*")
            .header("Accept-Language", "en-US,en;q=0.9")
            .header("X-IG-App-ID", cfg.igAppId)
            .header("X-ASBD-ID", cfg.igAsbdId)
            .header("X-IG-WWW-Claim", "0")
            .header("Origin", "https://www.instagram.com")
            .header("Referer", "https://www.instagram.com/p/$shortcode/")
            .header("Sec-Fetch-Site", "same-origin")
            .header("Sec-Fetch-Mode", "cors")
            .header("Sec-Fetch-Dest", "empty")
        cookieHeader().takeIf { it.isNotBlank() }?.let { rulingReqBuilder.header("Cookie", it) }

        client.newCall(rulingReqBuilder.build()).execute().use { resp ->
            absorbCookies(resp.headers("Set-Cookie"))
            resp.body?.string() // drain
        }

        val csrfToken = cookieJar["csrftoken"].orEmpty()

        // Step 3: POST PolarisLoggedOutDesktopWWWPostRootContentQuery GraphQL
        val formBody = FormBody.Builder()
            .add("lsd", lsdToken)
            .add("fb_api_caller_class", "RelayModern")
            .add("fb_api_req_friendly_name", cfg.igPolarisFriendlyName)
            .add("server_timestamps", "true")
            .add("variables", """{"media_id":"$mediaId"}""")
            .add("doc_id", cfg.igPolarisDocId)
            .build()

        val gqlReqBuilder = Request.Builder()
            .url("https://www.instagram.com/api/graphql")
            .post(formBody)
            .header("User-Agent", desktopUa)
            .header("Accept", "*/*")
            .header("Accept-Language", "en-US,en;q=0.9")
            .header("X-IG-App-ID", cfg.igAppId)
            .header("X-ASBD-ID", cfg.igAsbdId)
            .header("X-IG-WWW-Claim", "0")
            .header("X-FB-Friendly-Name", cfg.igPolarisFriendlyName)
            .header("X-FB-LSD", lsdToken)
            .header("X-Requested-With", "XMLHttpRequest")
            .header("Origin", "https://www.instagram.com")
            .header("Referer", "https://www.instagram.com/p/$shortcode/")
            .header("Sec-Fetch-Site", "same-origin")
            .header("Sec-Fetch-Mode", "cors")
            .header("Sec-Fetch-Dest", "empty")
        if (csrfToken.isNotBlank()) {
            gqlReqBuilder.header("X-CSRFToken", csrfToken)
        }
        cookieHeader().takeIf { it.isNotBlank() }?.let { gqlReqBuilder.header("Cookie", it) }

        client.newCall(gqlReqBuilder.build()).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val raw = resp.body?.string()?.trim() ?: return null
            if (!raw.startsWith("{")) return null
            val root = JSONObject(raw)
            val polarisMedia = root.optJSONObject("data")?.optJSONObject("xig_polaris_media")
                ?: return null
            val productInfo = polarisMedia.optJSONObject("if_not_gated_logged_out")
                ?: polarisMedia
            return parsePolarisMediaJson(sourceUrl, productInfo)
        }
    }

    private fun parsePolarisMediaJson(sourceUrl: String, media: JSONObject): ExtractedMedia? {
        val userObj = media.optJSONObject("user")
        val author = userObj?.optString("full_name")?.ifBlank {
            userObj.optString("username")
        } ?: "Instagram"

        val caption = media.optJSONObject("caption")?.optString("text")
            ?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: "Instagram Post"

        val duration = media.optDouble("video_duration", 0.0).toLong()
        val origWidth = media.optInt("original_width", 0)
        val origHeight = media.optInt("original_height", 0)
        val headers = mapOf(
            "User-Agent" to desktopUa,
            "Referer" to "https://www.instagram.com/"
        )

        val videoQualities = mutableListOf<QualityOption>()
        val imageQualities = mutableListOf<QualityOption>()
        val seenVideoUrls = mutableSetOf<String>()
        val seenImageUrls = mutableSetOf<String>()

        var thumbUrl: String? = null

        val carousel = media.optJSONArray("carousel_media")
        if (carousel != null && carousel.length() > 0) {
            var videoIndex = 0
            var imageIndex = 0
            for (i in 0 until carousel.length()) {
                val item = carousel.optJSONObject(i) ?: continue
                val itemW = item.optInt("original_width", origWidth)
                val itemH = item.optInt("original_height", origHeight)

                val itemBestImg = pickBestImageCandidate(item.optJSONObject("image_versions2")?.optJSONArray("candidates"))
                if (thumbUrl == null && itemBestImg != null) {
                    thumbUrl = itemBestImg.first
                }

                val itemVideos = item.optJSONArray("video_versions")
                val hasVideo = itemVideos != null && itemVideos.length() > 0
                if (hasVideo) {
                    val bestVideo = pickBestVideoVersion(itemVideos, itemW, itemH)
                    if (bestVideo != null && seenVideoUrls.add(bestVideo.first)) {
                        videoIndex++
                        val tier = resolutionTier(bestVideo.second, bestVideo.third)
                        videoQualities.add(
                            QualityOption(
                                id = "ig_car_vid_${i}_$tier",
                                label = "คลิปที่ $videoIndex (${tier}p MP4)",
                                resolutionHeight = tier,
                                mimeType = "video/mp4",
                                fileExtension = "mp4",
                                fileSizeBytes = probeContentLength(bestVideo.first, headers),
                                videoUrl = bestVideo.first,
                                badgeText = "พร้อมเล่นทันที",
                                requestHeaders = headers
                            )
                        )
                    }
                } else if (itemBestImg != null && seenImageUrls.add(itemBestImg.first)) {
                    imageIndex++
                    val (imgUrl, imgW, imgH) = itemBestImg
                    val dimsLabel = if (imgW > 0 && imgH > 0) "${imgW}×${imgH}" else "ต้นฉบับ"
                    imageQualities.add(
                        QualityOption(
                            id = "ig_car_img_$i",
                            label = "รูปที่ $imageIndex ($dimsLabel)",
                            resolutionHeight = maxOf(imgH, imgW, 1080),
                            mimeType = mimeTypeForImageUrl(imgUrl),
                            fileExtension = extForImageUrl(imgUrl),
                            fileSizeBytes = null,
                            videoUrl = imgUrl,
                            isImage = true,
                            badgeText = "ภาพต้นฉบับ",
                            requestHeaders = headers
                        )
                    )
                }
            }
            // If carousel had only videos, still expose cover thumbnails as optional images
            if (imageQualities.isEmpty()) {
                for (i in 0 until carousel.length()) {
                    val item = carousel.optJSONObject(i) ?: continue
                    val itemBestImg = pickBestImageCandidate(item.optJSONObject("image_versions2")?.optJSONArray("candidates"))
                    if (itemBestImg != null && seenImageUrls.add(itemBestImg.first)) {
                        val (imgUrl, imgW, imgH) = itemBestImg
                        val dimsLabel = if (imgW > 0 && imgH > 0) "${imgW}×${imgH}" else "ต้นฉบับ"
                        imageQualities.add(
                            QualityOption(
                                id = "ig_car_cov_$i",
                                label = "ภาพปกคลิปที่ ${i + 1} ($dimsLabel)",
                                resolutionHeight = maxOf(imgH, imgW, 720),
                                mimeType = mimeTypeForImageUrl(imgUrl),
                                fileExtension = extForImageUrl(imgUrl),
                                videoUrl = imgUrl,
                                isImage = true,
                                badgeText = "ภาพปก",
                                requestHeaders = headers
                            )
                        )
                    }
                }
            }
        } else {
            // Single Video / Reel or Single Photo
            val versions = media.optJSONArray("video_versions")
            if (versions != null && versions.length() > 0) {
                val parsedVersions = mutableListOf<Triple<String, Int, Int>>()
                for (i in 0 until versions.length()) {
                    val v = versions.optJSONObject(i) ?: continue
                    val url = v.optString("url")
                    if (url.startsWith("http") && seenVideoUrls.add(url)) {
                        val w = v.optInt("width", 0).takeIf { it > 0 } ?: origWidth.takeIf { it > 0 } ?: 720
                        val h = v.optInt("height", 0).takeIf { it > 0 } ?: origHeight.takeIf { it > 0 } ?: 1280
                        parsedVersions.add(Triple(url, w, h))
                    }
                }
                parsedVersions.forEachIndexed { idx, (url, w, h) ->
                    val tier = resolutionTier(w, h)
                    val label = if (idx == 0) {
                        when {
                            tier >= 1080 -> "1080p Full HD (ต้นฉบับ)"
                            tier >= 720 -> "720p HD (ต้นฉบับ)"
                            else -> "${tier}p (ต้นฉบับ)"
                        }
                    } else {
                        "สตรีมสำรอง #${idx + 1} (${tier}p)"
                    }
                    videoQualities.add(
                        QualityOption(
                            id = "ig_pol_vid_${tier}_$idx",
                            label = label,
                            resolutionHeight = tier,
                            mimeType = "video/mp4",
                            fileExtension = "mp4",
                            fileSizeBytes = if (idx == 0) probeContentLength(url, headers) else null,
                            videoUrl = url,
                            badgeText = if (idx == 0) "คุณภาพสูงสุด" else "พร้อมเล่นทันที",
                            requestHeaders = headers
                        )
                    )
                }
            }

            val bestImg = pickBestImageCandidate(media.optJSONObject("image_versions2")?.optJSONArray("candidates"))
            if (bestImg != null && seenImageUrls.add(bestImg.first)) {
                val (imgUrl, imgW, imgH) = bestImg
                thumbUrl = imgUrl
                val dimsLabel = if (imgW > 0 && imgH > 0) "${imgW}×${imgH}" else "ต้นฉบับ"
                val isVideoPost = videoQualities.isNotEmpty()
                imageQualities.add(
                    QualityOption(
                        id = "ig_pol_img_0",
                        label = if (isVideoPost) "ภาพปก ($dimsLabel)" else "รูปภาพต้นฉบับ ($dimsLabel)",
                        resolutionHeight = maxOf(imgH, imgW, 1080),
                        mimeType = mimeTypeForImageUrl(imgUrl),
                        fileExtension = extForImageUrl(imgUrl),
                        fileSizeBytes = if (!isVideoPost) probeContentLength(imgUrl, headers) else null,
                        videoUrl = imgUrl,
                        isImage = true,
                        badgeText = if (isVideoPost) "ภาพปก" else "ภาพต้นฉบับ",
                        requestHeaders = headers
                    )
                )
            }
        }

        if (thumbUrl == null) {
            thumbUrl = media.optString("display_uri").takeIf { it.startsWith("http") }
                ?: imageQualities.firstOrNull()?.videoUrl
        }

        if (videoQualities.isEmpty() && imageQualities.isEmpty()) return null

        return ExtractedMedia(
            sourceUrl = sourceUrl,
            platform = MediaPlatform.INSTAGRAM,
            title = caption,
            author = author,
            durationSeconds = duration,
            thumbnailUrl = thumbUrl,
            videoQualities = videoQualities,
            audioQualities = emptyList(),
            imageQualities = imageQualities
        )
    }

    private fun pickBestVideoVersion(versions: JSONArray, fallbackW: Int, fallbackH: Int): Triple<String, Int, Int>? {
        var best: Triple<String, Int, Int>? = null
        var bestScore = -1
        for (i in 0 until versions.length()) {
            val v = versions.optJSONObject(i) ?: continue
            val url = v.optString("url")
            if (!url.startsWith("http")) continue
            val w = v.optInt("width", 0).takeIf { it > 0 } ?: fallbackW.takeIf { it > 0 } ?: 720
            val h = v.optInt("height", 0).takeIf { it > 0 } ?: fallbackH.takeIf { it > 0 } ?: 1280
            val score = w * h
            if (best == null || score > bestScore) {
                best = Triple(url, w, h)
                bestScore = score
            }
        }
        return best
    }

    private fun pickBestImageCandidate(candidates: JSONArray?): Triple<String, Int, Int>? {
        if (candidates == null || candidates.length() == 0) return null
        var best: Triple<String, Int, Int>? = null
        var bestArea = -1
        for (i in 0 until candidates.length()) {
            val c = candidates.optJSONObject(i) ?: continue
            val url = c.optString("url")
            if (!url.startsWith("http")) continue
            val w = c.optInt("width", 0)
            val h = c.optInt("height", 0)
            val area = w * h
            if (best == null || area > bestArea) {
                best = Triple(url, w, h)
                bestArea = area
            }
        }
        return best
    }

    private fun resolutionTier(w: Int, h: Int): Int {
        val shortEdge = minOf(w, h)
        return when {
            shortEdge >= 1000 -> 1080
            shortEdge >= 700 -> 720
            shortEdge >= 480 -> 480
            else -> 360
        }
    }

    private fun mimeTypeForImageUrl(url: String): String {
        val lower = url.substringBefore('?').lowercase()
        return when {
            lower.endsWith(".webp") -> "image/webp"
            lower.endsWith(".png") -> "image/png"
            else -> "image/jpeg"
        }
    }

    private fun extForImageUrl(url: String): String {
        val lower = url.substringBefore('?').lowercase()
        return when {
            lower.endsWith(".webp") -> "webp"
            lower.endsWith(".png") -> "png"
            else -> "jpg"
        }
    }

    private fun extractFromGraphQl(sourceUrl: String, shortcode: String): ExtractedMedia? {
        val variables = URLEncoder.encode("""{"shortcode":"$shortcode"}""", "UTF-8")
        val url = "https://www.instagram.com/api/graphql?variables=$variables&doc_id=10015901848480474&lsd=AVqbxe3J_YA"

        val request = Request.Builder()
            .url(url)
            .post(FormBody.Builder().build())
            .header("User-Agent", desktopUa)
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
            val raw = response.body?.string()?.trim() ?: return null
            if (!raw.startsWith("{")) return null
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

            // Fallback: look for video_url or display_url / og:image inside embed HTML
            val videoUrlRegex = Regex(""""video_url"\s*:\s*"([^"]+)"""")
            val rawVideoUrl = videoUrlRegex.find(html)?.groupValues?.getOrNull(1)
                ?.let { unescapeJsonUrl(it) }
                ?: extractMetaContent(html, "og:video")

            val thumbUrl = Regex(""""display_url"\s*:\s*"([^"]+)"""").find(html)?.groupValues?.getOrNull(1)
                ?.let { unescapeJsonUrl(it) }
                ?: extractMetaContent(html, "og:image")

            if (rawVideoUrl == null && thumbUrl == null) return null

            val title = extractMetaContent(html, "og:title")
                ?.takeIf { it.isNotBlank() }
                ?: "Instagram Post"

            val headers = mapOf("User-Agent" to mobileUa)
            val videoQualities = if (rawVideoUrl != null) {
                listOf(
                    QualityOption(
                        id = "ig_embed_hd",
                        label = "HD ต้นฉบับ (MP4)",
                        resolutionHeight = 1080,
                        mimeType = "video/mp4",
                        fileExtension = "mp4",
                        fileSizeBytes = probeContentLength(rawVideoUrl, headers),
                        videoUrl = rawVideoUrl,
                        badgeText = "พร้อมเล่นทันที",
                        requestHeaders = headers
                    )
                )
            } else {
                emptyList()
            }

            val imageQualities = if (thumbUrl != null && thumbUrl.startsWith("http")) {
                listOf(
                    QualityOption(
                        id = "ig_embed_img",
                        label = if (videoQualities.isEmpty()) "รูปภาพต้นฉบับ" else "ภาพปก",
                        resolutionHeight = 1080,
                        mimeType = mimeTypeForImageUrl(thumbUrl),
                        fileExtension = extForImageUrl(thumbUrl),
                        videoUrl = thumbUrl,
                        isImage = true,
                        badgeText = if (videoQualities.isEmpty()) "ภาพต้นฉบับ" else "ภาพปก",
                        requestHeaders = headers
                    )
                )
            } else {
                emptyList()
            }

            return ExtractedMedia(
                sourceUrl = sourceUrl,
                platform = MediaPlatform.INSTAGRAM,
                title = title,
                author = "Instagram",
                durationSeconds = 0L,
                thumbnailUrl = thumbUrl,
                videoQualities = videoQualities,
                audioQualities = emptyList(),
                imageQualities = imageQualities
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
            ?: "Instagram Post"

        val thumb = media.optString("display_url").ifBlank {
            media.optString("thumbnail_src")
        }.takeIf { it.isNotBlank() }

        val duration = media.optDouble("video_duration", 0.0).toLong()
        val headers = mapOf("User-Agent" to desktopUa)
        val qualities = mutableListOf<QualityOption>()
        val imageQualities = mutableListOf<QualityOption>()
        val seenUrls = mutableSetOf<String>()
        val seenImgUrls = mutableSetOf<String>()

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
                val tier = resolutionTier(w, h)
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
            val tier = resolutionTier(w, h)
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

        // Sidecar carousel (videos + images)
        val sidecar = media.optJSONObject("edge_sidecar_to_children")?.optJSONArray("edges")
        if (sidecar != null && sidecar.length() > 0) {
            var vidIdx = 0
            var imgIdx = 0
            for (i in 0 until sidecar.length()) {
                val node = sidecar.optJSONObject(i)?.optJSONObject("node") ?: continue
                val vUrl = node.optString("video_url")
                if (vUrl.startsWith("http") && seenUrls.add(vUrl)) {
                    vidIdx++
                    qualities.add(
                        QualityOption(
                            id = "ig_slide_v_$i",
                            label = "คลิปที่ $vidIdx (HD MP4)",
                            resolutionHeight = 720,
                            mimeType = "video/mp4",
                            fileExtension = "mp4",
                            fileSizeBytes = probeContentLength(vUrl, headers),
                            videoUrl = vUrl,
                            badgeText = "พร้อมเล่นทันที",
                            requestHeaders = headers
                        )
                    )
                } else {
                    val imgUrl = node.optString("display_url")
                    if (imgUrl.startsWith("http") && seenImgUrls.add(imgUrl)) {
                        imgIdx++
                        val dims = node.optJSONObject("dimensions")
                        val w = dims?.optInt("width", 0) ?: 0
                        val h = dims?.optInt("height", 0) ?: 0
                        val dimsLabel = if (w > 0 && h > 0) "${w}×${h}" else "ต้นฉบับ"
                        imageQualities.add(
                            QualityOption(
                                id = "ig_slide_img_$i",
                                label = "รูปที่ $imgIdx ($dimsLabel)",
                                resolutionHeight = maxOf(w, h, 1080),
                                mimeType = mimeTypeForImageUrl(imgUrl),
                                fileExtension = extForImageUrl(imgUrl),
                                videoUrl = imgUrl,
                                isImage = true,
                                badgeText = "ภาพต้นฉบับ",
                                requestHeaders = headers
                            )
                        )
                    }
                }
            }
        } else if (!thumb.isNullOrBlank() && thumb.startsWith("http") && seenImgUrls.add(thumb)) {
            val dims = media.optJSONObject("dimensions")
            val w = dims?.optInt("width", 0) ?: 0
            val h = dims?.optInt("height", 0) ?: 0
            val dimsLabel = if (w > 0 && h > 0) "${w}×${h}" else "ต้นฉบับ"
            imageQualities.add(
                QualityOption(
                    id = "ig_single_img",
                    label = if (qualities.isEmpty()) "รูปภาพต้นฉบับ ($dimsLabel)" else "ภาพปก ($dimsLabel)",
                    resolutionHeight = maxOf(w, h, 1080),
                    mimeType = mimeTypeForImageUrl(thumb),
                    fileExtension = extForImageUrl(thumb),
                    videoUrl = thumb,
                    isImage = true,
                    badgeText = if (qualities.isEmpty()) "ภาพต้นฉบับ" else "ภาพปก",
                    requestHeaders = headers
                )
            )
        }

        if (qualities.isEmpty() && imageQualities.isEmpty()) return null

        return ExtractedMedia(
            sourceUrl = sourceUrl,
            platform = MediaPlatform.INSTAGRAM,
            title = caption,
            author = author,
            durationSeconds = duration,
            thumbnailUrl = thumb,
            videoQualities = qualities.sortedByDescending { it.resolutionHeight },
            audioQualities = emptyList(),
            imageQualities = imageQualities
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

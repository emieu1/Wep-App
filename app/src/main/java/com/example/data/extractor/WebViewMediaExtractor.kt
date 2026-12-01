package com.example.data.extractor

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.example.model.ExtractedMedia
import com.example.model.MediaPlatform
import com.example.model.QualityOption
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

class WebViewMediaExtractor(private val context: Context) {

    private val mobileUa =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/133.0.0.0 Mobile Safari/537.36"

    @SuppressLint("SetJavaScriptEnabled")
    suspend fun extractInstagram(sourceUrl: String, shortcode: String): ExtractedMedia? {
        val targetUrls = listOf(
            "https://www.instagram.com/p/$shortcode/embed/captioned/",
            "https://www.instagram.com/reel/$shortcode/embed/captioned/",
            "https://www.instagram.com/p/$shortcode/"
        )

        for (targetUrl in targetUrls) {
            val result = runWebViewSession(timeoutMs = 14_000L) { webView, state ->
                webView.settings.userAgentString = mobileUa
                webView.webViewClient = object : WebViewClient() {
                    override fun shouldInterceptRequest(
                        view: WebView?,
                        request: WebResourceRequest?
                    ): WebResourceResponse? {
                        val reqUrl = request?.url?.toString() ?: return null
                        if (isInstagramVideoUrl(reqUrl)) {
                            state.capturedVideoUrls.add(reqUrl)
                        }
                        return super.shouldInterceptRequest(view, request)
                    }
                }
                webView.loadUrl(targetUrl)

                // Poll DOM for <video> src, <img> photos, and metadata
                for (attempt in 0 until 18) {
                    delay(600L)
                    val jsResult = evalJs(
                        webView,
                        """
                        (function() {
                            var vids = Array.from(document.querySelectorAll('video'))
                                .map(v => v.currentSrc || v.src || (v.querySelector('source') && v.querySelector('source').src) || '')
                                .filter(u => u && u.startsWith('http'));
                            var imgs = Array.from(document.querySelectorAll('img'))
                                .map(im => im.src || '')
                                .filter(u => u && u.startsWith('http') && (u.indexOf('cdninstagram.com') !== -1 || u.indexOf('fbcdn.net') !== -1) && u.indexOf('s150x150') === -1 && u.indexOf('profile_pic') === -1);
                            var titleEl = document.querySelector('meta[property="og:title"]');
                            var imgEl = document.querySelector('meta[property="og:image"]');
                            return JSON.stringify({
                                videos: vids,
                                images: imgs,
                                title: titleEl ? titleEl.content : (document.title || 'Instagram Post'),
                                thumb: imgEl ? (imgEl.content || '') : (imgs[0] || '')
                            });
                        })();
                        """.trimIndent()
                    )
                    if (jsResult != null) {
                        val obj = runCatching { JSONObject(jsResult) }.getOrNull()
                        val vids = obj?.optJSONArray("videos")
                        if (vids != null) {
                            for (i in 0 until vids.length()) {
                                val v = vids.optString(i)
                                if (v.startsWith("http")) state.capturedVideoUrls.add(v)
                            }
                        }
                        val imgs = obj?.optJSONArray("images")
                        if (imgs != null) {
                            for (i in 0 until imgs.length()) {
                                val im = imgs.optString(i)
                                if (im.startsWith("http")) state.capturedImageUrls.add(im)
                            }
                        }
                        val t = obj?.optString("title").orEmpty()
                        if (t.isNotBlank() && t != "Instagram") state.title = t
                        val th = obj?.optString("thumb").orEmpty()
                        if (th.startsWith("http")) state.thumb = th
                    }

                    if (state.capturedVideoUrls.isNotEmpty()) {
                        break
                    }
                    if (attempt >= 8 && state.capturedImageUrls.isNotEmpty()) {
                        break
                    }
                }
            }

            val videoUrls = result.capturedVideoUrls.distinct()
            val imageUrls = result.capturedImageUrls.distinct()
            if (videoUrls.isNotEmpty() || imageUrls.isNotEmpty()) {
                val cookies = runCatching { CookieManager.getInstance().getCookie(targetUrl) }.getOrNull()
                val headers = buildMap {
                    put("User-Agent", mobileUa)
                    put("Referer", "https://www.instagram.com/")
                    if (!cookies.isNullOrBlank()) put("Cookie", cookies)
                }
                val videoOptions = videoUrls.mapIndexed { idx, vUrl ->
                    QualityOption(
                        id = "ig_wv_$idx",
                        label = if (idx == 0) "HD ต้นฉบับ (MP4)" else "สตรีมสำรอง #${idx + 1} (MP4)",
                        resolutionHeight = if (idx == 0) 1080 else 720,
                        mimeType = "video/mp4",
                        fileExtension = "mp4",
                        videoUrl = vUrl,
                        badgeText = "พร้อมเล่นทันที",
                        requestHeaders = headers
                    )
                }
                val imageOptions = imageUrls.mapIndexed { idx, imgUrl ->
                    val isWebp = imgUrl.substringBefore('?').lowercase().endsWith(".webp")
                    QualityOption(
                        id = "ig_wv_img_$idx",
                        label = if (imageUrls.size == 1) "รูปภาพต้นฉบับ" else "รูปที่ ${idx + 1} (ต้นฉบับ)",
                        resolutionHeight = 1080,
                        mimeType = if (isWebp) "image/webp" else "image/jpeg",
                        fileExtension = if (isWebp) "webp" else "jpg",
                        videoUrl = imgUrl,
                        isImage = true,
                        badgeText = "ภาพต้นฉบับ",
                        requestHeaders = headers
                    )
                }
                return ExtractedMedia(
                    sourceUrl = sourceUrl,
                    platform = MediaPlatform.INSTAGRAM,
                    title = result.title?.takeIf { it.isNotBlank() } ?: "Instagram Post",
                    author = "Instagram",
                    thumbnailUrl = result.thumb ?: imageUrls.firstOrNull(),
                    videoQualities = videoOptions,
                    audioQualities = emptyList(),
                    imageQualities = imageOptions
                )
            }
        }
        return null
    }

    @SuppressLint("SetJavaScriptEnabled")
    suspend fun extractFacebook(sourceUrl: String, resolvedUrl: String): ExtractedMedia? {
        val result = runWebViewSession(timeoutMs = 15_000L) { webView, state ->
            webView.settings.userAgentString = mobileUa
            webView.webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(
                    view: WebView?,
                    request: WebResourceRequest?
                ): WebResourceResponse? {
                    val reqUrl = request?.url?.toString() ?: return null
                    val lower = reqUrl.lowercase()
                    if (lower.contains("fbcdn.net") && (lower.contains(".mp4") || lower.contains("video"))) {
                        state.capturedVideoUrls.add(reqUrl)
                    }
                    return super.shouldInterceptRequest(view, request)
                }
            }
            webView.loadUrl(resolvedUrl)

            for (attempt in 0 until 20) {
                delay(600L)
                val jsResult = evalJs(
                    webView,
                    """
                    (function() {
                        var vids = Array.from(document.querySelectorAll('video'))
                            .map(v => v.currentSrc || v.src || '')
                            .filter(u => u && u.startsWith('http'));
                        var imgs = Array.from(document.querySelectorAll('img'))
                            .map(im => im.src || '')
                            .filter(u => u && u.startsWith('http') && u.indexOf('fbcdn.net') !== -1 && u.indexOf('rsrc.php') === -1);
                        var titleEl = document.querySelector('meta[property="og:title"]');
                        var imgEl = document.querySelector('meta[property="og:image"]');
                        return JSON.stringify({
                            videos: vids,
                            images: imgs,
                            title: titleEl ? titleEl.content : (document.title || 'Facebook Video'),
                            thumb: imgEl ? imgEl.content : (imgs[0] || '')
                        });
                    })();
                    """.trimIndent()
                )
                if (jsResult != null) {
                    val obj = runCatching { JSONObject(jsResult) }.getOrNull()
                    val vids = obj?.optJSONArray("videos")
                    if (vids != null) {
                        for (i in 0 until vids.length()) {
                            val v = vids.optString(i)
                            if (v.startsWith("http")) state.capturedVideoUrls.add(v)
                        }
                    }
                    val imgs = obj?.optJSONArray("images")
                    if (imgs != null) {
                        for (i in 0 until imgs.length()) {
                            val im = imgs.optString(i)
                            if (im.startsWith("http")) state.capturedImageUrls.add(im)
                        }
                    }
                    val t = obj?.optString("title").orEmpty()
                    if (t.isNotBlank() && !t.equals("Facebook", true)) state.title = t
                    val th = obj?.optString("thumb").orEmpty()
                    if (th.startsWith("http")) state.thumb = th
                }
                if (state.capturedVideoUrls.isNotEmpty()) break
                if (attempt >= 10 && state.capturedImageUrls.isNotEmpty()) break
            }
        }

        val videoUrls = result.capturedVideoUrls.distinct()
        val imageUrls = result.capturedImageUrls.distinct().take(10)
        if (videoUrls.isEmpty() && imageUrls.isEmpty()) return null

        val cookies = runCatching { CookieManager.getInstance().getCookie(resolvedUrl) }.getOrNull()
        val headers = buildMap {
            put("User-Agent", mobileUa)
            put("Referer", "https://www.facebook.com/")
            if (!cookies.isNullOrBlank()) put("Cookie", cookies)
        }
        val videoOptions = videoUrls.mapIndexed { idx, vUrl ->
            QualityOption(
                id = "fb_wv_$idx",
                label = if (idx == 0) "HD ต้นฉบับ (MP4)" else "สตรีมสำรอง #${idx + 1}",
                resolutionHeight = if (idx == 0) 720 else 480,
                mimeType = "video/mp4",
                fileExtension = "mp4",
                videoUrl = vUrl,
                badgeText = "พร้อมเล่นทันที",
                requestHeaders = headers
            )
        }
        val imageOptions = imageUrls.mapIndexed { idx, imgUrl ->
            QualityOption(
                id = "fb_wv_img_$idx",
                label = if (imageUrls.size == 1) "รูปภาพต้นฉบับ" else "รูปที่ ${idx + 1}",
                resolutionHeight = 1080,
                mimeType = "image/jpeg",
                fileExtension = "jpg",
                videoUrl = imgUrl,
                isImage = true,
                badgeText = "ภาพต้นฉบับ",
                requestHeaders = headers
            )
        }
        return ExtractedMedia(
            sourceUrl = sourceUrl,
            platform = MediaPlatform.FACEBOOK,
            title = result.title?.takeIf { it.isNotBlank() } ?: "Facebook Video",
            author = "Facebook",
            thumbnailUrl = result.thumb ?: imageUrls.firstOrNull(),
            videoQualities = videoOptions,
            audioQualities = emptyList(),
            imageQualities = imageOptions
        )
    }

    @SuppressLint("SetJavaScriptEnabled")
    suspend fun extractTikTok(sourceUrl: String, resolvedUrl: String): ExtractedMedia? {
        val result = runWebViewSession(timeoutMs = 15_000L) { webView, state ->
            webView.settings.userAgentString = mobileUa
            webView.webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(
                    view: WebView?,
                    request: WebResourceRequest?
                ): WebResourceResponse? {
                    val reqUrl = request?.url?.toString() ?: return null
                    if (isTikTokVideoUrl(reqUrl)) {
                        state.capturedVideoUrls.add(reqUrl)
                    }
                    return super.shouldInterceptRequest(view, request)
                }
            }
            webView.loadUrl(resolvedUrl)

            for (attempt in 0 until 22) {
                delay(600L)
                val jsResult = evalJs(
                    webView,
                    """
                    (function() {
                        var el = document.getElementById('__UNIVERSAL_DATA_FOR_REHYDRATION__');
                        var vids = Array.from(document.querySelectorAll('video'))
                            .map(v => v.currentSrc || v.src || '')
                            .filter(u => u && u.startsWith('http'));
                        return JSON.stringify({
                            rehydration: el ? el.textContent : null,
                            videos: vids,
                            title: document.title || 'TikTok Video'
                        });
                    })();
                    """.trimIndent()
                )
                if (jsResult != null) {
                    val obj = runCatching { JSONObject(jsResult) }.getOrNull()
                    val rehydration = obj?.optString("rehydration").orEmpty()
                    if (rehydration.startsWith("{")) {
                        state.extraJson = rehydration
                        break
                    }
                    val vids = obj?.optJSONArray("videos")
                    if (vids != null) {
                        for (i in 0 until vids.length()) {
                            val v = vids.optString(i)
                            if (v.startsWith("http")) state.capturedVideoUrls.add(v)
                        }
                    }
                    val t = obj?.optString("title").orEmpty()
                    if (t.isNotBlank()) state.title = t
                    if (state.capturedVideoUrls.isNotEmpty()) break
                }
            }
        }

        val cookies = runCatching { CookieManager.getInstance().getCookie(resolvedUrl) }.getOrNull()
        val headers = buildMap {
            put("User-Agent", mobileUa)
            put("Referer", "https://www.tiktok.com/")
            if (!cookies.isNullOrBlank()) put("Cookie", cookies)
        }

        // Prefer structured __UNIVERSAL_DATA_FOR_REHYDRATION__ if captured
        val rawJson = result.extraJson
        if (!rawJson.isNullOrBlank()) {
            val parsed = parseTikTokRehydrationJson(sourceUrl, rawJson, headers)
            if (parsed != null) return parsed
        }

        val videoUrls = result.capturedVideoUrls.distinct()
        if (videoUrls.isNotEmpty()) {
            val options = videoUrls.mapIndexed { idx, vUrl ->
                QualityOption(
                    id = "tt_wv_$idx",
                    label = if (idx == 0) "720p HD (MP4)" else "สตรีมสำรอง #${idx + 1}",
                    resolutionHeight = 720,
                    mimeType = "video/mp4",
                    fileExtension = "mp4",
                    videoUrl = vUrl,
                    badgeText = "ไร้ลายน้ำ",
                    requestHeaders = headers
                )
            }
            return ExtractedMedia(
                sourceUrl = sourceUrl,
                platform = MediaPlatform.TIKTOK,
                title = result.title?.takeIf { it.isNotBlank() } ?: "TikTok Video",
                author = "TikTok",
                videoQualities = options,
                audioQualities = emptyList()
            )
        }
        return null
    }

    @SuppressLint("SetJavaScriptEnabled")
    suspend fun extractYouTube(sourceUrl: String, videoId: String): ExtractedMedia? {
        val watchUrl = "https://m.youtube.com/watch?v=$videoId"
        val result = runWebViewSession(timeoutMs = 16_000L) { webView, state ->
            webView.settings.userAgentString = mobileUa
            webView.settings.mediaPlaybackRequiresUserGesture = false
            webView.webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(
                    view: WebView?,
                    request: WebResourceRequest?
                ): WebResourceResponse? {
                    val reqUrl = request?.url?.toString() ?: return null
                    if (reqUrl.contains("googlevideo.com/videoplayback") &&
                        !reqUrl.contains("ump=1") &&
                        !reqUrl.contains("sabr=1")
                    ) {
                        state.capturedVideoUrls.add(reqUrl)
                    }
                    return super.shouldInterceptRequest(view, request)
                }
            }
            webView.loadUrl(watchUrl)

            for (attempt in 0 until 22) {
                delay(650L)
                val jsResult = evalJs(
                    webView,
                    """
                    (function() {
                        try {
                            var pr = window.ytInitialPlayerResponse;
                            var vd = pr && pr.videoDetails ? pr.videoDetails : null;
                            var vidEls = Array.from(document.querySelectorAll('video'));
                            var vids = vidEls
                                .map(v => v.currentSrc || v.src || '')
                                .filter(u => u && u.startsWith('http'));
                            if (vids.length === 0) {
                                vidEls.forEach(v => { try { v.muted = true; v.play(); } catch(e) {} });
                                var playBtn = document.querySelector('.ytp-large-play-button, button[aria-label*="Play"], button[aria-label*="เล่น"], .player-controls-content');
                                if (playBtn) playBtn.click();
                            }
                            return JSON.stringify({
                                title: vd ? vd.title : (document.title || 'YouTube Video'),
                                author: vd ? vd.author : 'YouTube',
                                lengthSeconds: vd ? parseInt(vd.lengthSeconds || '0', 10) : 0,
                                videos: vids
                            });
                        } catch (e) {
                            return null;
                        }
                    })();
                    """.trimIndent()
                )
                if (jsResult != null) {
                    val obj = runCatching { JSONObject(jsResult) }.getOrNull()
                    if (obj != null) {
                        val t = obj.optString("title").replace(" - YouTube", "").trim()
                        if (t.isNotBlank()) state.title = t
                        val a = obj.optString("author").trim()
                        if (a.isNotBlank()) state.author = a
                        val len = obj.optLong("lengthSeconds", 0L)
                        if (len > 0) state.durationSeconds = len
                        val vids = obj.optJSONArray("videos")
                        if (vids != null) {
                            for (i in 0 until vids.length()) {
                                val v = vids.optString(i)
                                if (v.contains("googlevideo.com/videoplayback")) {
                                    state.capturedVideoUrls.add(v)
                                }
                            }
                        }
                    }
                }
                val hasVideo = state.capturedVideoUrls.any { isVideoPlaybackUrl(it) }
                val hasAudio = state.capturedVideoUrls.any { isAudioPlaybackUrl(it) }
                if (hasVideo && hasAudio) break
            }
        }

        val captured = result.capturedVideoUrls.distinct()
        if (captured.isEmpty()) return null

        val cookies = runCatching { CookieManager.getInstance().getCookie("https://m.youtube.com") }.getOrNull()
        val headers = buildMap {
            put("User-Agent", mobileUa)
            put("Referer", "https://m.youtube.com/")
            if (!cookies.isNullOrBlank()) put("Cookie", cookies)
        }

        val cleanedUrls = captured.map { stripRangeParam(it) }.distinct()
        val videoOnlyUrls = cleanedUrls.filter { isVideoPlaybackUrl(it) }
        val audioOnlyUrls = cleanedUrls.filter { isAudioPlaybackUrl(it) }
        val progressiveUrls = cleanedUrls.filter { isProgressivePlaybackUrl(it) }

        val videoOptions = mutableListOf<QualityOption>()
        progressiveUrls.forEachIndexed { idx, u ->
            videoOptions.add(
                QualityOption(
                    id = "yt_wv_prog_$idx",
                    label = "360p (พร้อมเล่นทันที)",
                    resolutionHeight = 360,
                    mimeType = "video/mp4",
                    fileExtension = "mp4",
                    videoUrl = u,
                    isAudioOnly = false,
                    requiresMuxing = false,
                    badgeText = "พร้อมเล่นทันที",
                    requestHeaders = headers
                )
            )
        }

        val bestAudio = audioOnlyUrls.firstOrNull { getMimeFromUrl(it).contains("audio/mp4") }
            ?: audioOnlyUrls.firstOrNull()

        if (bestAudio != null) {
            videoOnlyUrls.forEachIndexed { idx, vUrl ->
                val mime = getMimeFromUrl(vUrl)
                if (mime.contains("video/mp4")) {
                    val height = guessHeightFromItag(getItagFromUrl(vUrl))
                    videoOptions.add(
                        QualityOption(
                            id = "yt_wv_adapt_$idx",
                            label = if (height >= 1080) "1080p Full HD" else "${height}p HD",
                            resolutionHeight = height,
                            mimeType = "video/mp4",
                            fileExtension = "mp4",
                            videoUrl = vUrl,
                            audioUrl = bestAudio,
                            isAudioOnly = false,
                            requiresMuxing = true,
                            badgeText = "รวมภาพ+เสียงในเครื่อง",
                            requestHeaders = headers
                        )
                    )
                }
            }
        }

        val audioOptions = audioOnlyUrls.mapIndexed { idx, aUrl ->
            val isMp4 = getMimeFromUrl(aUrl).contains("audio/mp4")
            QualityOption(
                id = "yt_wv_audio_$idx",
                label = if (isMp4) "เสียงคุณภาพสูง (M4A)" else "เสียงมาตรฐาน (WEBM)",
                resolutionHeight = 0,
                mimeType = if (isMp4) "audio/mp4" else "audio/webm",
                fileExtension = if (isMp4) "m4a" else "webm",
                videoUrl = aUrl,
                isAudioOnly = true,
                requiresMuxing = false,
                badgeText = "ไฟล์เสียง",
                requestHeaders = headers
            )
        }

        if (videoOptions.isEmpty() && audioOptions.isEmpty()) return null

        return ExtractedMedia(
            sourceUrl = sourceUrl,
            platform = MediaPlatform.YOUTUBE,
            title = result.title?.takeIf { it.isNotBlank() } ?: "YouTube Video",
            author = result.author?.takeIf { it.isNotBlank() } ?: "YouTube",
            durationSeconds = result.durationSeconds,
            thumbnailUrl = "https://i.ytimg.com/vi/$videoId/hqdefault.jpg",
            videoQualities = videoOptions.sortedByDescending { it.resolutionHeight },
            audioQualities = audioOptions
        )
    }

    private class SessionState {
        val capturedVideoUrls = mutableListOf<String>()
        val capturedImageUrls = mutableListOf<String>()
        var title: String? = null
        var author: String? = null
        var thumb: String? = null
        var durationSeconds: Long = 0L
        var extraJson: String? = null
    }

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun runWebViewSession(
        timeoutMs: Long,
        block: suspend (WebView, SessionState) -> Unit
    ): SessionState = withContext(Dispatchers.Main) {
        val state = SessionState()
        val webView = WebView(context)
        try {
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true)
            webView.settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                databaseEnabled = true
                loadsImagesAutomatically = false
                mediaPlaybackRequiresUserGesture = false
                mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            }
            webView.webChromeClient = WebChromeClient()
            withTimeoutOrNull(timeoutMs) {
                block(webView, state)
            }
        } finally {
            runCatching {
                webView.stopLoading()
                webView.loadUrl("about:blank")
                webView.clearHistory()
                webView.destroy()
            }
        }
        state
    }

    private suspend fun evalJs(webView: WebView, script: String): String? {
        val deferred = CompletableDeferred<String?>()
        webView.evaluateJavascript(script) { value ->
            if (value == null || value == "null") {
                deferred.complete(null)
            } else {
                // evaluateJavascript returns a JSON-encoded string literal
                val unquoted = runCatching { JSONArray("[$value]").getString(0) }.getOrNull()
                deferred.complete(unquoted ?: value)
            }
        }
        return withTimeoutOrNull(1_500L) { deferred.await() }
    }

    private fun parseTikTokRehydrationJson(
        sourceUrl: String,
        jsonRaw: String,
        headers: Map<String, String>
    ): ExtractedMedia? {
        val root = runCatching { JSONObject(jsonRaw) }.getOrNull() ?: return null
        val defaultScope = root.optJSONObject("__DEFAULT_SCOPE__") ?: return null
        val videoDetail = defaultScope.optJSONObject("webapp.video-detail") ?: return null
        val itemStruct = videoDetail.optJSONObject("itemInfo")?.optJSONObject("itemStruct") ?: return null

        val desc = itemStruct.optString("desc").ifBlank { "TikTok Video" }
        val authorObj = itemStruct.optJSONObject("author")
        val author = authorObj?.optString("nickname")?.ifBlank {
            authorObj.optString("uniqueId")
        } ?: "TikTok Creator"
        val videoObj = itemStruct.optJSONObject("video")
        val duration = videoObj?.optLong("duration", 0L) ?: 0L
        var cover = videoObj?.optString("originCover")?.ifBlank { videoObj.optString("cover") }
            ?.takeIf { it.isNotBlank() }

        val imageOptions = mutableListOf<QualityOption>()
        val imagesArr = itemStruct.optJSONObject("imagePost")?.optJSONArray("images")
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
                val isWebp = imgUrl.substringBefore('?').lowercase().endsWith(".webp")
                imageOptions.add(
                    QualityOption(
                        id = "tt_wv_img_$i",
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
        val seen = mutableSetOf<Int>()
        val bitrateInfo = videoObj?.optJSONArray("bitrateInfo")
        if (bitrateInfo != null && imageOptions.isEmpty()) {
            for (i in 0 until bitrateInfo.length()) {
                val item = bitrateInfo.optJSONObject(i) ?: continue
                val playAddr = item.optJSONObject("PlayAddr") ?: continue
                val urlList = playAddr.optJSONArray("UrlList") ?: continue
                val streamUrl = (0 until urlList.length())
                    .mapNotNull { urlList.optString(it).takeIf { u -> u.startsWith("http") } }
                    .firstOrNull() ?: continue
                val w = playAddr.optInt("Width", 576)
                val h = playAddr.optInt("Height", 1024)
                val tier = when {
                    minOf(w, h) >= 1000 -> 1080
                    minOf(w, h) >= 700 -> 720
                    else -> 540
                }
                if (!seen.add(tier)) continue
                videoOptions.add(
                    QualityOption(
                        id = "tt_wv_tier_${tier}_$i",
                        label = when {
                            tier >= 1080 -> "1080p Full HD"
                            tier >= 720 -> "720p HD"
                            else -> "540p ประหยัดพื้นที่"
                        },
                        resolutionHeight = tier,
                        mimeType = "video/mp4",
                        fileExtension = "mp4",
                        videoUrl = streamUrl,
                        badgeText = "ไร้ลายน้ำ",
                        requestHeaders = headers
                    )
                )
            }
        }
        if (videoOptions.isEmpty() && imageOptions.isEmpty()) return null

        val audioOptions = mutableListOf<QualityOption>()
        val musicUrl = itemStruct.optJSONObject("music")?.optString("playUrl")
        if (!musicUrl.isNullOrBlank() && musicUrl.startsWith("http")) {
            audioOptions.add(
                QualityOption(
                    id = "tt_wv_music",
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
            sourceUrl = sourceUrl,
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

    private fun isInstagramVideoUrl(url: String): Boolean {
        val lower = url.lowercase()
        return (lower.contains("cdninstagram.com") || lower.contains("fbcdn.net")) &&
            lower.contains(".mp4")
    }

    private fun isTikTokVideoUrl(url: String): Boolean {
        val lower = url.lowercase()
        return (lower.contains("tiktokcdn") || lower.contains("v16") || lower.contains("tiktok.com")) &&
            (lower.contains("/video/") || lower.contains(".mp4") || lower.contains("mime_type=video_mp4"))
    }

    private fun stripRangeParam(url: String): String {
        return url.replace(Regex("""([?&])range=[^&]*"""), "$1")
            .replace("?&", "?")
            .trimEnd('?', '&')
    }

    private fun getMimeFromUrl(url: String): String {
        return runCatching { Uri.parse(url).getQueryParameter("mime").orEmpty().lowercase() }.getOrDefault("")
    }

    private fun getItagFromUrl(url: String): Int {
        return runCatching { Uri.parse(url).getQueryParameter("itag")?.toIntOrNull() ?: 0 }.getOrDefault(0)
    }

    private fun isProgressivePlaybackUrl(url: String): Boolean {
        val itag = getItagFromUrl(url)
        return itag == 18 || itag == 22
    }

    private fun isVideoPlaybackUrl(url: String): Boolean {
        return getMimeFromUrl(url).startsWith("video/") && !isProgressivePlaybackUrl(url)
    }

    private fun isAudioPlaybackUrl(url: String): Boolean {
        return getMimeFromUrl(url).startsWith("audio/")
    }

    private fun guessHeightFromItag(itag: Int): Int = when (itag) {
        137, 299 -> 1080
        136, 298 -> 720
        135 -> 480
        134 -> 360
        else -> 720
    }
}

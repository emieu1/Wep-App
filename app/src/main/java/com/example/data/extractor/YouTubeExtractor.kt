package com.example.data.extractor

import com.example.model.ExtractedMedia
import com.example.model.MediaPlatform
import com.example.model.QualityOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

class YouTubeExtractor(
    private val client: OkHttpClient,
    private val webViewExtractor: WebViewMediaExtractor? = null
) {

    private data class InnerTubeClientProfile(
        val name: String,
        val clientName: String,
        val clientVersion: String,
        val clientHeaderId: String,
        val userAgent: String,
        val extraClientFields: Map<String, Any> = emptyMap(),
        val thirdPartyEmbedUrl: String? = null
    )

    private val profiles = listOf(
        // 1. VISIONOS: Accepts full-file and mid-file Ranges without PO Token or JS runtime (yt-dlp 2026 default)
        InnerTubeClientProfile(
            name = "VISIONOS",
            clientName = "VISIONOS",
            clientVersion = "1.02",
            clientHeaderId = "101",
            userAgent = "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15",
            extraClientFields = mapOf(
                "deviceMake" to "Apple",
                "deviceModel" to "RealityDevice17,1",
                "osName" to "visionOS",
                "osVersion" to "26.5.23O471",
                "hl" to "th",
                "gl" to "TH"
            )
        ),
        // 2. IOS_PRODUCER: No PO Token required, serves clean H.264 + M4A streams ideal for MediaMuxer
        InnerTubeClientProfile(
            name = "IOS_PRODUCER",
            clientName = "IOS_PRODUCER",
            clientVersion = "0.147.945",
            clientHeaderId = "92",
            userAgent = "com.google.ios.youtubeproducer/0.147.945 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)",
            extraClientFields = mapOf(
                "deviceMake" to "Apple",
                "deviceModel" to "iPhone16,2",
                "osName" to "iPhone",
                "osVersion" to "18.3.2.22D82",
                "hl" to "th",
                "gl" to "TH"
            )
        ),
        // 3. ANDROID_VR fallback (may be capped at ~1 MiB on some IPs; probe past 1.5 MiB catches this)
        InnerTubeClientProfile(
            name = "ANDROID_VR",
            clientName = "ANDROID_VR",
            clientVersion = "1.65.10",
            clientHeaderId = "28",
            userAgent = "com.google.android.apps.youtube.vr.oculus/1.65.10 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip",
            extraClientFields = mapOf(
                "deviceMake" to "Oculus",
                "deviceModel" to "Quest 3",
                "androidSdkVersion" to 32,
                "osName" to "Android",
                "osVersion" to "12L",
                "hl" to "th",
                "gl" to "TH"
            )
        ),
        InnerTubeClientProfile(
            name = "WEB_EMBEDDED_PLAYER",
            clientName = "WEB_EMBEDDED_PLAYER",
            clientVersion = "1.20250310.01.00",
            clientHeaderId = "56",
            userAgent = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/133.0.0.0 Safari/537.36",
            extraClientFields = mapOf(
                "hl" to "th",
                "gl" to "TH"
            ),
            thirdPartyEmbedUrl = "https://www.youtube.com/"
        )
    )

    suspend fun extract(sourceUrl: String): Result<ExtractedMedia> = withContext(Dispatchers.IO) {
        val videoId = UrlParser.extractYouTubeVideoId(sourceUrl)
            ?: return@withContext Result.failure(IllegalArgumentException("ไม่พบรหัสวิดีโอ YouTube ในลิงก์นี้"))

        var lastError: String? = null
        val visitorData = runCatching { fetchVisitorData() }.getOrNull()

        for (profile in profiles) {
            try {
                val json = fetchPlayerJson(videoId, profile, visitorData) ?: continue
                val playability = json.optJSONObject("playabilityStatus")
                val status = playability?.optString("status").orEmpty()
                if (status != "OK") {
                    val reason = playability?.optString("reason").orEmpty()
                    if (reason.isNotBlank()) lastError = reason
                    continue
                }
                val parsed = parsePlayerResponse(sourceUrl, videoId, json, profile.userAgent)
                if (parsed != null && (parsed.videoQualities.isNotEmpty() || parsed.audioQualities.isNotEmpty())) {
                    val sampleOpt = parsed.videoQualities.firstOrNull()
                        ?: parsed.audioQualities.firstOrNull()
                    val videoOk = sampleOpt != null && probeStreamDownloadable(
                        url = sampleOpt.videoUrl,
                        userAgent = profile.userAgent,
                        estimatedSizeBytes = sampleOpt.fileSizeBytes
                    )
                    val audioUrl = sampleOpt?.audioUrl
                    val audioOk = audioUrl == null || probeStreamDownloadable(
                        url = audioUrl,
                        userAgent = profile.userAgent,
                        estimatedSizeBytes = null
                    )
                    if (videoOk && audioOk) {
                        return@withContext Result.success(parsed)
                    } else {
                        lastError = "สตรีมจาก ${profile.name} ถูกจำกัดสิทธิ์ (403)"
                    }
                }
            } catch (e: Exception) {
                lastError = e.message
            }
        }

        // Fallback 1: parse watch HTML page ytInitialPlayerResponse
        try {
            val htmlParsed = extractFromWatchHtml(sourceUrl, videoId)
            if (htmlParsed != null && (htmlParsed.videoQualities.isNotEmpty() || htmlParsed.audioQualities.isNotEmpty())) {
                val firstOpt = htmlParsed.videoQualities.firstOrNull()
                    ?: htmlParsed.audioQualities.firstOrNull()
                val ua = firstOpt?.requestHeaders?.get("User-Agent") ?: "Mozilla/5.0"
                if (firstOpt != null && probeStreamDownloadable(firstOpt.videoUrl, ua, firstOpt.fileSizeBytes)) {
                    return@withContext Result.success(htmlParsed)
                }
            }
        } catch (e: Exception) {
            lastError = e.message
        }

        // Fallback 2: On-device WebView (executes YouTube JS, solves BotGuard/signatureCipher/n-param)
        if (webViewExtractor != null) {
            val wvParsed = runCatching { webViewExtractor.extractYouTube(sourceUrl, videoId) }.getOrNull()
            if (wvParsed != null && (wvParsed.videoQualities.isNotEmpty() || wvParsed.audioQualities.isNotEmpty())) {
                return@withContext Result.success(wvParsed)
            }
        }

        Result.failure(
            IllegalStateException(
                lastError?.takeIf { it.isNotBlank() }
                    ?: "ไม่สามารถดึงสตรีมวิดีโอจาก YouTube ได้ (วิดีโออาจเป็นส่วนตัว จำกัดอายุ หรือสตรีมสด)"
            )
        )
    }

    private fun probeStreamDownloadable(
        url: String,
        userAgent: String,
        estimatedSizeBytes: Long?
    ): Boolean {
        return try {
            // Probe past 1.5 MiB when file is larger than 2 MiB to catch clients capped at ~1 MiB (e.g. ANDROID_VR without POT)
            val probeStart = if (estimatedSizeBytes != null && estimatedSizeBytes > 2_097_152L) {
                1_572_864L
            } else {
                0L
            }
            val probeEnd = probeStart + 1023L
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", userAgent)
                .header("Range", "bytes=$probeStart-$probeEnd")
                .build()
            client.newCall(req).execute().use { resp ->
                resp.code == 200 || resp.code == 206
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun fetchVisitorData(): String? {
        val bodyJson = JSONObject().put(
            "context",
            JSONObject().put(
                "client",
                JSONObject()
                    .put("clientName", "VISIONOS")
                    .put("clientVersion", "1.02")
            )
        )
        val request = Request.Builder()
            .url("https://www.youtube.com/youtubei/v1/visitor_id?prettyPrint=false")
            .post(bodyJson.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .header("User-Agent", profiles.first().userAgent)
            .header("Content-Type", "application/json")
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            val raw = response.body?.string() ?: return null
            return JSONObject(raw)
                .optJSONObject("responseContext")
                ?.optString("visitorData")
                ?.takeIf { it.isNotBlank() }
        }
    }

    private fun fetchPlayerJson(
        videoId: String,
        profile: InnerTubeClientProfile,
        visitorData: String?
    ): JSONObject? {
        val clientObj = JSONObject().apply {
            put("clientName", profile.clientName)
            put("clientVersion", profile.clientVersion)
            if (!visitorData.isNullOrBlank()) put("visitorData", visitorData)
            profile.extraClientFields.forEach { (k, v) -> put(k, v) }
        }
        val contextObj = JSONObject().apply {
            put("client", clientObj)
            if (profile.thirdPartyEmbedUrl != null) {
                put("thirdParty", JSONObject().put("embedUrl", profile.thirdPartyEmbedUrl))
            }
        }
        val bodyJson = JSONObject().apply {
            put("videoId", videoId)
            put("context", contextObj)
            put("contentCheckOk", true)
            put("racyCheckOk", true)
        }

        val request = Request.Builder()
            .url("https://www.youtube.com/youtubei/v1/player?prettyPrint=false")
            .post(bodyJson.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .header("User-Agent", profile.userAgent)
            .header("X-YouTube-Client-Name", profile.clientHeaderId)
            .header("X-YouTube-Client-Version", profile.clientVersion)
            .apply { if (!visitorData.isNullOrBlank()) header("X-Goog-Visitor-Id", visitorData) }
            .header("Origin", "https://www.youtube.com")
            .header("Content-Type", "application/json")
            .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            val raw = response.body?.string() ?: return null
            return JSONObject(raw)
        }
    }

    private fun extractFromWatchHtml(sourceUrl: String, videoId: String): ExtractedMedia? {
        val ua = "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
        val request = Request.Builder()
            .url("https://m.youtube.com/watch?v=$videoId")
            .header("User-Agent", ua)
            .header("Accept-Language", "th-TH,th;q=0.9,en;q=0.8")
            .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            val html = response.body?.string() ?: return null
            val marker = "var ytInitialPlayerResponse = "
            val start = html.indexOf(marker)
            if (start == -1) return null
            val jsonStart = start + marker.length
            val extractedJson = extractBalancedJson(html, jsonStart) ?: return null
            return parsePlayerResponse(sourceUrl, videoId, JSONObject(extractedJson), ua)
        }
    }

    private fun extractBalancedJson(text: String, startIndex: Int): String? {
        if (startIndex >= text.length || text[startIndex] != '{') return null
        var depth = 0
        var inString = false
        var escaped = false
        for (i in startIndex until text.length) {
            val ch = text[i]
            if (inString) {
                if (escaped) {
                    escaped = false
                } else if (ch == '\\') {
                    escaped = true
                } else if (ch == '"') {
                    inString = false
                }
            } else {
                when (ch) {
                    '"' -> inString = true
                    '{' -> depth++
                    '}' -> {
                        depth--
                        if (depth == 0) return text.substring(startIndex, i + 1)
                    }
                }
            }
        }
        return null
    }

    private fun parsePlayerResponse(
        sourceUrl: String,
        videoId: String,
        json: JSONObject,
        userAgent: String
    ): ExtractedMedia? {
        val streamingData = json.optJSONObject("streamingData") ?: return null
        val videoDetails = json.optJSONObject("videoDetails")

        val title = videoDetails?.optString("title")?.takeIf { it.isNotBlank() } ?: "YouTube Video"
        val author = videoDetails?.optString("author")?.takeIf { it.isNotBlank() } ?: "YouTube"
        val durationSeconds = videoDetails?.optString("lengthSeconds")?.toLongOrNull() ?: 0L
        val thumbnailUrl = pickBestThumbnail(videoDetails?.optJSONObject("thumbnail")?.optJSONArray("thumbnails"))
            ?: "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"

        val headers = mapOf("User-Agent" to userAgent)

        val progressiveFormats = streamingData.optJSONArray("formats") ?: JSONArray()
        val adaptiveFormats = streamingData.optJSONArray("adaptiveFormats") ?: JSONArray()

        // 1. Find AAC M4A audio tracks (compatible with Android native MediaMuxer MP4 output)
        data class RawAudio(
            val itag: Int,
            val url: String,
            val mimeType: String,
            val bitrateKbps: Int,
            val sizeBytes: Long?,
            val isM4a: Boolean
        )

        val rawAudios = mutableListOf<RawAudio>()
        for (i in 0 until adaptiveFormats.length()) {
            val fmt = adaptiveFormats.optJSONObject(i) ?: continue
            val url = fmt.optString("url").takeIf { it.isNotBlank() } ?: continue
            val mime = fmt.optString("mimeType")
            if (!mime.startsWith("audio/")) continue
            val isM4a = mime.contains("audio/mp4", ignoreCase = true) || mime.contains("mp4a", ignoreCase = true)
            val bitrate = fmt.optInt("bitrate", 0) / 1000
            val size = fmt.optString("contentLength").toLongOrNull()
            rawAudios.add(
                RawAudio(
                    itag = fmt.optInt("itag"),
                    url = url,
                    mimeType = if (isM4a) "audio/mp4" else "audio/webm",
                    bitrateKbps = bitrate.coerceAtLeast(64),
                    sizeBytes = size,
                    isM4a = isM4a
                )
            )
        }

        val bestM4aAudio = rawAudios
            .filter { it.isM4a }
            .maxByOrNull { it.bitrateKbps }

        val audioOptions = rawAudios
            .filter { it.isM4a }
            .sortedByDescending { it.bitrateKbps }
            .distinctBy { (it.bitrateKbps / 32) }
            .take(3)
            .mapIndexed { idx, audio ->
                val tier = when {
                    idx == 0 && audio.bitrateKbps >= 120 -> "เสียงชัดสูง (M4A)"
                    else -> "เสียงมาตรฐาน (M4A)"
                }
                QualityOption(
                    id = "yt_audio_${audio.itag}",
                    label = "$tier • ${audio.bitrateKbps} kbps",
                    resolutionHeight = 0,
                    mimeType = "audio/mp4",
                    fileExtension = "m4a",
                    fileSizeBytes = audio.sizeBytes,
                    bitrateKbps = audio.bitrateKbps,
                    videoUrl = audio.url,
                    audioUrl = null,
                    isAudioOnly = true,
                    requiresMuxing = false,
                    badgeText = "ไฟล์เสียง",
                    requestHeaders = headers
                )
            }

        val videoOptions = mutableListOf<QualityOption>()
        val seenHeights = mutableSetOf<String>()

        // 2. Progressive formats (already muxed video + audio)
        for (i in 0 until progressiveFormats.length()) {
            val fmt = progressiveFormats.optJSONObject(i) ?: continue
            val url = fmt.optString("url").takeIf { it.isNotBlank() } ?: continue
            val mime = fmt.optString("mimeType")
            if (!mime.contains("video/mp4", ignoreCase = true)) continue
            val height = fmt.optInt("height", 0)
            if (height <= 0) continue
            val fps = fmt.optInt("fps", 30)
            val qualityLabel = fmt.optString("qualityLabel").ifBlank { "${height}p" }
            val size = fmt.optString("contentLength").toLongOrNull()
            val bitrate = fmt.optInt("bitrate", 0) / 1000
            val key = "${height}_${if (fps > 45) 60 else 30}_prog"
            if (seenHeights.add(key)) {
                videoOptions.add(
                    QualityOption(
                        id = "yt_prog_${fmt.optInt("itag")}",
                        label = formatResolutionLabel(height, fps, qualityLabel),
                        resolutionHeight = height,
                        fps = fps,
                        mimeType = "video/mp4",
                        fileExtension = "mp4",
                        fileSizeBytes = size,
                        bitrateKbps = bitrate.takeIf { it > 0 },
                        videoUrl = url,
                        audioUrl = null,
                        isAudioOnly = false,
                        requiresMuxing = false,
                        badgeText = "พร้อมเล่นทันที",
                        requestHeaders = headers
                    )
                )
            }
        }

        // 3. Adaptive H.264 MP4 formats paired with best M4A audio -> muxed natively on-device!
        if (bestM4aAudio != null) {
            val adaptiveCandidates = mutableListOf<JSONObject>()
            for (i in 0 until adaptiveFormats.length()) {
                val fmt = adaptiveFormats.optJSONObject(i) ?: continue
                val url = fmt.optString("url").takeIf { it.isNotBlank() } ?: continue
                val mime = fmt.optString("mimeType")
                // Require AVC1/H.264 in MP4 container so Android MediaMuxer outputs universally playable MP4
                val isMp4H264 = mime.contains("video/mp4", ignoreCase = true) &&
                    mime.contains("avc1", ignoreCase = true)
                if (isMp4H264 && fmt.optInt("height", 0) >= 240) {
                    adaptiveCandidates.add(fmt)
                }
            }

            // Sort by height desc, fps desc, bitrate desc so we pick cleanest stream per tier
            adaptiveCandidates.sortWith(
                compareByDescending<JSONObject> { it.optInt("height", 0) }
                    .thenByDescending { it.optInt("fps", 30) }
                    .thenByDescending { it.optInt("bitrate", 0) }
            )

            val adaptiveKeys = mutableSetOf<String>()
            val existingProgHeights = videoOptions.map { it.resolutionHeight }.toSet()

            for (fmt in adaptiveCandidates) {
                val height = fmt.optInt("height", 0)
                val fps = fmt.optInt("fps", 30)
                val fpsBucket = if (fps > 45) 60 else 30
                // Skip adaptive 360p if progressive 360p already exists
                if (height <= 360 && existingProgHeights.contains(height)) continue
                val key = "${height}_$fpsBucket"
                if (!adaptiveKeys.add(key)) continue

                val url = fmt.optString("url")
                val videoSize = fmt.optString("contentLength").toLongOrNull()
                val combinedSize = if (videoSize != null && bestM4aAudio.sizeBytes != null) {
                    videoSize + bestM4aAudio.sizeBytes
                } else {
                    videoSize
                }
                val bitrate = fmt.optInt("bitrate", 0) / 1000
                val qualityLabel = fmt.optString("qualityLabel").ifBlank { "${height}p" }

                videoOptions.add(
                    QualityOption(
                        id = "yt_adapt_${fmt.optInt("itag")}",
                        label = formatResolutionLabel(height, fps, qualityLabel),
                        resolutionHeight = height,
                        fps = fps,
                        mimeType = "video/mp4",
                        fileExtension = "mp4",
                        fileSizeBytes = combinedSize,
                        bitrateKbps = bitrate.takeIf { it > 0 },
                        videoUrl = url,
                        audioUrl = bestM4aAudio.url,
                        isAudioOnly = false,
                        requiresMuxing = true,
                        badgeText = "รวมภาพ+เสียงในเครื่อง",
                        requestHeaders = headers
                    )
                )
            }
        }

        val sortedVideos = videoOptions
            .sortedWith(
                compareByDescending<QualityOption> { it.resolutionHeight }
                    .thenByDescending { it.fps ?: 30 }
                    .thenBy { it.requiresMuxing }
            )

        val subtitles = parseSubtitleTracks(json)

        return ExtractedMedia(
            sourceUrl = sourceUrl,
            platform = MediaPlatform.YOUTUBE,
            title = title,
            author = author,
            durationSeconds = durationSeconds,
            thumbnailUrl = thumbnailUrl,
            videoQualities = sortedVideos,
            audioQualities = audioOptions,
            subtitles = subtitles
        )
    }

    private fun parseSubtitleTracks(root: JSONObject): List<com.example.model.SubtitleTrack> {
        val tracks = root.optJSONObject("captions")
            ?.optJSONObject("playerCaptionsTracklistRenderer")
            ?.optJSONArray("captionTracks")
            ?: return emptyList()

        val result = mutableListOf<com.example.model.SubtitleTrack>()
        for (i in 0 until tracks.length()) {
            val t = tracks.optJSONObject(i) ?: continue
            val baseUrl = t.optString("baseUrl")
            if (!baseUrl.startsWith("http")) continue
            val lang = t.optString("languageCode", "en")
            val nameObj = t.optJSONObject("name")
            val label = nameObj?.optString("simpleText")?.ifBlank {
                nameObj.optJSONArray("runs")?.optJSONObject(0)?.optString("text")
            } ?: lang.uppercase()
            result.add(com.example.model.SubtitleTrack(languageCode = lang, label = label, url = baseUrl))
        }
        return result.sortedBy {
            when {
                it.languageCode.startsWith("th", true) -> 0
                it.languageCode.startsWith("en", true) -> 1
                else -> 2
            }
        }
    }

    suspend fun fetchSubtitleContent(track: com.example.model.SubtitleTrack, asSrt: Boolean): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                val sep = if (track.url.contains("?")) "&" else "?"
                val jsonUrl = "${track.url}${sep}fmt=json3"
                val req = Request.Builder()
                    .url(jsonUrl)
                    .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36")
                    .build()

                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) throw IllegalStateException("ไม่สามารถโหลดซับไตเติลได้ (HTTP ${resp.code})")
                    val raw = resp.body?.string().orEmpty()
                    val events = JSONObject(raw).optJSONArray("events")
                        ?: throw IllegalStateException("ไม่พบข้อความซับไตเติล")

                    val sb = StringBuilder()
                    var idx = 1
                    for (i in 0 until events.length()) {
                        val ev = events.optJSONObject(i) ?: continue
                        val segs = ev.optJSONArray("segs") ?: continue
                        val text = (0 until segs.length())
                            .mapNotNull { segs.optJSONObject(it)?.optString("utf8") }
                            .joinToString("")
                            .replace("\n", " ")
                            .trim()
                        if (text.isBlank()) continue

                        if (asSrt) {
                            val startMs = ev.optLong("tStartMs", 0L)
                            val durMs = ev.optLong("dDurationMs", 2500L).coerceAtLeast(500L)
                            sb.append(idx++).append('\n')
                            sb.append(formatSrtTime(startMs)).append(" --> ").append(formatSrtTime(startMs + durMs)).append('\n')
                            sb.append(text).append("\n\n")
                        } else {
                            sb.append(text).append('\n')
                        }
                    }
                    sb.toString().trim().ifBlank { throw IllegalStateException("ซับไตเติลว่างเปล่า") }
                }
            }
        }

    suspend fun extractPlaylist(playlistId: String): Result<List<com.example.model.PlaylistVideoItem>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val payload = JSONObject().apply {
                    put("browseId", if (playlistId.startsWith("VL")) playlistId else "VL$playlistId")
                    put("context", JSONObject().apply {
                        put("client", JSONObject().apply {
                            put("clientName", "WEB")
                            put("clientVersion", "2.20250214.01.00")
                            put("hl", "th")
                            put("gl", "TH")
                        })
                    })
                }
                val req = Request.Builder()
                    .url("https://www.youtube.com/youtubei/v1/browse?prettyPrint=false")
                    .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                    .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36")
                    .header("Content-Type", "application/json")
                    .build()

                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) throw IllegalStateException("ไม่สามารถโหลดเพลย์ลิสต์ได้ (HTTP ${resp.code})")
                    val raw = resp.body?.string().orEmpty()
                    val items = mutableListOf<com.example.model.PlaylistVideoItem>()
                    val seen = mutableSetOf<String>()
                    // Recursively scan for playlistVideoRenderer objects
                    collectPlaylistRenderers(JSONObject(raw), items, seen)
                    if (items.isEmpty()) throw IllegalStateException("ไม่พบวิดีโอในเพลย์ลิสต์นี้")
                    items.take(50)
                }
            }
        }

    private fun collectPlaylistRenderers(
        node: Any?,
        out: MutableList<com.example.model.PlaylistVideoItem>,
        seen: MutableSet<String>
    ) {
        when (node) {
            is JSONObject -> {
                val renderer = node.optJSONObject("playlistVideoRenderer")
                if (renderer != null) {
                    val vid = renderer.optString("videoId")
                    if (vid.length == 11 && seen.add(vid)) {
                        val title = renderer.optJSONObject("title")?.optJSONArray("runs")?.optJSONObject(0)?.optString("text")
                            ?: renderer.optJSONObject("title")?.optString("simpleText")
                            ?: "YouTube Video"
                        val author = renderer.optJSONObject("shortBylineText")?.optJSONArray("runs")?.optJSONObject(0)?.optString("text")
                            ?: "YouTube"
                        val thumb = pickBestThumbnail(renderer.optJSONObject("thumbnail")?.optJSONArray("thumbnails"))
                            ?: "https://i.ytimg.com/vi/$vid/hqdefault.jpg"
                        val dur = renderer.optJSONObject("lengthText")?.optString("simpleText").orEmpty()
                        out.add(com.example.model.PlaylistVideoItem(vid, title, author, thumb, dur))
                    }
                }
                val keys = node.keys()
                while (keys.hasNext()) {
                    collectPlaylistRenderers(node.opt(keys.next()), out, seen)
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    collectPlaylistRenderers(node.opt(i), out, seen)
                }
            }
        }
    }

    private fun formatSrtTime(ms: Long): String {
        val totalSecs = ms / 1000L
        val millis = ms % 1000L
        val h = totalSecs / 3600L
        val m = (totalSecs % 3600L) / 60L
        val s = totalSecs % 60L
        return String.format(java.util.Locale.US, "%02d:%02d:%02d,%03d", h, m, s, millis)
    }

    private fun pickBestThumbnail(thumbnails: JSONArray?): String? {
        if (thumbnails == null || thumbnails.length() == 0) return null
        var bestUrl: String? = null
        var bestWidth = -1
        for (i in 0 until thumbnails.length()) {
            val obj = thumbnails.optJSONObject(i) ?: continue
            val w = obj.optInt("width", 0)
            val url = obj.optString("url")
            if (url.isNotBlank() && w >= bestWidth) {
                bestWidth = w
                bestUrl = url
            }
        }
        return bestUrl
    }

    private fun formatResolutionLabel(height: Int, fps: Int, rawLabel: String): String {
        val tier = when {
            height >= 2160 -> "2160p 4K"
            height >= 1440 -> "1440p 2K"
            height >= 1080 -> "1080p Full HD"
            height >= 720 -> "720p HD"
            height >= 480 -> "480p SD"
            height >= 360 -> "360p"
            else -> rawLabel
        }
        return if (fps >= 50) "$tier • ${fps}fps" else tier
    }
}

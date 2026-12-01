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

class ExtraPlatformsExtractor(
    private val client: OkHttpClient
) {
    private val desktopUa =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/133.0.0.0 Safari/537.36"

    suspend fun extractVimeo(sourceUrl: String): Result<ExtractedMedia> = withContext(Dispatchers.IO) {
        runCatching {
            val videoId = Regex("""vimeo\.com/(?:video/|manage/videos/|channels/[^/]+/|groups/[^/]+/videos/)?(\d+)""")
                .find(sourceUrl)?.groupValues?.getOrNull(1)
                ?: throw IllegalArgumentException("ไม่พบรหัสวิดีโอ Vimeo ในลิงก์นี้")

            val req = Request.Builder()
                .url("https://player.vimeo.com/video/$videoId/config")
                .header("User-Agent", desktopUa)
                .header("Referer", "https://vimeo.com/")
                .build()

            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw IllegalStateException("ไม่สามารถดึงข้อมูล Vimeo ได้ (HTTP ${resp.code})")
                val root = JSONObject(resp.body?.string().orEmpty())
                val video = root.optJSONObject("video")
                val title = video?.optString("title")?.ifBlank { "Vimeo Video" } ?: "Vimeo Video"
                val author = video?.optJSONObject("owner")?.optString("name")?.ifBlank { "Vimeo" } ?: "Vimeo"
                val duration = video?.optLong("duration", 0L) ?: 0L
                val thumb = video?.optJSONObject("thumbs")?.optString("base")
                    ?: video?.optJSONObject("thumbs")?.optString("1280")

                val progressive = root.optJSONObject("request")
                    ?.optJSONObject("files")
                    ?.optJSONArray("progressive")
                    ?: JSONArray()

                val options = mutableListOf<QualityOption>()
                for (i in 0 until progressive.length()) {
                    val item = progressive.optJSONObject(i) ?: continue
                    val url = item.optString("url")
                    if (!url.startsWith("http")) continue
                    val h = item.optInt("height", 720)
                    val q = item.optString("quality").ifBlank { "${h}p" }
                    options.add(
                        QualityOption(
                            id = "vimeo_${h}_$i",
                            label = "$q (MP4)",
                            resolutionHeight = h,
                            mimeType = "video/mp4",
                            fileExtension = "mp4",
                            videoUrl = url,
                            badgeText = if (h >= 1080) "Full HD" else "พร้อมเล่นทันที"
                        )
                    )
                }

                if (options.isEmpty()) throw IllegalStateException("ไม่พบไฟล์ MP4 ในวิดีโอ Vimeo นี้")
                ExtractedMedia(
                    sourceUrl = sourceUrl,
                    platform = MediaPlatform.VIMEO,
                    title = title,
                    author = author,
                    durationSeconds = duration,
                    thumbnailUrl = thumb,
                    videoQualities = options.sortedByDescending { it.resolutionHeight },
                    audioQualities = emptyList()
                )
            }
        }
    }

    suspend fun extractTwitchClip(sourceUrl: String): Result<ExtractedMedia> = withContext(Dispatchers.IO) {
        runCatching {
            val slug = Regex("""(?:clips\.twitch\.tv/|twitch\.tv/[^/]+/clip/)([A-Za-z0-9_-]+)""")
                .find(sourceUrl)?.groupValues?.getOrNull(1)
                ?: throw IllegalArgumentException("รองรับลิงก์ Twitch Clips (เช่น clips.twitch.tv/...) เท่านั้น")

            val payload = JSONObject().apply {
                put("operationName", "VideoAccessToken_Clip")
                put("variables", JSONObject().put("slug", slug))
                put(
                    "extensions",
                    JSONObject().put(
                        "persistedQuery",
                        JSONObject()
                            .put("version", 1)
                            .put("sha256Hash", "36b89d2507fce29e5ca551df756d27c1cfe079e2609642b4390aa4c35796eb11")
                    )
                )
            }
            val req = Request.Builder()
                .url("https://gql.twitch.tv/gql")
                .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .header("Client-ID", "kimne78kx3ncx6brgo4mv6wki5h1ko")
                .header("User-Agent", desktopUa)
                .build()

            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw IllegalStateException("ไม่สามารถดึง Twitch Clip ได้ (HTTP ${resp.code})")
                val clip = JSONObject(resp.body?.string().orEmpty())
                    .optJSONObject("data")?.optJSONObject("clip")
                    ?: throw IllegalStateException("ไม่พบข้อมูล Twitch Clip นี้")

                val token = clip.optJSONObject("playbackAccessToken")
                val sig = token?.optString("signature").orEmpty()
                val tokenVal = java.net.URLEncoder.encode(token?.optString("value").orEmpty(), "UTF-8")
                val qualities = clip.optJSONArray("videoQualities") ?: JSONArray()

                val options = mutableListOf<QualityOption>()
                for (i in 0 until qualities.length()) {
                    val q = qualities.optJSONObject(i) ?: continue
                    val src = q.optString("sourceURL")
                    if (!src.startsWith("http")) continue
                    val finalUrl = if (sig.isNotBlank()) "$src?sig=$sig&token=$tokenVal" else src
                    val qLabel = q.optString("quality", "720")
                    val h = qLabel.toIntOrNull() ?: 720
                    val fps = q.optDouble("frameRate", 30.0).toInt()
                    options.add(
                        QualityOption(
                            id = "tw_${h}_$i",
                            label = "${h}p${if (fps >= 50) " • ${fps}fps" else ""} (MP4)",
                            resolutionHeight = h,
                            fps = fps,
                            mimeType = "video/mp4",
                            fileExtension = "mp4",
                            videoUrl = finalUrl,
                            badgeText = if (i == 0) "คุณภาพสูงสุด" else "พร้อมเล่นทันที"
                        )
                    )
                }

                if (options.isEmpty()) throw IllegalStateException("ไม่พบสตรีมวิดีโอของ Twitch Clip นี้")
                ExtractedMedia(
                    sourceUrl = sourceUrl,
                    platform = MediaPlatform.TWITCH,
                    title = "Twitch Clip • $slug",
                    author = "Twitch",
                    videoQualities = options.sortedByDescending { it.resolutionHeight },
                    audioQualities = emptyList()
                )
            }
        }
    }

    suspend fun extractBilibili(sourceUrl: String): Result<ExtractedMedia> = withContext(Dispatchers.IO) {
        runCatching {
            val resolved = resolveUrl(sourceUrl)
            val bvid = Regex("""(BV[0-9A-Za-z]{10})""").find(resolved)?.groupValues?.getOrNull(1)
                ?: throw IllegalArgumentException("ไม่พบรหัสวิดีโอ Bilibili (BV...) ในลิงก์นี้")

            val headers = mapOf("User-Agent" to desktopUa, "Referer" to "https://www.bilibili.com/")
            val viewReq = Request.Builder()
                .url("https://api.bilibili.com/x/web-interface/view?bvid=$bvid")
                .header("User-Agent", desktopUa)
                .header("Referer", "https://www.bilibili.com/")
                .build()

            val viewData = client.newCall(viewReq).execute().use { resp ->
                if (!resp.isSuccessful) throw IllegalStateException("ดึงข้อมูล Bilibili ไม่สำเร็จ")
                JSONObject(resp.body?.string().orEmpty()).optJSONObject("data")
                    ?: throw IllegalStateException("ไม่พบวิดีโอ Bilibili นี้")
            }

            val title = viewData.optString("title").ifBlank { "Bilibili Video" }
            val author = viewData.optJSONObject("owner")?.optString("name")?.ifBlank { "Bilibili" } ?: "Bilibili"
            val cid = viewData.optLong("cid", 0L)
            val pic = viewData.optString("pic").replace("http://", "https://").takeIf { it.startsWith("http") }
            val dur = viewData.optLong("duration", 0L)

            val playReq = Request.Builder()
                .url("https://api.bilibili.com/x/player/playurl?bvid=$bvid&cid=$cid&qn=64&fnval=1&platform=html5&high_quality=1")
                .header("User-Agent", desktopUa)
                .header("Referer", "https://www.bilibili.com/")
                .build()

            val durl = client.newCall(playReq).execute().use { resp ->
                if (!resp.isSuccessful) throw IllegalStateException("ดึงสตรีม Bilibili ไม่สำเร็จ")
                JSONObject(resp.body?.string().orEmpty())
                    .optJSONObject("data")
                    ?.optJSONArray("durl")
            }

            val videoUrl = durl?.optJSONObject(0)?.optString("url")
                ?.takeIf { it.startsWith("http") }
                ?: throw IllegalStateException("ไม่พบไฟล์ MP4 จาก Bilibili")

            val size = durl.optJSONObject(0)?.optLong("size", -1L)?.takeIf { it > 0 }
            ExtractedMedia(
                sourceUrl = sourceUrl,
                platform = MediaPlatform.BILIBILI,
                title = title,
                author = author,
                durationSeconds = dur,
                thumbnailUrl = pic,
                videoQualities = listOf(
                    QualityOption(
                        id = "bili_hd",
                        label = "720p HD (MP4)",
                        resolutionHeight = 720,
                        mimeType = "video/mp4",
                        fileExtension = "mp4",
                        fileSizeBytes = size,
                        videoUrl = videoUrl,
                        badgeText = "พร้อมเล่นทันที",
                        requestHeaders = headers
                    )
                ),
                audioQualities = emptyList()
            )
        }
    }

    suspend fun extractSoundCloud(sourceUrl: String): Result<ExtractedMedia> = withContext(Dispatchers.IO) {
        runCatching {
            val resolved = resolveUrl(sourceUrl)
            val req = Request.Builder()
                .url(resolved)
                .header("User-Agent", desktopUa)
                .header("Accept", "text/html,application/xhtml+xml")
                .build()

            val html = client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw IllegalStateException("ไม่สามารถเปิดหน้า SoundCloud ได้")
                resp.body?.string().orEmpty()
            }

            val title = Regex("""<meta[^>]+property=["']og:title["'][^>]+content=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
                .find(html)?.groupValues?.getOrNull(1)?.replace("&amp;", "&") ?: "SoundCloud Track"
            val thumb = Regex("""<meta[^>]+property=["']og:image["'][^>]+content=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
                .find(html)?.groupValues?.getOrNull(1)?.replace("&amp;", "&")

            // Find client_id from SoundCloud JS bundles or hydration JSON
            val progUrl = Regex("""https://api-v2\.soundcloud\.com/media/soundcloud:tracks:\d+/[^"'\s]+/stream/progressive""")
                .find(html)?.value
                ?: throw IllegalStateException("ไม่พบแทร็กเสียงที่ดาวน์โหลดได้ในลิงก์ SoundCloud นี้")

            val jsUrl = Regex("""https://a-v2\.sndcdn\.com/assets/[^"'\s]+\.js""").findAll(html).lastOrNull()?.value
            val clientId = if (jsUrl != null) {
                runCatching {
                    client.newCall(Request.Builder().url(jsUrl).header("User-Agent", desktopUa).build()).execute().use { r ->
                        Regex("""client_id\s*[:=]\s*["']([A-Za-z0-9]{20,40})["']""")
                            .find(r.body?.string().orEmpty())?.groupValues?.getOrNull(1)
                    }
                }.getOrNull()
            } else null

            val finalStreamEndpoint = if (!clientId.isNullOrBlank()) {
                "$progUrl?client_id=$clientId"
            } else {
                throw IllegalStateException("ไม่สามารถดึงโทเคน SoundCloud ได้ในขณะนี้")
            }

            val mp3Url = client.newCall(
                Request.Builder().url(finalStreamEndpoint).header("User-Agent", desktopUa).build()
            ).execute().use { r ->
                if (!r.isSuccessful) throw IllegalStateException("ไม่สามารถดึงไฟล์ MP3 จาก SoundCloud ได้")
                JSONObject(r.body?.string().orEmpty()).optString("url")
                    .takeIf { it.startsWith("http") }
                    ?: throw IllegalStateException("ไม่พบลิงก์ MP3")
            }

            ExtractedMedia(
                sourceUrl = sourceUrl,
                platform = MediaPlatform.SOUNDCLOUD,
                title = title,
                author = "SoundCloud",
                thumbnailUrl = thumb,
                videoQualities = emptyList(),
                audioQualities = listOf(
                    QualityOption(
                        id = "sc_mp3",
                        label = "เสียงต้นฉบับ (MP3)",
                        resolutionHeight = 0,
                        mimeType = "audio/mpeg",
                        fileExtension = "mp3",
                        videoUrl = mp3Url,
                        isAudioOnly = true,
                        badgeText = "ไฟล์เสียง"
                    )
                )
            )
        }
    }

    private fun resolveUrl(url: String): String {
        return runCatching {
            val req = Request.Builder().url(url).header("User-Agent", desktopUa).build()
            client.newCall(req).execute().use { it.request.url.toString() }
        }.getOrDefault(url)
    }
}

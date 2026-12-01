package com.example.data.extractor

import com.example.model.MediaPlatform
import java.net.URI

object UrlParser {
    private val URL_REGEX = Regex("""https?://[^\s<>"'\]\)]+""", RegexOption.IGNORE_CASE)

    private val YT_ID_PATTERNS = listOf(
        Regex("""(?:v=|/v/|/embed/|/shorts/|/live/|youtu\.be/)([a-zA-Z0-9_-]{11})"""),
        Regex("""^([a-zA-Z0-9_-]{11})$""")
    )

    private val IG_SHORTCODE_REGEX = Regex(
        """instagram\.com/(?:[^/]+/)?(?:reel|reels|p|tv)/([A-Za-z0-9_-]+)""",
        RegexOption.IGNORE_CASE
    )

    private val TWITTER_STATUS_REGEX = Regex(
        """(?:twitter\.com|x\.com|fxtwitter\.com|vxtwitter\.com|fixupx\.com)/(?:[^/]+/)?status(?:es)?/(\d+)""",
        RegexOption.IGNORE_CASE
    )

    fun extractFirstUrl(rawText: String): String? {
        val trimmed = rawText.trim()
        if (trimmed.isEmpty()) return null
        val match = URL_REGEX.find(trimmed) ?: return null
        return match.value.trimEnd('.', ',', '!', '?', ';', ')')
    }

    fun extractAllUrls(rawText: String): List<String> {
        if (rawText.isBlank()) return emptyList()
        return URL_REGEX.findAll(rawText)
            .map { it.value.trimEnd('.', ',', '!', '?', ';', ')') }
            .distinct()
            .filter { detectPlatform(it) != null }
            .toList()
    }

    fun detectPlatform(rawText: String): MediaPlatform? {
        val url = extractFirstUrl(rawText) ?: return null
        val host = try {
            URI(url).host?.lowercase().orEmpty()
        } catch (_: Exception) {
            ""
        }
        return when {
            host.contains("youtube.com") || host.contains("youtu.be") -> MediaPlatform.YOUTUBE
            host.contains("tiktok.com") -> MediaPlatform.TIKTOK
            host.contains("instagram.com") || host.contains("instagr.am") -> MediaPlatform.INSTAGRAM
            host.contains("x.com") || host.contains("twitter.com") ||
                host.contains("fxtwitter.com") || host.contains("vxtwitter.com") ||
                host.contains("fixupx.com") || host == "t.co" -> MediaPlatform.TWITTER
            host.contains("facebook.com") || host.contains("fb.watch") || host.contains("fb.com") -> MediaPlatform.FACEBOOK
            host.contains("threads.net") || host.contains("threads.com") -> MediaPlatform.THREADS
            host.contains("pinterest.") || host == "pin.it" -> MediaPlatform.PINTEREST
            host.contains("reddit.com") || host == "redd.it" || host == "v.redd.it" -> MediaPlatform.REDDIT
            host.contains("bilibili.com") || host.contains("bilibili.tv") || host == "b23.tv" -> MediaPlatform.BILIBILI
            host.contains("soundcloud.com") || host == "on.soundcloud.com" -> MediaPlatform.SOUNDCLOUD
            host.contains("vimeo.com") -> MediaPlatform.VIMEO
            host.contains("twitch.tv") -> MediaPlatform.TWITCH
            isDirectMediaUrl(url) -> MediaPlatform.DIRECT
            else -> null
        }
    }

    fun isDirectMediaUrl(url: String): Boolean {
        val cleanPath = url.substringBefore('?').substringBefore('#').lowercase()
        return cleanPath.endsWith(".mp4") ||
            cleanPath.endsWith(".m4a") ||
            cleanPath.endsWith(".mp3") ||
            cleanPath.endsWith(".webm") ||
            cleanPath.endsWith(".mov")
    }

    fun extractYouTubeVideoId(url: String): String? {
        for (pattern in YT_ID_PATTERNS) {
            val match = pattern.find(url)
            if (match != null) return match.groupValues[1]
        }
        return null
    }

    fun extractInstagramShortcode(url: String): String? {
        return IG_SHORTCODE_REGEX.find(url)?.groupValues?.getOrNull(1)
    }

    fun extractInstagramStoryUsername(url: String): String? {
        val m = Regex("""instagram\.com/stories/([A-Za-z0-9._]+)""", RegexOption.IGNORE_CASE).find(url)
        val user = m?.groupValues?.getOrNull(1)
        return user?.takeIf { !it.equals("highlights", ignoreCase = true) }
    }

    fun extractYouTubePlaylistId(url: String): String? {
        if (!url.contains("youtube.com", ignoreCase = true) && !url.contains("youtu.be", ignoreCase = true)) {
            return null
        }
        return Regex("""[?&]list=([A-Za-z0-9_-]{10,})""").find(url)?.groupValues?.getOrNull(1)
    }

    fun extractTwitterStatusId(url: String): String? {
        return TWITTER_STATUS_REGEX.find(url)?.groupValues?.getOrNull(1)
    }

    fun sanitizeFileName(raw: String, fallback: String = "ClipVault_Video"): String {
        val cleaned = raw
            .replace(Regex("""[\\/:*?"<>|\r\n\t]"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
            .take(64)
        return cleaned.ifBlank { fallback }
    }
}

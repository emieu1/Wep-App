package com.example.data.extractor

import android.webkit.CookieManager

enum class CookieVaultSite(
    val displayName: String,
    val loginUrl: String,
    val cookieDomain: String,
    val authCookieHint: String
) {
    INSTAGRAM(
        displayName = "Instagram",
        loginUrl = "https://www.instagram.com/accounts/login/",
        cookieDomain = "https://www.instagram.com",
        authCookieHint = "sessionid="
    ),
    TIKTOK(
        displayName = "TikTok",
        loginUrl = "https://www.tiktok.com/login/phone-or-email/email",
        cookieDomain = "https://www.tiktok.com",
        authCookieHint = "sessionid"
    ),
    FACEBOOK(
        displayName = "Facebook",
        loginUrl = "https://m.facebook.com/login/",
        cookieDomain = "https://www.facebook.com",
        authCookieHint = "c_user="
    )
}

object CookieVaultManager {

    fun getCookieHeader(url: String): String? {
        return runCatching {
            CookieManager.getInstance().getCookie(url)?.takeIf { it.isNotBlank() }
        }.getOrNull()
    }

    fun isLoggedIn(site: CookieVaultSite): Boolean {
        val cookies = getCookieHeader(site.cookieDomain) ?: return false
        return cookies.contains(site.authCookieHint, ignoreCase = true)
    }

    fun getInstagramSessionCookie(): String? {
        val cookies = getCookieHeader("https://www.instagram.com") ?: return null
        return cookies.takeIf { it.contains("sessionid=", ignoreCase = true) }
    }

    fun flush() {
        runCatching { CookieManager.getInstance().flush() }
    }

    fun clearSiteCookies(site: CookieVaultSite) {
        runCatching {
            val cm = CookieManager.getInstance()
            val existing = cm.getCookie(site.cookieDomain) ?: return@runCatching
            existing.split(";").forEach { pair ->
                val name = pair.substringBefore("=").trim()
                if (name.isNotEmpty()) {
                    cm.setCookie(site.cookieDomain, "$name=; Max-Age=0; path=/")
                }
            }
            cm.flush()
        }
    }
}

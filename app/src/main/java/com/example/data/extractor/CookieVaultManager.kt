package com.example.data.extractor

import android.webkit.CookieManager

enum class CookieVaultSite(
    val displayName: String,
    val loginUrl: String,
    val cookieDomains: List<String>,
    val authCookieHints: List<String>
) {
    INSTAGRAM(
        displayName = "Instagram",
        loginUrl = "https://www.instagram.com/accounts/login/",
        cookieDomains = listOf("https://www.instagram.com", "https://i.instagram.com"),
        authCookieHints = listOf("sessionid=", "ds_user_id=")
    ),
    TIKTOK(
        displayName = "TikTok",
        loginUrl = "https://www.tiktok.com/login",
        cookieDomains = listOf("https://www.tiktok.com", "https://m.tiktok.com"),
        authCookieHints = listOf("sessionid=", "sid_tt=", "sessionid_ss=", "uid_tt=")
    ),
    FACEBOOK(
        displayName = "Facebook",
        loginUrl = "https://m.facebook.com/login/",
        cookieDomains = listOf("https://m.facebook.com", "https://www.facebook.com"),
        authCookieHints = listOf("c_user=", "xs=")
    );

    val cookieDomain: String get() = cookieDomains.first()
}

object CookieVaultManager {

    fun getCookieHeader(url: String): String? {
        return runCatching {
            CookieManager.getInstance().getCookie(url)?.takeIf { it.isNotBlank() }
        }.getOrNull()
    }

    fun isLoggedIn(site: CookieVaultSite): Boolean {
        return site.cookieDomains.any { domain ->
            val cookies = getCookieHeader(domain) ?: return@any false
            site.authCookieHints.any { hint -> cookies.contains(hint, ignoreCase = true) }
        }
    }

    fun getInstagramSessionCookie(): String? {
        val cookies = getCookieHeader("https://www.instagram.com")
            ?: getCookieHeader("https://i.instagram.com")
            ?: return null
        return cookies.takeIf {
            it.contains("sessionid=", ignoreCase = true) || it.contains("ds_user_id=", ignoreCase = true)
        }
    }

    fun flush() {
        runCatching { CookieManager.getInstance().flush() }
    }

    fun clearSiteCookies(site: CookieVaultSite) {
        runCatching {
            val cm = CookieManager.getInstance()
            site.cookieDomains.forEach { domain ->
                val existing = cm.getCookie(domain) ?: return@forEach
                existing.split(";").forEach { pair ->
                    val name = pair.substringBefore("=").trim()
                    if (name.isNotEmpty()) {
                        cm.setCookie(domain, "$name=; Max-Age=0; path=/")
                    }
                }
            }
            cm.flush()
        }
    }
}

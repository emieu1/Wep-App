package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.extractor.UrlParser
import com.example.model.MediaPlatform
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @Test
    fun `read app name string from context`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("ClipVault", appName)
    }

    @Test
    fun `url parser detects youtube tiktok and instagram links from share text`() {
        val ytUrl = UrlParser.extractFirstUrl("ดูคลิปนี้เลย https://youtu.be/dQw4w9WgXcQ?si=abc")
        assertEquals("https://youtu.be/dQw4w9WgXcQ?si=abc", ytUrl)
        assertEquals(MediaPlatform.YOUTUBE, UrlParser.detectPlatform(ytUrl!!))
        assertEquals("dQw4w9WgXcQ", UrlParser.extractYouTubeVideoId(ytUrl))

        val shortsUrl = "https://www.youtube.com/shorts/abcdefghijk"
        assertEquals(MediaPlatform.YOUTUBE, UrlParser.detectPlatform(shortsUrl))
        assertEquals("abcdefghijk", UrlParser.extractYouTubeVideoId(shortsUrl))

        val ttText = "Check out this TikTok! https://vt.tiktok.com/ZSY123456/ #fyp"
        val ttUrl = UrlParser.extractFirstUrl(ttText)
        assertEquals("https://vt.tiktok.com/ZSY123456/", ttUrl)
        assertEquals(MediaPlatform.TIKTOK, UrlParser.detectPlatform(ttUrl!!))

        val igUrl = "https://www.instagram.com/reel/C8xYz123AbC/?igsh=xyz"
        assertEquals(MediaPlatform.INSTAGRAM, UrlParser.detectPlatform(igUrl))
        assertEquals("C8xYz123AbC", UrlParser.extractInstagramShortcode(igUrl))

        assertNull(UrlParser.detectPlatform("ข้อความทั่วไปไม่มีลิงก์"))
    }
}

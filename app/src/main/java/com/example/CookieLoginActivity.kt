package com.example

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.example.data.extractor.CookieVaultManager
import com.example.data.extractor.CookieVaultSite

class CookieLoginActivity : ComponentActivity() {

    companion object {
        private const val EXTRA_SITE = "extra_cookie_site"
        private const val DESKTOP_CHROME_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/133.0.0.0 Safari/537.36"

        private val WEB_SCHEMES = setOf("http", "https", "about", "data", "blob", "javascript")

        fun createIntent(context: Context, site: CookieVaultSite): Intent {
            return Intent(context, CookieLoginActivity::class.java).apply {
                putExtra(EXTRA_SITE, site.name)
            }
        }
    }

    private lateinit var site: CookieVaultSite
    private lateinit var webView: WebView
    private lateinit var subtitleView: TextView
    private lateinit var progressBar: ProgressBar
    private lateinit var connectedBanner: TextView
    private lateinit var errorBanner: TextView
    private lateinit var modeChip: TextView
    private lateinit var doneButton: TextView

    private var desktopMode = false
    private lateinit var cleanMobileUa: String

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val siteName = intent.getStringExtra(EXTRA_SITE)
        site = runCatching { CookieVaultSite.valueOf(siteName ?: "") }
            .getOrDefault(CookieVaultSite.INSTAGRAM)

        val defaultUa = runCatching { WebSettings.getDefaultUserAgent(this) }.getOrNull().orEmpty()
        cleanMobileUa = defaultUa
            .replace("; wv)", ")")
            .replace("Version/4.0 ", "")
            .ifBlank {
                "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/133.0.0.0 Mobile Safari/537.36"
            }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0B0B10"))
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime()
            )
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        // Top Bar
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(8), dp(10), dp(8))
            setBackgroundColor(Color.parseColor("#111118"))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        val closeBtn = TextView(this).apply {
            text = "✕"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(6), dp(10), dp(6))
            setOnClickListener {
                CookieVaultManager.flush()
                finish()
            }
        }
        topBar.addView(closeBtn)

        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(6)
            }
        }
        val titleView = TextView(this).apply {
            text = "เข้าสู่ระบบ ${site.displayName}"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        subtitleView = TextView(this).apply {
            text = site.loginUrl
            setTextColor(Color.parseColor("#9CA3AF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        titleCol.addView(titleView)
        titleCol.addView(subtitleView)
        topBar.addView(titleCol)

        modeChip = TextView(this).apply {
            text = "มือถือ"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            background = pillDrawable(Color.parseColor("#252534"))
            setPadding(dp(10), dp(6), dp(10), dp(6))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(6) }
            setOnClickListener {
                desktopMode = !desktopMode
                text = if (desktopMode) "PC" else "มือถือ"
                background = pillDrawable(
                    if (desktopMode) Color.parseColor("#4F46E5") else Color.parseColor("#252534")
                )
                webView.settings.userAgentString = if (desktopMode) DESKTOP_CHROME_UA else cleanMobileUa
                webView.reload()
            }
        }
        topBar.addView(modeChip)

        val refreshBtn = TextView(this).apply {
            text = "↻"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            setPadding(dp(8), dp(4), dp(8), dp(4))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(6) }
            setOnClickListener {
                errorBanner.visibility = View.GONE
                webView.reload()
            }
        }
        topBar.addView(refreshBtn)

        doneButton = TextView(this).apply {
            text = "เสร็จสิ้น"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            background = pillDrawable(Color.parseColor("#6366F1"))
            setPadding(dp(14), dp(7), dp(14), dp(7))
            setOnClickListener {
                CookieVaultManager.flush()
                finish()
            }
        }
        topBar.addView(doneButton)
        root.addView(topBar)

        // Connected Green Banner
        connectedBanner = TextView(this).apply {
            text = "เชื่อมต่อ ${site.displayName} สำเร็จแล้ว! กดปุ่ม \"เสร็จสิ้น\" มุมขวาบนได้เลย"
            setTextColor(Color.parseColor("#86EFAC"))
            setBackgroundColor(Color.parseColor("#14532D"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            visibility = View.GONE
        }
        root.addView(connectedBanner)

        // Error Banner (so WebView is never silently blank)
        errorBanner = TextView(this).apply {
            setTextColor(Color.parseColor("#FECACA"))
            setBackgroundColor(Color.parseColor("#7F1D1D"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            visibility = View.GONE
        }
        root.addView(errorBanner)

        // Progress Bar
        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 10
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(3)
            )
        }
        root.addView(progressBar)

        // Native WebView (guaranteed MATCH_PARENT height)
        webView = WebView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
            setBackgroundColor(Color.WHITE)
            isFocusable = true
            isFocusableInTouchMode = true
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                useWideViewPort = true
                loadWithOverviewMode = true
                javaScriptCanOpenWindowsAutomatically = true
                setSupportMultipleWindows(false)
                mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                cacheMode = WebSettings.LOAD_DEFAULT
                allowContentAccess = true
                mediaPlaybackRequiresUserGesture = false
                userAgentString = cleanMobileUa
            }
            webChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                    progressBar.progress = newProgress
                    progressBar.visibility = if (newProgress >= 100) View.GONE else View.VISIBLE
                }
            }
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    view: WebView?,
                    request: WebResourceRequest?
                ): Boolean {
                    val uri = request?.url ?: return false
                    val url = uri.toString()
                    val scheme = uri.scheme?.lowercase() ?: return false
                    if (scheme in WEB_SCHEMES) return false

                    if (scheme == "intent") {
                        val parsed = runCatching {
                            Intent.parseUri(url, Intent.URI_INTENT_SCHEME)
                        }.getOrNull()
                        if (parsed != null) {
                            parsed.addCategory(Intent.CATEGORY_BROWSABLE)
                            parsed.component = null
                            parsed.selector = null
                            val opened = runCatching { startActivity(parsed) }.isSuccess
                            if (!opened) {
                                val fallback = parsed.getStringExtra("browser_fallback_url")
                                if (!fallback.isNullOrBlank() &&
                                    (fallback.startsWith("http://") || fallback.startsWith("https://"))
                                ) {
                                    view?.loadUrl(fallback)
                                } else {
                                    android.widget.Toast.makeText(
                                        this@CookieLoginActivity,
                                        "ไม่พบแอพบนเครื่อง กรุณาล็อกอินผ่านหน้าเว็บ",
                                        android.widget.Toast.LENGTH_SHORT
                                    ).show()
                                }
                            }
                        }
                        return true
                    }

                    // Custom app deep-links (tiktok://, snssdk1233://, instagram://, fb://, fbauth2://, line://, etc.)
                    if (scheme == "market") return true
                    val opened = runCatching {
                        val appIntent = Intent(Intent.ACTION_VIEW, uri).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        startActivity(appIntent)
                    }.isSuccess
                    if (!opened) {
                        android.widget.Toast.makeText(
                            this@CookieLoginActivity,
                            "ไม่พบแอพสำหรับเปิดลิงก์นี้ กรุณาล็อกอินผ่านหน้าเว็บ",
                            android.widget.Toast.LENGTH_SHORT
                        ).show()
                    }
                    return true
                }

                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                    super.onPageStarted(view, url, favicon)
                    errorBanner.visibility = View.GONE
                    if (!url.isNullOrBlank()) subtitleView.text = url
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    if (!url.isNullOrBlank()) subtitleView.text = url
                    CookieVaultManager.flush()
                    updateConnectedUi()
                }

                override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                    super.doUpdateVisitedHistory(view, url, isReload)
                    if (!url.isNullOrBlank()) subtitleView.text = url
                    CookieVaultManager.flush()
                    updateConnectedUi()
                }

                override fun onReceivedError(
                    view: WebView?,
                    request: WebResourceRequest?,
                    error: WebResourceError?
                ) {
                    super.onReceivedError(view, request, error)
                    if (request?.isForMainFrame == true) {
                        val desc = error?.description?.toString().orEmpty()
                        val code = error?.errorCode ?: 0
                        errorBanner.text = "โหลดหน้าเว็บไม่สำเร็จ ($code): $desc — ลองกด ↻ หรือสลับโหมด PC"
                        errorBanner.visibility = View.VISIBLE
                    }
                }
            }
        }
        root.addView(webView)
        setContentView(root)

        updateConnectedUi()
        webView.loadUrl(site.loginUrl)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (webView.canGoBack()) {
                    webView.goBack()
                } else {
                    CookieVaultManager.flush()
                    finish()
                }
            }
        })
    }

    private fun updateConnectedUi() {
        val connected = CookieVaultManager.isLoggedIn(site)
        connectedBanner.visibility = if (connected) View.VISIBLE else View.GONE
        doneButton.background = pillDrawable(
            if (connected) Color.parseColor("#16A34A") else Color.parseColor("#6366F1")
        )
    }

    override fun onResume() {
        super.onResume()
        runCatching { webView.onResume() }
        CookieVaultManager.flush()
        updateConnectedUi()
    }

    override fun onPause() {
        super.onPause()
        CookieVaultManager.flush()
    }

    override fun onDestroy() {
        CookieVaultManager.flush()
        runCatching { webView.destroy() }
        super.onDestroy()
    }

    private fun dp(value: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics
        ).toInt()
    }

    private fun pillDrawable(color: Int): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(999).toFloat()
            setColor(color)
        }
    }
}

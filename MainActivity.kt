package com.freebrowser.app

import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.Message
import android.os.SystemClock
import android.text.InputType
import android.text.TextUtils
import android.util.Patterns
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.CookieManager
import android.webkit.URLUtil
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import java.io.ByteArrayInputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicInteger

/**
 * Built-in ad / tracker blocker.
 * Uses a small domain list (Peter Lowe's list, also used by uBlock Origin) plus a built-in
 * list of Google / analytics trackers. The list is refreshed automatically every 24 hours.
 */
class AdBlocker(context: Context) {

    @Volatile
    private var hosts: Set<String> = BUILTIN
    val blockedCount = AtomicInteger(0)
    private val file = File(context.filesDir, "blocklist.txt")

    fun start() {
        Thread {
            loadFromDisk()
            val stale = !file.exists() ||
                System.currentTimeMillis() - file.lastModified() > MAX_AGE_MS
            if (stale) updateNow()
        }.start()
    }

    fun isBlocked(host: String?): Boolean {
        if (host.isNullOrEmpty()) return false
        val set = hosts
        var h: String = host.lowercase()
        while (true) {
            if (set.contains(h)) return true
            val i = h.indexOf('.')
            if (i < 0) return false
            h = h.substring(i + 1)
        }
    }

    /** Downloads fresh lists. Returns true when at least one list was fetched. */
    fun updateNow(): Boolean {
        val fresh = HashSet<String>()
        var ok = false
        for (src in LIST_URLS) {
            try {
                val conn = URL(src).openConnection() as HttpURLConnection
                conn.connectTimeout = 10000
                conn.readTimeout = 15000
                conn.requestMethod = "GET"
                try {
                    if (conn.responseCode == 200) {
                        conn.inputStream.bufferedReader().useLines { lines ->
                            for (line in lines) {
                                if (fresh.size >= MAX_ENTRIES) break
                                val d = parse(line)
                                if (d != null) fresh.add(d)
                            }
                        }
                        ok = true
                    }
                } finally {
                    conn.disconnect()
                }
            } catch (e: Exception) {
                // network problem: keep the old list
            }
        }
        if (!ok || fresh.isEmpty()) return false
        try {
            val tmp = File(file.parentFile, "blocklist.tmp")
            tmp.writeText(fresh.joinToString("\n"))
            file.delete()
            tmp.renameTo(file)
        } catch (e: Exception) {
            // ignore, the in-memory list is still updated below
        }
        val merged = HashSet<String>(BUILTIN)
        merged.addAll(fresh)
        hosts = merged
        return true
    }

    private fun loadFromDisk() {
        try {
            if (!file.exists()) return
            val set = HashSet<String>(BUILTIN)
            file.bufferedReader().useLines { lines ->
                for (line in lines) {
                    val d = parse(line)
                    if (d != null) set.add(d)
                }
            }
            hosts = set
        } catch (e: Exception) {
            // corrupt file: fall back to the built-in list
        }
    }

    private fun parse(raw: String): String? {
        val line = raw.substringBefore('#').trim()
        if (line.isEmpty()) return null
        val token = line.substringAfterLast(' ').substringAfterLast('\t').lowercase()
        if (token.length > 253 || !token.contains('.')) return null
        if (token.contains('/') || token.contains(':') || token.contains('*')) return null
        return token
    }

    companion object {
        private const val MAX_AGE_MS = 24L * 60 * 60 * 1000
        private const val MAX_ENTRIES = 300_000
        private val LIST_URLS = listOf(
            "https://pgl.yoyo.org/adservers/serverlist.php?hostformat=nohtml&showintro=0"
        )
        private val BUILTIN: Set<String> = hashSetOf(
            "google-analytics.com", "analytics.google.com", "googletagmanager.com",
            "googletagservices.com", "googlesyndication.com", "googleadservices.com",
            "doubleclick.net", "adservice.google.com", "2mdn.net", "app-measurement.com",
            "firebaselogging-pa.googleapis.com", "crashlytics.com", "scorecardresearch.com",
            "hotjar.com", "mixpanel.com", "segment.io", "amplitude.com", "adnxs.com",
            "criteo.com", "taboola.com", "outbrain.com", "quantserve.com", "moatads.com"
        )
    }
}

class MainActivity : AppCompatActivity() {

    private class Tab(
        var webView: WebView?,
        var url: String,
        var title: String,
        val isPrivate: Boolean
    ) {
        var desktop = false
        var lastUsed = 0L

        fun label(): String = when {
            title.isNotBlank() -> title
            url.isNotBlank() -> url.removePrefix("https://").removePrefix("http://")
            else -> "New tab"
        }
    }

    private lateinit var blocker: AdBlocker
    private lateinit var container: FrameLayout
    private lateinit var topBar: LinearLayout
    private lateinit var searchBox: LinearLayout
    private lateinit var bottomBar: LinearLayout
    private lateinit var urlInput: EditText
    private lateinit var goBtn: TextView
    private lateinit var tabCountView: TextView
    private lateinit var progressBar: ProgressBar

    private val tabs = ArrayList<Tab>()
    private var current: Tab? = null

    // ---------------------------------------------------------------- lifecycle

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)

        CookieManager.getInstance().setAcceptCookie(true)
        blocker = AdBlocker(applicationContext)
        blocker.start()

        buildUi()

        val insetsController = WindowCompat.getInsetsController(window, window.decorView)
        insetsController?.isAppearanceLightStatusBars = false
        insetsController?.isAppearanceLightNavigationBars = true

        val savedUrls = savedInstanceState?.getStringArrayList(KEY_URLS)
        if (savedUrls != null && savedUrls.isNotEmpty()) {
            for (u in savedUrls) tabs.add(Tab(null, u, "", false))
            val savedActive = savedInstanceState?.getInt(KEY_ACTIVE, 0) ?: 0
            val idx = savedActive.coerceIn(0, tabs.size - 1)
            selectTab(tabs[idx])
        } else {
            val incoming = if (savedInstanceState == null) {
                intent?.data?.takeIf { it.scheme == "http" || it.scheme == "https" }?.toString()
            } else {
                null
            }
            addTab(false, incoming ?: HOME)
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val tab = current
                val wv = tab?.webView
                when {
                    wv != null && wv.canGoBack() -> wv.goBack()
                    tab != null && tabs.size > 1 -> closeTab(tab)
                    else -> finish()
                }
            }
        })
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        // Private tabs are never saved.
        val normal = tabs.filter { !it.isPrivate }
        outState.putStringArrayList(KEY_URLS, ArrayList(normal.map { it.url }))
        outState.putInt(KEY_ACTIVE, normal.indexOf(current))
    }

    override fun onPause() {
        super.onPause()
        current?.webView?.onPause()
    }

    override fun onResume() {
        super.onResume()
        current?.webView?.onResume()
    }

    override fun onDestroy() {
        val hadPrivate = tabs.any { it.isPrivate }
        if (isFinishing && hadPrivate) wipeBrowsingData()
        container.removeAllViews()
        for (t in tabs) {
            t.webView?.destroy()
            t.webView = null
        }
        super.onDestroy()
    }

    // ---------------------------------------------------------------- UI

    private fun dp(v: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics
        ).toInt()

    private fun rounded(fill: Int, radiusPx: Int, strokeColor: Int = 0, strokePx: Int = 0) =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx.toFloat()
            setColor(fill)
            if (strokePx > 0) setStroke(strokePx, strokeColor)
        }

    private fun ripple(view: View) {
        val tv = TypedValue()
        theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, tv, true)
        view.setBackgroundResource(tv.resourceId)
    }

    private fun iconButton(
        symbol: String,
        color: String,
        sizeSp: Float,
        onClick: () -> Unit
    ): TextView {
        val b = TextView(this)
        b.text = symbol
        b.textSize = sizeSp
        b.setTextColor(Color.parseColor(color))
        b.gravity = Gravity.CENTER
        b.layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f)
        ripple(b)
        b.setOnClickListener { onClick() }
        return b
    }

    @SuppressLint("SetTextI18n")
    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.WHITE)
        }

        // ---- top bar: colourful gradient + rounded search box
        val shield = TextView(this).apply {
            text = "🛡️"
            textSize = 16f
            gravity = Gravity.CENTER
            setPadding(dp(12), 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, MATCH_PARENT)
            setOnClickListener {
                Toast.makeText(
                    this@MainActivity,
                    "Blocked ${blocker.blockedCount.get()} ads & trackers",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }

        urlInput = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setSingleLine(true)
            imeOptions = EditorInfo.IME_ACTION_GO
            setBackgroundColor(Color.TRANSPARENT)
            setPadding(dp(8), dp(10), dp(8), dp(10))
            textSize = 15f
            layoutParams = LinearLayout.LayoutParams(0, MATCH_PARENT, 1f)
            setOnEditorActionListener { _, actionId, event ->
                val enter = event != null &&
                    event.keyCode == KeyEvent.KEYCODE_ENTER &&
                    event.action == KeyEvent.ACTION_DOWN
                if (actionId == EditorInfo.IME_ACTION_GO ||
                    actionId == EditorInfo.IME_ACTION_SEARCH || enter
                ) {
                    loadFromInput()
                    true
                } else {
                    false
                }
            }
            setOnFocusChangeListener { _, hasFocus ->
                if (hasFocus) post { selectAll() }
            }
        }

        goBtn = TextView(this).apply {
            text = "→"
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(dp(36), dp(36)).apply {
                setMargins(dp(4), 0, dp(4), 0)
            }
            setOnClickListener { loadFromInput() }
        }

        searchBox = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, dp(46), 1f)
            addView(shield)
            addView(urlInput)
            addView(goBtn)
        }

        topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(10))
            addView(searchBox)
        }

        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            visibility = View.GONE
            progressTintList = ColorStateList.valueOf(Color.parseColor("#F97316"))
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, dp(3))
        }

        container = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f)
        }

        // ---- bottom bar: colourful stripe + coloured icons
        val stripe = View(this).apply {
            background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, NORMAL_COLORS)
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, dp(3))
        }

        tabCountView = TextView(this).apply {
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#7C3AED"))
            background = rounded(Color.TRANSPARENT, dp(7), Color.parseColor("#7C3AED"), dp(2))
            layoutParams = LinearLayout.LayoutParams(dp(26), dp(26))
        }
        val tabsBtn = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f)
            ripple(this)
            setOnClickListener { showTabs() }
            addView(tabCountView)
        }

        val buttons = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
            addView(iconButton("‹", "#2563EB", 30f) { current?.webView?.let { if (it.canGoBack()) it.goBack() } })
            addView(iconButton("›", "#059669", 30f) { current?.webView?.let { if (it.canGoForward()) it.goForward() } })
            addView(iconButton("↻", "#F59E0B", 24f) { current?.webView?.reload() })
            addView(iconButton("🏠", "#EC4899", 20f) { current?.webView?.loadUrl(HOME, PRIVACY_HEADERS) })
            addView(tabsBtn)
            addView(iconButton("⋮", "#7C3AED", 26f) { showMenu() })
        }

        bottomBar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.WHITE)
            addView(stripe)
            addView(buttons)
        }

        root.addView(topBar)
        root.addView(progressBar)
        root.addView(container)
        root.addView(bottomBar)
        setContentView(root)

        // Edge-to-edge: keep bars clear of status bar, navigation bar and keyboard.
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime()
            )
            topBar.setPadding(dp(12) + bars.left, dp(8) + bars.top, dp(12) + bars.right, dp(10))
            bottomBar.setPadding(bars.left, 0, bars.right, bars.bottom)
            insets
        }
    }

    private fun applyTheme(isPrivate: Boolean) {
        topBar.background = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            if (isPrivate) PRIVATE_COLORS else NORMAL_COLORS
        )
        searchBox.background = rounded(
            Color.parseColor(if (isPrivate) "#1F2937" else "#FFFFFF"), dp(23)
        )
        urlInput.setTextColor(Color.parseColor(if (isPrivate) "#F9FAFB" else "#111827"))
        urlInput.setHintTextColor(Color.parseColor("#9CA3AF"))
        urlInput.hint = if (isPrivate) "Private search" else "Search or enter URL"
        goBtn.background = rounded(
            Color.parseColor(if (isPrivate) "#7C3AED" else "#EC4899"), dp(18)
        )
    }

    private fun updateTabCount() {
        val n = tabs.size
        tabCountView.text = if (n > 99) "99+" else n.toString()
    }

    private fun updateUiForTab(tab: Tab) {
        applyTheme(tab.isPrivate)
        if (!urlInput.hasFocus()) urlInput.setText(tab.url)
        progressBar.visibility = View.GONE
        updateTabCount()
    }

    // ---------------------------------------------------------------- tabs

    private fun addTab(isPrivate: Boolean, url: String?): Tab {
        val tab = Tab(null, url ?: "", "", isPrivate)
        tabs.add(tab)
        selectTab(tab)
        return tab
    }

    private fun selectTab(tab: Tab) {
        val old = current
        if (old != null && old !== tab) {
            old.webView?.let {
                container.removeView(it)
                it.onPause()
            }
        }
        current = tab
        tab.lastUsed = SystemClock.elapsedRealtime()

        var wv = tab.webView
        if (wv == null) {
            wv = createWebView(tab)
            tab.webView = wv
            if (tab.url.isNotEmpty()) wv.loadUrl(tab.url, PRIVACY_HEADERS)
        }
        if (wv.parent == null) container.addView(wv)
        wv.onResume()

        urlInput.clearFocus()
        urlInput.setText(tab.url)
        updateUiForTab(tab)
        trimBackgroundTabs()
    }

    /** Keeps memory low: only a few background tabs stay alive, older ones are unloaded. */
    private fun trimBackgroundTabs() {
        val live = tabs.filter { it.webView != null && it !== current }
        if (live.size > MAX_BACKGROUND_LIVE) {
            live.sortedBy { it.lastUsed }
                .take(live.size - MAX_BACKGROUND_LIVE)
                .forEach { discard(it) }
        }
    }

    private fun discard(tab: Tab) {
        tab.webView?.let {
            it.stopLoading()
            it.destroy()
        }
        tab.webView = null
    }

    private fun closeTab(tab: Tab) {
        val idx = tabs.indexOf(tab)
        if (idx < 0) return
        tabs.removeAt(idx)
        tab.webView?.let {
            container.removeView(it)
            it.stopLoading()
            it.destroy()
        }
        tab.webView = null

        if (tab.isPrivate && tabs.none { it.isPrivate }) wipeBrowsingData()

        if (tabs.isEmpty()) {
            current = null
            addTab(false, HOME)
        } else if (tab === current) {
            current = null
            selectTab(tabs[minOf(idx, tabs.size - 1)])
        } else {
            updateTabCount()
        }
    }

    private fun showTabs() {
        val list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("${tabs.size} tabs")
            .setView(ScrollView(this).apply { addView(list) })
            .setPositiveButton("+ New tab") { _, _ -> addTab(false, HOME) }
            .setNeutralButton("+ Private") { _, _ -> addTab(true, HOME) }
            .setNegativeButton("Close", null)
            .create()

        for (tab in tabs.toList()) {
            val isCurrent = tab === current
            val label = TextView(this).apply {
                text = (if (tab.isPrivate) "🕶 " else "") + tab.label()
                textSize = 15f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setTextColor(Color.parseColor("#111827"))
                layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
            }
            val close = TextView(this).apply {
                text = "✕"
                textSize = 16f
                gravity = Gravity.CENTER
                setTextColor(Color.parseColor("#EF4444"))
                layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
                ripple(this)
                setOnClickListener {
                    closeTab(tab)
                    dialog.dismiss()
                    showTabs()
                }
            }
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(2), dp(2), dp(2))
                background = if (isCurrent) {
                    rounded(Color.parseColor("#EDE9FE"), dp(12), Color.parseColor("#7C3AED"), dp(2))
                } else {
                    rounded(Color.parseColor("#F3F4F6"), dp(12))
                }
                layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                    bottomMargin = dp(6)
                }
                setOnClickListener {
                    selectTab(tab)
                    dialog.dismiss()
                }
                addView(label)
                addView(close)
            }
            list.addView(row)
        }
        dialog.show()
    }

    private fun showMenu() {
        val tab = current ?: return
        val items = arrayOf(
            "New tab",
            "New private tab",
            if (tab.desktop) "Switch to mobile site" else "Switch to desktop site",
            "Update ad & tracker list",
            "Clear browsing data",
            "Blocked so far: ${blocker.blockedCount.get()}"
        )
        AlertDialog.Builder(this)
            .setItems(items) { _, which ->
                when (which) {
                    0 -> addTab(false, HOME)
                    1 -> addTab(true, HOME)
                    2 -> toggleDesktopMode(tab)
                    3 -> updateBlocker()
                    4 -> clearBrowsingData()
                    else -> Unit
                }
            }
            .show()
    }

    // ---------------------------------------------------------------- web view

    @SuppressLint("SetJavaScriptEnabled")
    private fun createWebView(tab: Tab): WebView {
        val wv = WebView(this)
        wv.layoutParams = FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT)

        wv.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            loadWithOverviewMode = true
            useWideViewPort = true
            builtInZoomControls = true
            displayZoomControls = false
            setSupportMultipleWindows(true)
            javaScriptCanOpenWindowsAutomatically = false
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            allowFileAccess = false
            allowContentAccess = false
            setGeolocationEnabled(false)
            cacheMode = if (tab.isPrivate) WebSettings.LOAD_NO_CACHE else WebSettings.LOAD_DEFAULT
            if (tab.desktop) userAgentString = DESKTOP_UA
        }
        CookieManager.getInstance().setAcceptThirdPartyCookies(wv, false)

        wv.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?
            ): Boolean {
                val uri = request?.url ?: return false
                return handleExternal(uri)
            }

            override fun shouldInterceptRequest(
                view: WebView?,
                request: WebResourceRequest?
            ): WebResourceResponse? {
                val req = request ?: return null
                if (!req.isForMainFrame && blocker.isBlocked(req.url.host)) {
                    blocker.blockedCount.incrementAndGet()
                    return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                }
                return null
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                tab.url = url ?: ""
                if (tab === current) {
                    if (!urlInput.hasFocus()) urlInput.setText(tab.url)
                    progressBar.progress = 0
                    progressBar.visibility = View.VISIBLE
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                tab.url = url ?: tab.url
                if (tab === current) {
                    if (!urlInput.hasFocus()) urlInput.setText(tab.url)
                    progressBar.visibility = View.GONE
                }
            }
        }

        wv.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                if (tab !== current) return
                progressBar.progress = newProgress
                progressBar.visibility = if (newProgress in 1..99) View.VISIBLE else View.GONE
            }

            override fun onReceivedTitle(view: WebView?, title: String?) {
                tab.title = title ?: ""
            }

            override fun onCreateWindow(
                view: WebView?,
                isDialog: Boolean,
                isUserGesture: Boolean,
                resultMsg: Message?
            ): Boolean {
                // Pop-ups are only allowed when the user tapped something; they open as a new tab.
                if (!isUserGesture || resultMsg == null) return false
                val transport = resultMsg.obj as? WebView.WebViewTransport ?: return false
                val newTab = addTab(tab.isPrivate, null)
                transport.webView = newTab.webView
                resultMsg.sendToTarget()
                return true
            }
        }

        wv.setDownloadListener { url, userAgent, contentDisposition, mimetype, _ ->
            if (!(url.startsWith("http://") || url.startsWith("https://"))) {
                Toast.makeText(this@MainActivity, "This download type is not supported", Toast.LENGTH_SHORT).show()
            } else {
                try {
                    val fileName = URLUtil.guessFileName(url, contentDisposition, mimetype)
                    val request = DownloadManager.Request(Uri.parse(url)).apply {
                        setMimeType(mimetype)
                        addRequestHeader("User-Agent", userAgent)
                        val cookie = CookieManager.getInstance().getCookie(url)
                        if (!cookie.isNullOrEmpty()) addRequestHeader("Cookie", cookie)
                        setDescription("Downloading file...")
                        setTitle(fileName)
                        setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                        setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
                    }
                    val dm = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
                    dm.enqueue(request)
                    Toast.makeText(this@MainActivity, "Download started", Toast.LENGTH_SHORT).show()
                } catch (e: Exception) {
                    Toast.makeText(this@MainActivity, "Download failed: ${e.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }
        return wv
    }

    /** Returns true when the link was handled outside the WebView (or must be ignored). */
    private fun handleExternal(uri: Uri): Boolean {
        val scheme = uri.scheme?.lowercase() ?: return false
        return when (scheme) {
            "http", "https", "about", "javascript", "data", "blob" -> false
            "tel", "mailto", "sms", "geo", "market" -> {
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, uri))
                } catch (e: Exception) {
                    Toast.makeText(this, "No app found to open this link", Toast.LENGTH_SHORT).show()
                }
                true
            }
            "intent" -> {
                try {
                    val i = Intent.parseUri(uri.toString(), Intent.URI_INTENT_SCHEME)
                    i.addCategory(Intent.CATEGORY_BROWSABLE)
                    i.component = null
                    i.selector = null
                    startActivity(i)
                } catch (e: Exception) {
                    Toast.makeText(this, "No app found to open this link", Toast.LENGTH_SHORT).show()
                }
                true
            }
            else -> true
        }
    }

    private fun loadFromInput() {
        val raw = urlInput.text.toString().trim()
        if (raw.isEmpty()) return

        val finalUrl = when {
            raw.startsWith("http://") || raw.startsWith("https://") -> raw
            !raw.contains(' ') && Patterns.WEB_URL.matcher(raw).matches() -> "https://$raw"
            else -> SEARCH_URL + Uri.encode(raw)
        }

        current?.webView?.loadUrl(finalUrl, PRIVACY_HEADERS)
        urlInput.clearFocus()
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(urlInput.windowToken, 0)
    }

    private fun toggleDesktopMode(tab: Tab) {
        tab.desktop = !tab.desktop
        tab.webView?.let {
            it.settings.userAgentString = if (tab.desktop) DESKTOP_UA else null
            it.reload()
        }
        Toast.makeText(
            this,
            if (tab.desktop) "Desktop site ON" else "Mobile site ON",
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun updateBlocker() {
        Toast.makeText(this, "Updating ad & tracker list...", Toast.LENGTH_SHORT).show()
        Thread {
            val ok = blocker.updateNow()
            runOnUiThread {
                Toast.makeText(
                    this,
                    if (ok) "Blocker list updated" else "Update failed, check your internet",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }.start()
    }

    // ---------------------------------------------------------------- privacy

    /** WebView has a single cookie store, so this clears cookies for all tabs. */
    private fun wipeBrowsingData() {
        val cm = CookieManager.getInstance()
        cm.removeAllCookies(null)
        cm.flush()
        WebStorage.getInstance().deleteAllData()
        for (t in tabs) t.webView?.clearCache(true)
    }

    private fun clearBrowsingData() {
        wipeBrowsingData()
        for (t in tabs) t.webView?.clearHistory()
        Toast.makeText(this, "Browsing data cleared", Toast.LENGTH_SHORT).show()
    }

    companion object {
        private const val HOME = "https://duckduckgo.com"
        private const val SEARCH_URL = "https://duckduckgo.com/?q="
        private const val KEY_URLS = "tab_urls"
        private const val KEY_ACTIVE = "tab_active"
        private const val MAX_BACKGROUND_LIVE = 4
        private const val DESKTOP_UA =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) " +
                "Chrome/124.0.0.0 Safari/537.36"

        private val PRIVACY_HEADERS = mapOf("DNT" to "1", "Sec-GPC" to "1")

        private val NORMAL_COLORS = intArrayOf(
            Color.parseColor("#6D28D9"),
            Color.parseColor("#DB2777"),
            Color.parseColor("#F97316")
        )
        private val PRIVATE_COLORS = intArrayOf(
            Color.parseColor("#0F172A"),
            Color.parseColor("#312E81"),
            Color.parseColor("#581C87")
        )
    }
}

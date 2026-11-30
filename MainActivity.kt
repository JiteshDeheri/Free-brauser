package com.sutraweb.browser

import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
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
import android.webkit.URLUtil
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
import androidx.appcompat.widget.SwitchCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import org.json.JSONObject
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.ContentBlocking
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoRuntimeSettings
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSessionSettings
import org.mozilla.geckoview.GeckoView
import org.mozilla.geckoview.StorageController
import org.mozilla.geckoview.WebResponse

/**
 * SutraWeb - a lightweight browser on Mozilla's GeckoView engine with uBlock Origin built in.
 *
 * Everything lives in this one file on purpose, so the GitHub workflow only needs this file.
 */
class MainActivity : AppCompatActivity() {

    // ------------------------------------------------------------------ model

    private class Tab(
        var session: GeckoSession?,
        var url: String,
        var title: String,
        val isPrivate: Boolean,
        var desktop: Boolean
    ) {
        var canGoBack = false
        var canGoForward = false
        var lastUsed = 0L
        var pendingSelect = false

        fun label(): String = when {
            title.isNotBlank() -> title
            url.isNotBlank() -> url.removePrefix("https://").removePrefix("http://")
            else -> "New tab"
        }
    }

    private lateinit var prefs: SharedPreferences
    private lateinit var runtime: GeckoRuntime
    private lateinit var geckoView: GeckoView

    private lateinit var root: FrameLayout
    private lateinit var mainColumn: LinearLayout
    private lateinit var topBar: LinearLayout
    private lateinit var searchBox: LinearLayout
    private lateinit var bottomBar: LinearLayout
    private lateinit var urlInput: EditText
    private lateinit var goBtn: TextView
    private lateinit var tabCountView: TextView
    private lateinit var progressBar: ProgressBar

    private lateinit var scrim: View
    private lateinit var drawer: LinearLayout
    private lateinit var drawerTabsLabel: TextView
    private lateinit var drawerDesktopLabel: TextView
    private lateinit var drawerStatusLabel: TextView
    private lateinit var drawerHeader: LinearLayout

    private lateinit var settingsPanel: LinearLayout
    private lateinit var settingsHeader: LinearLayout
    private lateinit var settingsContent: LinearLayout

    private val tabs = ArrayList<Tab>()
    private var current: Tab? = null
    private var drawerOpen = false
    private var fullscreen = false
    private var insetTop = 0
    private var insetBottom = 0

    // ------------------------------------------------------------------ lifecycle

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)

        prefs = getSharedPreferences("sutraweb", Context.MODE_PRIVATE)
        runtime = obtainRuntime(applicationContext)

        buildUi()

        val ic = WindowCompat.getInsetsController(window, window.decorView)
        ic?.isAppearanceLightStatusBars = false
        ic?.isAppearanceLightNavigationBars = true

        val savedUrls = savedInstanceState?.getStringArrayList(KEY_URLS)
        if (savedUrls != null && savedUrls.isNotEmpty()) {
            for (u in savedUrls) tabs.add(Tab(null, u, "", false, desktopDefault()))
            val savedActive = savedInstanceState?.getInt(KEY_ACTIVE, 0) ?: 0
            selectTab(tabs[savedActive.coerceIn(0, tabs.size - 1)])
        } else {
            val incoming = if (savedInstanceState == null) {
                intent?.data?.takeIf { it.scheme == "http" || it.scheme == "https" }?.toString()
            } else {
                null
            }
            addTab(false, incoming ?: homeUrl())
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val tab = current
                when {
                    drawerOpen -> closeDrawer()
                    settingsPanel.visibility == View.VISIBLE -> closeSettings()
                    fullscreen -> tab?.session?.exitFullScreen()
                    tab != null && tab.canGoBack -> tab.session?.goBack()
                    tab != null && tabs.size > 1 -> closeTab(tab)
                    else -> finish()
                }
            }
        })
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val data = intent.data
        if (data != null && (data.scheme == "http" || data.scheme == "https")) {
            addTab(false, data.toString())
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        // Private tabs are never saved.
        val normal = tabs.filter { !it.isPrivate }
        outState.putStringArrayList(KEY_URLS, ArrayList(normal.map { it.url }))
        outState.putInt(KEY_ACTIVE, normal.indexOf(current))
    }

    override fun onDestroy() {
        if (geckoView.session != null) geckoView.releaseSession()
        for (t in tabs) {
            t.session?.close()
            t.session = null
        }
        super.onDestroy()
    }

    // ------------------------------------------------------------------ engine

    private fun obtainRuntime(ctx: Context): GeckoRuntime {
        val existing = sRuntime
        if (existing != null) return existing

        val settings = GeckoRuntimeSettings.Builder()
            .javaScriptEnabled(true)
            .aboutConfigEnabled(false)
            .remoteDebuggingEnabled(false)
            .consoleOutput(false)
            .build()
        val rt = GeckoRuntime.create(ctx, settings)
        sRuntime = rt

        // No crash handler and no telemetry delegate are registered, so nothing is reported.
        val cb = rt.settings.contentBlocking
        cb.setEnhancedTrackingProtectionLevel(ContentBlocking.EtpLevel.DEFAULT)
        cb.setCookieBehavior(ContentBlocking.CookieBehavior.ACCEPT_FIRST_PARTY)
        cb.setSafeBrowsing(ContentBlocking.SafeBrowsing.NONE)   // no Google Safe Browsing lookups

        installUblock(rt)
        return rt
    }

    /** uBlock Origin is unpacked into assets/ubo by the build workflow and loaded as built-in. */
    private fun installUblock(rt: GeckoRuntime) {
        try {
            rt.webExtensionController
                .ensureBuiltIn("resource://android/assets/ubo/", UBO_ID)
                .accept({ ext ->
                    uboStatus = "Active"
                    if (ext != null) {
                        rt.webExtensionController.setAllowedInPrivateBrowsing(ext, true)
                    }
                }, { err ->
                    uboStatus = "Failed to load: ${err?.message}"
                })
        } catch (e: Throwable) {
            uboStatus = "Failed to load: ${e.message}"
        }
    }

    private fun createSession(tab: Tab): GeckoSession {
        val st = GeckoSessionSettings.Builder()
            .usePrivateMode(tab.isPrivate)
            .userAgentMode(
                if (tab.desktop) GeckoSessionSettings.USER_AGENT_MODE_DESKTOP
                else GeckoSessionSettings.USER_AGENT_MODE_MOBILE
            )
            .viewportMode(
                if (tab.desktop) GeckoSessionSettings.VIEWPORT_MODE_DESKTOP
                else GeckoSessionSettings.VIEWPORT_MODE_MOBILE
            )
            .build()
        val s = GeckoSession(st)

        s.progressDelegate = object : GeckoSession.ProgressDelegate {
            override fun onPageStart(session: GeckoSession, url: String) {
                tab.url = url
                if (tab.pendingSelect) {
                    tab.pendingSelect = false
                    selectTab(tab)
                    return
                }
                if (tab === current) {
                    if (!urlInput.hasFocus()) urlInput.setText(url)
                    progressBar.progress = 0
                    progressBar.visibility = View.VISIBLE
                }
            }

            override fun onPageStop(session: GeckoSession, success: Boolean) {
                if (tab === current) progressBar.visibility = View.GONE
            }

            override fun onProgressChange(session: GeckoSession, progress: Int) {
                if (tab !== current) return
                progressBar.progress = progress
                progressBar.visibility = if (progress in 1..99) View.VISIBLE else View.GONE
            }
        }

        s.contentDelegate = object : GeckoSession.ContentDelegate {
            override fun onTitleChange(session: GeckoSession, title: String?) {
                tab.title = title ?: ""
            }

            override fun onFullScreen(session: GeckoSession, fullScreen: Boolean) {
                if (tab === current) setFullscreen(fullScreen)
            }

            override fun onExternalResponse(session: GeckoSession, response: WebResponse) {
                startDownload(response.uri, response.headers)
            }

            override fun onCrash(session: GeckoSession) {
                Toast.makeText(this@MainActivity, "Tab crashed, reloading", Toast.LENGTH_SHORT).show()
                recoverTab(tab)
            }

            override fun onKill(session: GeckoSession) {
                recoverTab(tab)
            }
        }

        s.navigationDelegate = object : GeckoSession.NavigationDelegate {
            override fun onCanGoBack(session: GeckoSession, canGoBack: Boolean) {
                tab.canGoBack = canGoBack
            }

            override fun onCanGoForward(session: GeckoSession, canGoForward: Boolean) {
                tab.canGoForward = canGoForward
            }

            override fun onLoadRequest(
                session: GeckoSession,
                request: GeckoSession.NavigationDelegate.LoadRequest
            ): GeckoResult<AllowOrDeny>? {
                val uri = request.uri
                if (handleExternal(uri)) return GeckoResult.fromValue(AllowOrDeny.DENY)
                tab.url = uri
                if (tab === current && !urlInput.hasFocus()) urlInput.setText(uri)
                return null
            }

            override fun onNewSession(session: GeckoSession, uri: String): GeckoResult<GeckoSession>? {
                // Links that open a new window become a new tab. It is shown once it starts loading.
                val newTab = Tab(null, uri, "", tab.isPrivate, tab.desktop)
                newTab.pendingSelect = true
                val ns = createSession(newTab)
                newTab.session = ns
                tabs.add(newTab)
                updateTabCount()
                return GeckoResult.fromValue(ns)
            }
        }
        return s
    }

    private fun ensureSession(tab: Tab): GeckoSession {
        var s = tab.session
        if (s == null) {
            s = createSession(tab)
            tab.session = s
            s.open(runtime)
            if (tab.url.isNotEmpty()) s.loadUri(tab.url)
        }
        return s
    }

    /** Re-creates a tab whose content process crashed or was killed. */
    private fun recoverTab(tab: Tab) {
        val s = tab.session
        if (s != null && geckoView.session === s) geckoView.releaseSession()
        tab.session = null
        if (tab === current) selectTab(tab)
    }

    /** True when the link was handled outside the browser (or must be ignored). */
    private fun handleExternal(url: String): Boolean {
        val uri = Uri.parse(url)
        val scheme = uri.scheme?.lowercase() ?: return false
        return when (scheme) {
            "http", "https", "about", "moz-extension", "view-source", "data", "blob", "javascript" -> false
            "tel", "mailto", "sms", "geo", "market" -> {
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, uri))
                } catch (e: Exception) {
                    toast("No app found to open this link")
                }
                true
            }
            "intent" -> {
                try {
                    val i = Intent.parseUri(url, Intent.URI_INTENT_SCHEME)
                    i.addCategory(Intent.CATEGORY_BROWSABLE)
                    i.component = null
                    i.selector = null
                    startActivity(i)
                } catch (e: Exception) {
                    toast("No app found to open this link")
                }
                true
            }
            else -> true
        }
    }

    private fun startDownload(url: String, headers: Map<String, String>?) {
        if (!(url.startsWith("http://") || url.startsWith("https://"))) {
            toast("This download type is not supported")
            return
        }
        try {
            val disposition = headers?.entries
                ?.firstOrNull { it.key.equals("content-disposition", true) }?.value
            val mime = headers?.entries
                ?.firstOrNull { it.key.equals("content-type", true) }?.value
            val fileName = URLUtil.guessFileName(url, disposition, mime)
            val request = DownloadManager.Request(Uri.parse(url)).apply {
                if (mime != null) setMimeType(mime)
                setTitle(fileName)
                setDescription("SutraWeb download")
                setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
            }
            val dm = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            dm.enqueue(request)
            toast("Download started")
        } catch (e: Exception) {
            toast("Download failed: ${e.message}")
        }
    }

    // ------------------------------------------------------------------ tabs

    private fun addTab(isPrivate: Boolean, url: String?): Tab {
        val tab = Tab(null, url ?: "", "", isPrivate, desktopDefault())
        tabs.add(tab)
        selectTab(tab)
        return tab
    }

    private fun selectTab(tab: Tab) {
        val old = current
        if (old != null && old !== tab) old.session?.setActive(false)
        current = tab
        tab.lastUsed = SystemClock.elapsedRealtime()

        val s = ensureSession(tab)
        if (geckoView.session !== s) {
            if (geckoView.session != null) geckoView.releaseSession()
            geckoView.setSession(s)
        }
        s.setActive(true)

        urlInput.clearFocus()
        urlInput.setText(tab.url)
        updateUiForTab(tab)
        trimBackgroundTabs()
    }

    /** Old phones: only a couple of background tabs keep their engine session alive. */
    private fun trimBackgroundTabs() {
        val live = tabs.filter {
            it.session != null && it !== current && !it.pendingSelect && !it.isPrivate
        }
        if (live.size > MAX_BACKGROUND_LIVE) {
            live.sortedBy { it.lastUsed }
                .take(live.size - MAX_BACKGROUND_LIVE)
                .forEach { discard(it) }
        }
    }

    private fun discard(tab: Tab) {
        tab.session?.close()
        tab.session = null
    }

    private fun closeTab(tab: Tab) {
        val idx = tabs.indexOf(tab)
        if (idx < 0) return
        tabs.removeAt(idx)
        val s = tab.session
        if (s != null && geckoView.session === s) geckoView.releaseSession()
        s?.close()
        tab.session = null

        if (tabs.isEmpty()) {
            current = null
            addTab(false, homeUrl())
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
            .setPositiveButton("+ New tab") { _, _ -> addTab(false, homeUrl()) }
            .setNeutralButton("+ Private") { _, _ -> addTab(true, homeUrl()) }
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

    // ------------------------------------------------------------------ actions

    private fun loadFromInput() {
        val raw = urlInput.text.toString().trim()
        if (raw.isEmpty()) return
        val finalUrl = when {
            raw.startsWith("http://") || raw.startsWith("https://") -> raw
            !raw.contains(' ') && Patterns.WEB_URL.matcher(raw).matches() -> "https://$raw"
            else -> 
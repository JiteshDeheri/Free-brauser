package com.example.geckobrowser // अपने प्रोजेक्ट का पैकेज नाम यहाँ लिखें

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import org.mozilla.geckoview.ContentBlocking
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoRuntimeSettings
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSessionSettings
import org.mozilla.geckoview.GeckoView

/**
 * Pure Mozilla Gecko Engine Browser (Single-File Edition)
 * No Android WebView used. 100% GeckoView.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var geckoView: GeckoView
    private lateinit var geckoSession: GeckoSession
    private lateinit var urlInput: EditText
    private lateinit var progressBar: ProgressBar
    private lateinit var btnBack: ImageButton
    private lateinit var btnForward: ImageButton
    private lateinit var btnReload: ImageButton
    private lateinit var btnDesktop: ImageButton

    private var canGoBack = false
    private var canGoForward = false
    private var isDesktop = false
    private var isLoading = false

    companion object {
        @Volatile
        private var runtime: GeckoRuntime? = null

        fun getGeckoRuntime(activity: AppCompatActivity): GeckoRuntime {
            return runtime ?: synchronized(this) {
                runtime ?: buildGeckoRuntime(activity).also { runtime = it }
            }
        }

        private fun buildGeckoRuntime(activity: AppCompatActivity): GeckoRuntime {
            val blockingSettings = ContentBlocking.Settings.Builder()
                .antiTracking(ContentBlocking.AntiTracking.STRICT)
                .safeBrowsing(ContentBlocking.SafeBrowsing.DEFAULT)
                .cookieBehavior(ContentBlocking.CookieBehavior.ACCEPT_NON_TRACKERS)
                .build()

            val runtimeSettings = GeckoRuntimeSettings.Builder()
                .contentBlocking(blockingSettings)
                .javaScriptEnabled(true)
                .automaticFontSizeAdjustment(true)
                .build()

            return GeckoRuntime.create(activity.applicationContext, runtimeSettings)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // पूरा UI बिना XML के सीधे कोड से बनाएं
        setContentView(createSingleFileLayout())

        // Gecko Engine चालू करें
        startGeckoEngine()
        setupListeners()
        setupBackNavigation()
    }

    private fun createSingleFileLayout(): LinearLayout {
        val d = resources.displayMetrics.density
        fun dp(v: Int): Int = (v * d).toInt()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.WHITE)
            layoutParams = ViewGroup.LayoutParams(-1, -1)
        }

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#F1F3F4"))
            elevation = dp(4).toFloat()
            setPadding(dp(6), dp(6), dp(6), dp(6))
            layoutParams = LinearLayout.LayoutParams(-1, dp(56))
        }

        btnBack = makeIconButton(android.R.drawable.ic_media_previous, "Back", dp(38))
        btnForward = makeIconButton(android.R.drawable.ic_media_next, "Forward", dp(38))

        val urlBoxBg = GradientDrawable().apply {
            setColor(Color.WHITE)
            cornerRadius = dp(20).toFloat()
            setStroke(dp(1), Color.parseColor("#DADCE0"))
        }

        urlInput = EditText(this).apply {
            hint = "Search or type URL"
            imeOptions = EditorInfo.IME_ACTION_GO
            inputType = InputType.TYPE_TEXT_VARIATION_URI
            maxLines = 1
            isSingleLine = true
            textSize = 14f
            setSelectAllOnFocus(true)
            setTextColor(Color.BLACK)
            setHintTextColor(Color.GRAY)
            background = urlBoxBg
            setPadding(dp(14), dp(8), dp(14), dp(8))
            layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f).apply {
                setMargins(dp(4), 0, dp(4), 0)
            }
        }

        btnReload = makeIconButton(android.R.drawable.ic_popup_sync, "Reload", dp(38))
        btnDesktop = makeIconButton(android.R.drawable.ic_menu_view, "Desktop Mode", dp(38)).apply {
            alpha = 0.5f
        }

        topBar.addView(btnBack)
        topBar.addView(btnForward)
        topBar.addView(urlInput)
        topBar.addView(btnReload)
        topBar.addView(btnDesktop)

        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(-1, dp(3))
        }

        geckoView = GeckoView(this).apply {
            layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
        }

        root.addView(topBar)
        root.addView(progressBar)
        root.addView(geckoView)

        return root
    }

    private fun makeIconButton(icon: Int, desc: String, size: Int): ImageButton {
        return ImageButton(this).apply {
            setImageResource(icon)
            setBackgroundColor(Color.TRANSPARENT)
            contentDescription = desc
            layoutParams = LinearLayout.LayoutParams(size, size)
        }
    }

    private fun startGeckoEngine() {
        val settings = GeckoSessionSettings.Builder()
            .useTrackingProtection(true)
            .userAgentMode(GeckoSessionSettings.USER_AGENT_MODE_MOBILE)
            .viewportMode(GeckoSessionSettings.VIEWPORT_MODE_MOBILE)
            .build()

        geckoSession = GeckoSession(settings)

        geckoSession.progressDelegate = object : GeckoSession.ProgressDelegate {
            override fun onProgressChange(session: GeckoSession, progress: Int) {
                progressBar.progress = progress
                if (progress in 1..99) {
                    isLoading = true
                    progressBar.visibility = View.VISIBLE
                    btnReload.setImageResource(android.R.drawable.ic_menu_close_clear_cancel)
                } else {
                    isLoading = false
                    progressBar.visibility = View.GONE
                    btnReload.setImageResource(android.R.drawable.ic_popup_sync)
                }
            }
        }

        geckoSession.navigationDelegate = object : GeckoSession.NavigationDelegate {
            override fun onLocationChange(
                session: GeckoSession,
                url: String?,
                perms: MutableList<GeckoSession.PermissionDelegate.ContentPermission>
            ) {
                if (!url.isNullOrEmpty() && !urlInput.hasFocus()) {
                    urlInput.setText(url)
                }
            }

            override fun onCanGoBack(session: GeckoSession, canGoBack: Boolean) {
                this@MainActivity.canGoBack = canGoBack
                btnBack.isEnabled = canGoBack
                btnBack.alpha = if (canGoBack) 1.0f else 0.35f
            }

            override fun onCanGoForward(session: GeckoSession, canGoForward: Boolean) {
                this@MainActivity.canGoForward = canGoForward
                btnForward.isEnabled = canGoForward
                btnForward.alpha = if (canGoForward) 1.0f else 0.35f
            }

            override fun onNewSession(
                session: GeckoSession,
                uri: String
            ): GeckoResult<GeckoSession>? {
                session.loadUri(uri)
                return null
            }
        }

        geckoSession.open(getGeckoRuntime(this))
        geckoView.setSession(geckoSession)
        loadUrl("https://google.com")
    }

    private fun setupListeners() {
        urlInput.setOnEditorActionListener { v, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_DONE) {
                loadUrl(v.text.toString())
                val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
                imm.hideSoftInputFromWindow(urlInput.windowToken, 0)
                urlInput.clearFocus()
                true
            } else false
        }

        btnBack.setOnClickListener { if (canGoBack) geckoSession.goBack() }
        btnForward.setOnClickListener { if (canGoForward) geckoSession.goForward() }
        btnReload.setOnClickListener { if (isLoading) geckoSession.stop() else geckoSession.reload() }

        btnDesktop.setOnClickListener {
            isDesktop = !isDesktop
            geckoSession.settings.userAgentMode = if (isDesktop)
                GeckoSessionSettings.USER_AGENT_MODE_DESKTOP else GeckoSessionSettings.USER_AGENT_MODE_MOBILE
            geckoSession.settings.viewportMode = if (isDesktop)
                GeckoSessionSettings.VIEWPORT_MODE_DESKTOP else GeckoSessionSettings.VIEWPORT_MODE_MOBILE
            btnDesktop.alpha = if (isDesktop) 1.0f else 0.5f
            Toast.makeText(this, if (isDesktop) "Desktop Mode" else "Mobile Mode", Toast.LENGTH_SHORT).show()
            geckoSession.reload()
        }
    }

    private fun loadUrl(text: String) {
        val q = text.trim()
        if (q.isEmpty()) return
        val url = when {

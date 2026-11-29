package com.example.geckobrowser // अपना पैकेज नाम यहाँ डालें

import android.app.AlertDialog
import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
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
 * INSTA-GECKO PRO BROWSER (100% Pure Mozilla Gecko Engine - Single File)
 * Features: Multi-Tabs, Incognito Mode, Bookmarks, History, Downloads, Desktop Mode, Insta Gradient UI
 */
class MainActivity : AppCompatActivity() {

    // ब्राउज़र टैब डेटा मॉडल
    data class BrowserTab(
        val id: Long = System.currentTimeMillis(),
        val session: GeckoSession,
        var title: String = "New Tab",
        var url: String = "https://google.com",
        var isPrivate: Boolean = false,
        var canGoBack: Boolean = false,
        var canGoForward: Boolean = false
    )

    private lateinit var geckoView: GeckoView
    private lateinit var topHeaderLayout: LinearLayout
    private lateinit var urlInput: EditText
    private lateinit var progressBar: ProgressBar
    private lateinit var tabCountBadge: TextView
    private lateinit var btnBack: TextView
    private lateinit var btnForward: TextView
    private lateinit var btnBookmark: TextView
    private lateinit var btnReload: TextView
    private lateinit var btnMenu: TextView
    private lateinit var btnHome: TextView

    private val tabsList = mutableListOf<BrowserTab>()
    private var activeTabIndex = -1
    private var isDesktopMode = false
    private var isPageLoading = false

    // मेमोरी में Bookmarks और History
    private val bookmarks = mutableListOf(
        Pair("Google", "https://google.com"),
        Pair("YouTube", "https://youtube.com"),
        Pair("Instagram", "https://instagram.com"),
        Pair("GitHub", "https://github.com"),
        Pair("Wikipedia", "https://wikipedia.org")
    )
    private val browsingHistory = mutableListOf<Pair<String, String>>()

    companion object {
        @Volatile
        private var geckoRuntime: GeckoRuntime? = null

        fun getRuntime(context: Context): GeckoRuntime {
            return geckoRuntime ?: synchronized(this) {
                geckoRuntime ?: createRuntime(context).also { geckoRuntime = it }
            }
        }

        private fun createRuntime(context: Context): GeckoRuntime {
            val contentBlocking = ContentBlocking.Settings.Builder()
                .antiTracking(ContentBlocking.AntiTracking.STRICT)
                .safeBrowsing(ContentBlocking.SafeBrowsing.DEFAULT)
                .cookieBehavior(ContentBlocking.CookieBehavior.ACCEPT_NON_TRACKERS)
                .build()

            val settings = GeckoRuntimeSettings.Builder()
                .contentBlocking(contentBlocking)
                .javaScriptEnabled(true)
                .automaticFontSizeAdjustment(true)
                .build()

            return GeckoRuntime.create(context.applicationContext, settings)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // 1. Instagram कलरफुल थीम वाला UI बनाएं
        setContentView(buildInstagramThemeUI())

        // 2. पहला टैब खोलें
        createNewTab("https://google.com", isPrivate = false)

        // 3. कंट्रोल और बैक बटन सेट करें
        setupControls()
        setupBackNavigation()
    }

    // Instagram ग्रेडिएंट बैकग्राउंड बनाने का हेल्पर
    private fun getInstaGradient(isPrivate: Boolean): GradientDrawable {
        return if (isPrivate) {
            GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.parseColor("#141E30"), Color.parseColor("#243B55"))
            )
        } else {
            GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(
                    Color.parseColor("#F58529"), // Insta Orange
                    Color.parseColor("#DD2A7B"), // Insta Pink
                    Color.parseColor("#8134AF"), // Insta Purple
                    Color.parseColor("#515BD4")  // Insta Blue
                )
            )
        }
    }

    private fun buildInstagramThemeUI(): LinearLayout {
        val d = resources.displayMetrics.density
        fun dp(v: Int): Int = (v * d).toInt()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.WHITE)
            layoutParams = ViewGroup.LayoutParams(-1, -1)
        }

        // 1. TOP INSTAGRAM GRADIENT HEADER
        topHeaderLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = getInstaGradient(false)
            elevation = dp(6).toFloat()
            setPadding(dp(8), dp(8), dp(8), dp(8))
            layoutParams = LinearLayout.LayoutParams(-1, -2)
        }

        // URL बार + रिलोड + बुकमार्क रो
        val searchRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(-1, dp(46))
        }

        val urlPillBg = GradientDrawable().apply {
            setColor(Color.parseColor("#F2FFFFFF"))
            cornerRadius = dp(24).toFloat()
        }

        urlInput = EditText(this).apply {
            hint = "Search Google or type URL..."
            imeOptions = EditorInfo.IME_ACTION_GO
            inputType = InputType.TYPE_TEXT_VARIATION_URI
            maxLines = 1
            isSingleLine = true
            textSize = 14f
            setSelectAllOnFocus(true)
            setTextColor(Color.parseColor("#1C1E21"))
            setHintTextColor(Color.parseColor("#65676B"))
            background = urlPillBg
            setPadding(dp(16), dp(8), dp(16), dp(8))
            layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f).apply {
                setMargins(dp(4), 0, dp(6), 0)
            }
        }

        btnBookmark = createEmojiButton("☆", dp(38))
        btnReload = createEmojiButton("↻", dp(38))

        searchRow.addView(urlInput)
        searchRow.addView(btnBookmark)
        searchRow.addView(btnReload)

        // क्विक स्पीड-डायल चिप्स (Google, YouTube, Insta, GitHub)
        val quickScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = dp(6)
            }
        }
        val quickRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val quickSites = listOf(
            "🔥 Google" to "https://google.com",
            "▶️ YouTube" to "https://youtube.com",
            "📸 Instagram" to "https://instagram.com",
            "💻 GitHub" to "https://github.com",
            "📰 News" to "https://google.com"
        )
        for ((label, siteUrl) in quickSites) {
            val chip = TextView(this).apply {
                text = label
                textSize = 12f
                setTextColor(Color.WHITE)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(12), dp(4), dp(12), dp(4))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#33FFFFFF"))
                    cornerRadius = dp(16).toFloat()
                }
                layoutParams = LinearLayout.LayoutParams(-2, -2).apply {
                    rightMargin = dp(6)
                }
                setOnClickListener { loadUrlInCurrentTab(siteUrl) }
            }
            quickRow.addView(chip)
        }
        quickScroll.addView(quickRow)

        topHeaderLayout.addView(searchRow)
        topHeaderLayout.addView(quickScroll)

        // 2. COLORFUL PROGRESS BAR
        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            visibility = View.GONE
            progressDrawable.setColorFilter(
                Color.parseColor("#DD2A7B"),
                android.graphics.PorterDuff.Mode.SRC_IN
            )
            layoutParams = LinearLayout.LayoutParams(-1, dp(4))
        }

        // 3. PURE MOZILLA GECKOVIEW ENGINE
        geckoView = GeckoView(this).apply {
            layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
        }

        // 4. BOTTOM NAVIGATION BAR
        val bottomBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#FAFAFA"))
            elevation = dp(8).toFloat()
            setPadding(dp(4), dp(4), dp(4), dp(4))
            layoutParams = LinearLayout.LayoutParams(-1, dp(52))
        }

        btnBack = createBottomNavItem("◀", dp(44))
        btnForward = createBottomNavItem("▶", dp(44))
        btnHome = createBottomNavItem("🏠", dp(44))

        // टैब काउंटर बॉक्स
        tabCountBadge = TextView(this).apply {

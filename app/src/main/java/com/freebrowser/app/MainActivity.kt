package com.freebrowser.app

import android.app.*
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.*
import android.view.ContextThemeWrapper
import org.mozilla.geckoview.*

class Tab(val private: Boolean, var url: String) { var session: GeckoSession? = null; var title = ""; var canBack = false }

class MainActivity : Activity() {
  companion object { private var rt: GeckoRuntime? = null }
  private val runtime get() = rt!!
  private val tabs = mutableListOf<Tab>()
  private val recent = mutableListOf<Tab>()
  private var cur: Tab? = null
  private lateinit var view: GeckoView
  private lateinit var bar: EditText
  private lateinit var progress: ProgressBar
  private lateinit var count: Button
  private var ublock = "install ho raha hai / nahi hua"
  private val prefs by lazy { getSharedPreferences("s", MODE_PRIVATE) }
  private val home = "resource://android/assets/home.html"
  private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()

  override fun onCreate(state: Bundle?) {
    super.onCreate(state)
    if (rt == null) {
      val cb = ContentBlocking.Settings.Builder()
        .antiTracking(ContentBlocking.AntiTracking.STRICT)
        .cookieBehavior(ContentBlocking.CookieBehavior.ACCEPT_NON_TRACKERS)
        .safeBrowsing(if (prefs.getBoolean("safe", false)) ContentBlocking.SafeBrowsing.DEFAULT else ContentBlocking.SafeBrowsing.NONE)
        .build()
      rt = GeckoRuntime.create(applicationContext, GeckoRuntimeSettings.Builder().contentBlocking(cb).build())
    }
    buildUi()
    setupUblock()
    newTab(false, safe(intent?.data) ?: home)
  }

  private fun safe(u: Uri?) = u?.takeIf { it.scheme == "http" || it.scheme == "https" }?.toString()
  override fun onNewIntent(i: Intent) { super.onNewIntent(i); safe(i.data)?.let { newTab(false, it) } }

  private fun icon(res: Int, act: (View) -> Unit) = ImageButton(this).apply {
    setImageResource(res); setBackgroundColor(Color.TRANSPARENT); setPadding(dp(6), dp(6), dp(6), dp(6))
    scaleType = ImageView.ScaleType.FIT_CENTER
    setOnClickListener { act(it) }
  }
  private fun round(fill: String, r: Int) = GradientDrawable().apply {
    setColor(Color.parseColor(fill)); cornerRadius = dp(r).toFloat(); setStroke(dp(1), Color.parseColor("#5A48C8"))
  }

  private fun buildUi() {
    window.statusBarColor = Color.parseColor("#0B0A1C")
    window.navigationBarColor = Color.parseColor("#0B0A1C")
    view = GeckoView(this)
    bar = EditText(this).apply {
      setSingleLine(); hint = "Search or enter address"; textSize = 14f
      setTextColor(Color.WHITE); setHintTextColor(Color.parseColor("#8F8BB0"))
      background = round("#14122A", 20); setPadding(dp(14), 0, dp(14), 0)
      inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
      imeOptions = EditorInfo.IME_ACTION_GO; setSelectAllOnFocus(true)
      setOnEditorActionListener { _, _, _ -> load(text.toString()); clearFocus(); true }
    }
    progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { visibility = View.INVISIBLE }
    count = Button(this).apply {
      textSize = 12f; setTextColor(Color.WHITE); background = round("#1F1D36", 6)
      minWidth = 0; minimumWidth = 0; minHeight = 0; minimumHeight = 0; setPadding(0, 0, 0, 0)
      setOnClickListener { showTabs() }
    }
    val top = LinearLayout(this).apply {
      gravity = Gravity.CENTER_VERTICAL; setBackgroundColor(Color.parseColor("#1F1D36")); setPadding(dp(2), dp(7), dp(2), dp(7))
      addView(icon(R.drawable.ic_back) { cur?.session?.goBack() }, dp(34), dp(38))
      addView(icon(R.drawable.ic_fwd) { cur?.session?.goForward() }, dp(34), dp(38))
      addView(icon(R.drawable.ic_reload) { cur?.session?.reload() }, dp(34), dp(38))
      addView(icon(R.drawable.ic_home) { load(home) }, dp(34), dp(38))
      addView(bar, LinearLayout.LayoutParams(0, dp(40), 1f).apply { setMargins(dp(2), 0, dp(6), 0) })
      addView(count, dp(26), dp(26))
      addView(icon(R.drawable.ic_more) { showMenu(it) }, dp(34), dp(38))
    }
    setContentView(LinearLayout(this).apply {
      orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.parseColor("#0B0A1C"))
      addView(top); addView(progress, -1, dp(2)); addView(view, LinearLayout.LayoutParams(-1, 0, 1f))
    })
  }

  private fun showMenu(anchor: View) {
    val m = PopupMenu(ContextThemeWrapper(this, android.R.style.Theme_Material), anchor)
    val items = listOf<Pair<String, () -> Unit>>(
      "New tab" to { newTab(false, home) },
      "New private tab" to { newTab(true, home) },
      "Tabs (${tabs.size})" to { showTabs() },
      "Close this tab" to { cur?.let { close(it) } },
      (if (desktop) "Desktop site  ✓" else "Desktop site") to { toggleDesktop() },
      "Share link" to {
        cur?.url?.takeIf { it != home }?.let {
          startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, it), "Share"))
        }
      },
      "Settings" to { showSettings() }
    )
    items.forEachIndexed { i, x -> m.menu.add(0, i, i, x.first) }
    m.setOnMenuItemClickListener { items[it.itemId].second(); true }
    m.show()
  }

  private fun load(input: String) {
    val s = input.trim()
    if (s.isEmpty()) return
    val url = when {
      s == home || s.startsWith("https://") || s.startsWith("http://") -> s
      !s.contains(' ') && s.contains('.') && !s.contains(':') -> "https://$s"
      else -> "https://duckduckgo.com/?q=" + Uri.encode(s)
    }
    cur?.session?.loadUri(url)
  }

  private fun makeSession(tab: Tab): GeckoSession {
    val s = GeckoSession(GeckoSessionSettings.Builder().usePrivateMode(tab.private).useTrackingProtection(true).build())
    applyMode(s)
    s.navigationDelegate = object : GeckoSession.NavigationDelegate {
      override fun onLocationChange(session: GeckoSession, url: String?, perms: MutableList<GeckoSession.PermissionDelegate.ContentPermission>, hasUserGesture: Boolean) {
        tab.url = url ?: return
        if (tab == cur) bar.setText(if (url == home) "" else url)
      }
      override fun onCanGoBack(session: GeckoSession, canGoBack: Boolean) { tab.canBack = canGoBack }
      override fun onNewSession(session: GeckoSession, uri: String): GeckoResult<GeckoSession> {
        val t = Tab(tab.private, uri); val child = makeSession(t)
        t.session = child; tabs.add(t)
        view.post { select(t) }
        return GeckoResult.fromValue(child)
      }
    }
    s.progressDelegate = object : GeckoSession.ProgressDelegate {
      override fun onProgressChange(session: GeckoSession, p: Int) {
        if (tab == cur) { progress.progress = p; progress.visibility = if (p < 100) View.VISIBLE else View.INVISIBLE }
      }
    }
    s.contentDelegate = object : GeckoSession.ContentDelegate {
      override fun onTitleChange(session: GeckoSession, title: String?) { tab.title = title ?: "" }
      override fun onCrash(session: GeckoSession) { drop(tab); if (tab == cur) { cur = null; select(tab) } }
      override fun onKill(session: GeckoSession) { onCrash(session) }
    }
    return s
  }

  private val desktop get() = prefs.getBoolean("desktop", false)
  private fun applyMode(s: GeckoSession) {
    s.settings.userAgentMode = if (desktop) GeckoSessionSettings.USER_AGENT_MODE_DESKTOP else GeckoSessionSettings.USER_AGENT_MODE_MOBILE
    s.settings.viewportMode = if (desktop) GeckoSessionSettings.VIEWPORT_MODE_DESKTOP else GeckoSessionSettings.VIEWPORT_MODE_MOBILE
  }
  private fun toggleDesktop() {
    prefs.edit().putBoolean("desktop", !desktop).apply()
    tabs.forEach { t -> t.session?.let { applyMode(it) } }
    cur?.session?.reload()
    Toast.makeText(this, if (desktop) "Desktop mode ON" else "Desktop mode OFF", Toast.LENGTH_SHORT).show()
  }

  private fun newTab(private: Boolean, url: String) { val t = Tab(private, url); tabs.add(t); select(t) }
  private fun drop(t: Tab) { t.session?.close(); t.session = null; t.canBack = false; recent.remove(t) }

  private fun select(t: Tab) {
    cur?.session?.setActive(false)
    view.releaseSession()
    cur = t
    val s = t.session ?: makeSession(t).also { t.session = it }
    if (!s.isOpen) { s.open(runtime); s.loadUri(t.url) }
    view.setSession(s); s.setActive(true)
    bar.setText(if (t.url == home) "" else t.url); count.text = tabs.size.toString()
    // purane phone ke liye: sirf 3 tab memory mein
    recent.remove(t); recent.add(t)
    while (recent.size > 3) drop(recent.first())
  }

  private fun close(t: Tab) {
    if (t == cur) { view.releaseSession(); cur = null }
    drop(t); tabs.remove(t)
    if (tabs.isEmpty()) newTab(false, home) else if (cur == null) select(tabs.last()) else count.text = tabs.size.toString()
  }

  private fun showTabs() {
    val names = tabs.map { (if (it.private) "🕶 " else "") + it.title.ifEmpty { it.url } }.toTypedArray()
    AlertDialog.Builder(this).setTitle("Tabs (${tabs.size})")
      .setItems(names) { _, i -> select(tabs[i]) }
      .setPositiveButton("Naya") { _, _ -> newTab(false, home) }
      .setNegativeButton("Current band") { _, _ -> cur?.let { close(it) } }
      .setNeutralButton("Private band") { _, _ -> tabs.filter { it.private }.forEach { close(it) } }
      .show()
  }

  private fun setupUblock() {
    val c = runtime.webExtensionController
    c.promptDelegate = object : WebExtensionController.PromptDelegate {
      override fun onInstallPromptRequest(extension: WebExtension, permissions: Array<String>, origins: Array<String>, dataCollectionPermissions: Array<String>): GeckoResult<WebExtension.PermissionPromptResponse> {
        val ok = extension.id == "uBlock0@raymondhill.net"
        return GeckoResult.fromValue(WebExtension.PermissionPromptResponse(ok, ok, false))
      }
    }
    c.list().accept { list ->
      val old = list?.firstOrNull { it.id == "uBlock0@raymondhill.net" }
      if (old != null) {
        ublock = "chalu, v${old.metaData.version}"
        c.update(old).accept { n -> if (n != null) ublock = "update hua, v${n.metaData.version}" }
      } else {
        c.install("https://addons.mozilla.org/firefox/downloads/latest/ublock-origin/latest.xpi").accept(
          { e -> ublock = "chalu, v${e?.metaData?.version}"; cur?.session?.reload() },
          { ublock = "install fail (internet check karke app dobara kholo)" })
      }
    }
  }

  private fun showSettings() {
    val safeOn = prefs.getBoolean("safe", false)
    AlertDialog.Builder(this).setTitle("SutraWeb Settings")
      .setMessage("Version 1.2\nEngine: GeckoView (Mozilla)\nuBlock Origin: $ublock\nTracking protection: Strict\nSearch: DuckDuckGo\nTabs: ${tabs.size}\nDesktop mode: ${if (desktop) "ON" else "OFF"}\nSafe Browsing (Google): ${if (safeOn) "ON" else "OFF"}\n\nSafe Browsing khatarnak sites se bachata hai, par Google ki service use karta hai. Badlav app restart ke baad lagega.")
      .setPositiveButton("OK", null)
      .setNeutralButton(if (safeOn) "Safe Browsing OFF" else "Safe Browsing ON") { _, _ -> prefs.edit().putBoolean("safe", !safeOn).apply() }
      .setNegativeButton("Data saaf karo") { _, _ -> runtime.storageController.clearData(StorageController.ClearFlags.ALL) }
      .show()
  }

  @Deprecated("Deprecated in Java")
  override fun onBackPressed() {
    val t = cur
    when {
      t?.canBack == true -> t.session?.goBack()
      tabs.size > 1 && t != null -> close(t)
      else -> super.onBackPressed()
    }
  }
}

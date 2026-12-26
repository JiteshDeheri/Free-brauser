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
import org.mozilla.geckoview.*

class Tab(val private: Boolean, var url: String) { var session: GeckoSession? = null; var title = ""; var canBack = false; var playing = false; var media: MediaSession? = null }

class SafeView(c: android.content.Context) : GeckoView(c) {
  var incognito = false
  override fun onCreateInputConnection(o: EditorInfo): android.view.inputmethod.InputConnection? {
    val ic = super.onCreateInputConnection(o)
    if (incognito) o.imeOptions = o.imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
    return ic
  }
}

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
    runtime.webExtensionController.ensureBuiltIn("resource://android/assets/bg/", "bg@sutraweb")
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
    colors = intArrayOf(Color.parseColor(fill), Color.parseColor("#0E1030")); orientation = GradientDrawable.Orientation.TL_BR
    cornerRadius = dp(r).toFloat(); setStroke(dp(1), Color.parseColor("#2FD8FF"))
  }

  private fun buildUi() {
    window.statusBarColor = Color.parseColor("#0B0A1C")
    window.navigationBarColor = Color.parseColor("#0B0A1C")
    view = SafeView(this)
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
      gravity = Gravity.CENTER_VERTICAL; background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(Color.parseColor("#0B0A1C"), Color.parseColor("#241A5E"), Color.parseColor("#0B2A45"))); setPadding(dp(2), dp(7), dp(2), dp(7))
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
      addView(top); addView(View(this@MainActivity).apply { setBackgroundColor(Color.parseColor("#2FD8FF")) }, -1, dp(1)); addView(progress, -1, dp(2)); addView(view, LinearLayout.LayoutParams(-1, 0, 1f))
    })
  }

  private fun showMenu(anchor: View) {
    val d = Dialog(this, android.R.style.Theme_Material_Dialog_NoActionBar)
    val sheet = LinearLayout(this).apply {
      orientation = LinearLayout.VERTICAL; background = round("#15132B", 28); setPadding(dp(10), dp(16), dp(10), dp(10))
    }
    val items = listOf<Triple<String, String, () -> Unit>>(
      Triple("+", "New tab", { newTab(false, home) }),
      Triple("X", "Private", { newTab(true, home) }),
      Triple("\u25A6", "Tabs ${tabs.size}", { showTabs() }),
      Triple("\u2715", "Close tab", { cur?.let { close(it) } }),
      Triple("\u25AD", if (desktop) "Desktop ON" else "Desktop", { toggleDesktop() }),
      Triple("\u2197", "Share", {
        cur?.url?.takeIf { !it.startsWith(home) }?.let {
          startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, it), "Share"))
        }
      }),
      Triple("\u2328", if (safeKeys) "Safe keys ON" else "Safe keys", {
        prefs.edit().putBoolean("keys", !safeKeys).apply(); applyKeyboard()
        Toast.makeText(this, if (safeKeys) "Incognito keyboard: sabhi tabs" else "Incognito keyboard: sirf private", Toast.LENGTH_SHORT).show()
      }),
      Triple("\u2699", "Settings", { showSettings() })
    )
    items.chunked(3).forEach { three ->
      val row = LinearLayout(this)
      three.forEach { (sym, name, act) ->
        val cell = LinearLayout(this).apply {
          orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; background = round("#221F45", 20)
          setOnClickListener { d.dismiss(); act() }
          addView(label(sym, 24f, "#A895FF").apply { gravity = Gravity.CENTER })
          addView(label(name, 12f).apply { gravity = Gravity.CENTER })
        }
        row.addView(cell, LinearLayout.LayoutParams(0, dp(84), 1f).apply { setMargins(dp(5), dp(5), dp(5), dp(5)) })
      }
      repeat(3 - three.size) { row.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f).apply { setMargins(dp(5), 0, dp(5), 0) }) }
      sheet.addView(row)
    }
    d.setContentView(sheet)
    d.window?.apply {
      setBackgroundDrawableResource(android.R.color.transparent); setGravity(Gravity.BOTTOM)
    }
    d.show()
    d.window?.setLayout(-1, -2)
  }

  private fun load(input: String) {
    val s = input.trim()
    if (s.isEmpty()) return
    val url = when {
      s == home || s.startsWith("https://") || s.startsWith("http://") -> s
      !s.contains(' ') && s.contains('.') && !s.contains(':') -> "https://$s"
      else -> "https://duckduckgo.com/?q=" + Uri.encode(s)
    }
    cur?.session?.loadUri(if (url == home && cur?.private == true) "$home#p" else url)
  }

  private fun makeSession(tab: Tab): GeckoSession {
    val s = GeckoSession(GeckoSessionSettings.Builder().usePrivateMode(tab.private).useTrackingProtection(true).build())
    applyMode(s)
    s.navigationDelegate = object : GeckoSession.NavigationDelegate {
      override fun onLocationChange(session: GeckoSession, url: String?, perms: MutableList<GeckoSession.PermissionDelegate.ContentPermission>, hasUserGesture: Boolean) {
        tab.url = url ?: return
        if (tab == cur) bar.setText(if (url.startsWith(home)) "" else url)
      }
      override fun onCanGoBack(session: GeckoSession, canGoBack: Boolean) { tab.canBack = canGoBack }
      override fun onNewSession(session: GeckoSession, uri: String): GeckoResult<GeckoSession> {
        val t = Tab(tab.private, uri); val child = makeSession(t)
        t.session = child; tabs.add(t)
        view.post { select(t) }
        return GeckoResult.fromValue(child)
      }
    }
    s.mediaSessionDelegate = object : MediaSession.Delegate {
      override fun onPlay(session: GeckoSession, mediaSession: MediaSession) { tab.media = mediaSession; tab.playing = true; updateService() }
      override fun onPause(session: GeckoSession, mediaSession: MediaSession) { tab.media = mediaSession; tab.playing = false; updateService() }
      override fun onStop(session: GeckoSession, mediaSession: MediaSession) { tab.media = null; tab.playing = false; updateService() }
      override fun onDeactivated(session: GeckoSession, mediaSession: MediaSession) { tab.media = null; tab.playing = false; updateService() }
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

  private val safeKeys get() = prefs.getBoolean("keys", false)
  private fun applyKeyboard() {
    val on = safeKeys || cur?.private == true
    (view as SafeView).incognito = on
    bar.imeOptions = EditorInfo.IME_ACTION_GO or (if (on) EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING else 0)
    val imm = getSystemService(android.view.inputmethod.InputMethodManager::class.java)
    imm.restartInput(view); imm.restartInput(bar)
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

  private fun newTab(private: Boolean, url: String) { val t = Tab(private, if (private && url == home) "$home#p" else url); tabs.add(t); select(t) }
  private fun drop(t: Tab) { t.session?.close(); t.session = null; t.canBack = false; t.playing = false; t.media = null; recent.remove(t); updateService() }

  private fun select(t: Tab) {
    cur?.takeIf { !it.playing }?.session?.setActive(false)
    view.releaseSession()
    cur = t
    val s = t.session ?: makeSession(t).also { t.session = it }
    if (!s.isOpen) { s.open(runtime); s.loadUri(t.url) }
    view.setSession(s); s.setActive(true); applyKeyboard()
    bar.setText(if (t.url.startsWith(home)) "" else t.url); count.text = tabs.size.toString()
    // purane phone ke liye: sirf 3 tab memory mein
    recent.remove(t); recent.add(t)
    while (recent.size > 3) drop(recent.firstOrNull { !it.playing && it != t } ?: break)
  }

  private fun close(t: Tab) {
    if (t == cur) { view.releaseSession(); cur = null }
    drop(t); tabs.remove(t)
    if (tabs.isEmpty()) newTab(false, home) else if (cur == null) select(tabs.last()) else count.text = tabs.size.toString()
  }

  private fun updateService() {
    val i = Intent(this, PlayService::class.java)
    val t = tabs.firstOrNull { it.playing } ?: tabs.firstOrNull { it.media != null }
    if (t == null) { stopService(i); return }
    PlayService.media = t.media
    PlayService.playing = t.playing
    PlayService.title = if (t.private) "Media" else t.title.ifEmpty { "Media" }
    try { startForegroundService(i) } catch (e: Exception) { }
  }

  private fun label(text: String, size: Float, color: String = "#FFFFFF") = TextView(this).apply {
    this.text = text; textSize = size; setTextColor(Color.parseColor(color)); maxLines = 2
    ellipsize = android.text.TextUtils.TruncateAt.END
  }

  private fun showTabs() {
    val d = Dialog(this, android.R.style.Theme_Material_NoActionBar)
    var private = cur?.private == true
    fun draw() {
      val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.parseColor("#0B0A1C")); setPadding(dp(10), dp(12), dp(10), dp(10)) }
      val head = LinearLayout(this)
      listOf(false to "Normal", true to "Private").forEach { (p, name) ->
        head.addView(label("$name  ${tabs.count { it.private == p }}", 15f).apply {
          gravity = Gravity.CENTER; background = round(if (p == private) "#4A34E0" else "#1F1D36", 22)
          setOnClickListener { private = p; draw() }
        }, LinearLayout.LayoutParams(0, dp(44), 1f).apply { setMargins(dp(4), 0, dp(4), dp(10)) })
      }
      root.addView(head)
      val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
      tabs.filter { it.private == private }.chunked(2).forEach { pair ->
        val row = LinearLayout(this)
        pair.forEach { t ->
          val home0 = t.url.startsWith(home)
          val host = if (home0) "SutraWeb" else Uri.parse(t.url).host ?: ""
          val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(10), dp(4), dp(6), dp(10))
            background = round(if (t == cur) "#2A2360" else "#17162C", 18)
            setOnClickListener { d.dismiss(); select(t) }
          }
          card.addView(label("\u2715", 18f, "#C9C5F5").apply { gravity = Gravity.END; setPadding(dp(12), dp(4), dp(4), 0); setOnClickListener { close(t); draw() } })
          card.addView(label(if (t.private) "X" else host.removePrefix("www.").take(1).uppercase(), 34f, "#8F7BFF").apply { gravity = Gravity.CENTER }, -1, dp(72))
          card.addView(label((if (t.playing) "\u266A " else "") + if (home0) "New tab" else t.title.ifEmpty { host }, 13f))
          card.addView(label(host, 11f, "#8F8BB0"))
          row.addView(card, LinearLayout.LayoutParams(0, dp(172), 1f).apply { setMargins(dp(4), dp(4), dp(4), dp(4)) })
        }
        if (pair.size == 1) row.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f).apply { setMargins(dp(4), 0, dp(4), 0) })
        grid.addView(row)
      }
      root.addView(ScrollView(this).apply { addView(grid) }, LinearLayout.LayoutParams(-1, 0, 1f))
      root.addView(label(if (private) "+  New private tab" else "+  New tab", 16f).apply {
        gravity = Gravity.CENTER; background = round("#4A34E0", 24); setOnClickListener { d.dismiss(); newTab(private, home) }
      }, -1, dp(48))
      d.setContentView(root)
    }
    draw(); d.show()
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
      .setMessage("Version 1.5\nEngine: GeckoView (Mozilla)\nuBlock Origin: $ublock\nTracking protection: Strict\nSearch: DuckDuckGo\nTabs: ${tabs.size}\nDesktop mode: ${if (desktop) "ON" else "OFF"}\nSafe Browsing (Google): ${if (safeOn) "ON" else "OFF"}\n\nSafe Browsing khatarnak sites se bachata hai, par Google ki service use karta hai. Badlav app restart ke baad lagega.")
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
      tabs.any { it.playing } -> moveTaskToBack(true)
      tabs.size > 1 && t != null -> close(t)
      else -> super.onBackPressed()
    }
  }
}

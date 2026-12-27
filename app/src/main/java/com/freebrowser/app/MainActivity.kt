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

class Tab(val private: Boolean, var url: String) { var session: GeckoSession? = null; var title = ""; var canBack = false; var playing = false; var media: MediaSession? = null; var pending = false; var full = false; var y = 0; var crashed = -100000L }

class SafeView(c: android.content.Context) : GeckoView(c) {
  var incognito = false
  override fun onCreateInputConnection(o: EditorInfo): android.view.inputmethod.InputConnection? {
    val ic = super.onCreateInputConnection(o)
    if (incognito) o.imeOptions = o.imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
    return ic
  }
}

class MainActivity : Activity() {
  companion object { var rt: GeckoRuntime? = null }
  private val runtime get() = rt!!
  private val tabs = mutableListOf<Tab>()
  private val recent = mutableListOf<Tab>()
  private var cur: Tab? = null
  private var downY = 0f
  override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
    if (ev.actionMasked == android.view.MotionEvent.ACTION_DOWN) downY = ev.rawY
    return super.dispatchTouchEvent(ev)
  }
  private val extras by lazy { Extras(this) { load(it) } }
  private lateinit var view: GeckoView
  private lateinit var bar: EditText
  private lateinit var progress: ProgressBar
  private lateinit var count: Button
  private lateinit var swipe: androidx.swiperefreshlayout.widget.SwipeRefreshLayout
  private var ublockOn: Boolean? = null
  private var ublock = "install ho raha hai / nahi hua"
  private val prefs by lazy { getSharedPreferences("s", MODE_PRIVATE) }
  private val home = "resource://android/assets/home.html"
  private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()

  override fun onCreate(state: Bundle?) {
    super.onCreate(state)
    if (rt == null) {
      val cb = ContentBlocking.Settings.Builder()
        .antiTracking(if (prefs.getBoolean("strict", false)) ContentBlocking.AntiTracking.STRICT else ContentBlocking.AntiTracking.DEFAULT)
        .cookieBehavior(ContentBlocking.CookieBehavior.ACCEPT_NON_TRACKERS)
        .safeBrowsing(if (prefs.getBoolean("safe", false)) ContentBlocking.SafeBrowsing.DEFAULT else ContentBlocking.SafeBrowsing.NONE)
        .build()
      rt = GeckoRuntime.create(applicationContext, GeckoRuntimeSettings.Builder().contentBlocking(cb)
        .allowInsecureConnections(if (prefs.getBoolean("https", true)) GeckoRuntimeSettings.HTTPS_ONLY else GeckoRuntimeSettings.ALLOW_ALL)
        .remoteDebuggingEnabled(false).consoleOutput(false).build())
    }
    buildUi()
    // add-on process band pad jaye to use phir chalne do
    runtime.webExtensionController.enableExtensionProcessSpawning()
    setupUblock()
    runtime.webExtensionController.ensureBuiltIn("resource://android/assets/bg/", "bg@sutraweb")
    runtime.autocompleteStorageDelegate = object : Autocomplete.StorageDelegate {
      override fun onLoginFetch(domain: String): GeckoResult<Array<Autocomplete.LoginEntry>> = GeckoResult.fromValue(
        (if (SandboxActivity.open) emptyList() else extras.logins(domain)).map { (o, u, p) -> Autocomplete.LoginEntry.Builder().origin(o).formActionOrigin(o).username(u).password(p).build() }.toTypedArray())
      override fun onLoginSave(login: Autocomplete.LoginEntry) { extras.saveLogin(login.origin, login.username, login.password) }
    }
    val link = safe(intent?.data)
    restoreTabs()
    if (link != null) newTab(false, link) else if (tabs.isEmpty()) newTab(false, home)
  }

  // sirf normal tabs yaad rakhte hain, private kabhi nahi
  private var restored = false
  private fun saveTabs() {
    if (!restored) return
    val normal = tabs.filter { !it.private }
    val j = org.json.JSONArray(normal.map { org.json.JSONArray(listOf(if (it.url.startsWith(home)) "home" else it.url, it.title)) })
    prefs.edit().putString("tabs", j.toString()).putInt("tabi", normal.indexOf(cur)).commit()
  }
  private fun restoreTabs() {
    val j = try { org.json.JSONArray(prefs.getString("tabs", "[]")) } catch (e: Exception) { org.json.JSONArray() }
    for (i in 0 until j.length()) {
      val u = j.getJSONArray(i).getString(0)
      tabs.add(Tab(false, if (u == "home") homeUrl(false) else u).also { it.title = j.getJSONArray(i).getString(1) })
    }
    restored = true
    if (tabs.isNotEmpty()) select(tabs.getOrElse(prefs.getInt("tabi", 0)) { tabs.last() })
  }
  override fun onDestroy() {
    if (isFinishing) { view.releaseSession(); tabs.forEach { it.session?.close() }; stopService(Intent(this, PlayService::class.java)) }
    super.onDestroy()
  }
  override fun onStop() { saveTabs(); super.onStop() }

  private fun longPress(tab: Tab, element: GeckoSession.ContentDelegate.ContextElement) {
    fun web(u: String?) = u?.takeIf { it.startsWith("https://") || it.startsWith("http://") }
    val link = web(element.linkUri)
    val media = web(element.srcUri)
    val rows = mutableListOf<Pair<String, () -> Unit>>()
    if (link != null) {
      rows.add("Naye tab mein kholo" to { newTab(tab.private, link) })
      rows.add("Private tab mein kholo" to { newTab(true, link) })
      rows.add("Link copy karo" to { copy(link) })
      rows.add("Link share karo" to { startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, link), "Share")) })
      rows.add("Link download karo" to { fetchFile(tab, link) })
    }
    if (media != null) {
      rows.add("Image / video download karo" to { fetchFile(tab, media) })
      rows.add("Image / video naye tab mein" to { newTab(tab.private, media) })
    }
    if (rows.isNotEmpty()) neon((link ?: media ?: "").take(80), items = rows)
  }
  private fun copy(text: String) {
    getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText("link", text))
  }
  private fun fetchFile(tab: Tab, url: String) {
    val request = WebRequest.Builder(url).referrer(tab.url).build()
    val flags = if (tab.private) GeckoWebExecutor.FETCH_FLAGS_PRIVATE else GeckoWebExecutor.FETCH_FLAGS_NONE
    GeckoWebExecutor(runtime).fetch(request, flags).accept(
      { r -> if (r != null) extras.download(r, tab.private) },
      { Toast.makeText(this, "Download nahi ho paya", Toast.LENGTH_SHORT).show() })
  }

  private fun revive(tab: Tab) {
    drop(tab)
    // background tab tab-khulne par hi load hoga
    if (tab == cur) view.post { if (tab == cur && tab in tabs) { cur = null; select(tab) } }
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
    cornerRadius = dp(r).toFloat(); setStroke(dp(1), accentColor())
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
      addView(icon(R.drawable.ic_home) { load(home) }, dp(34), dp(38))
      addView(bar, LinearLayout.LayoutParams(0, dp(40), 1f).apply { setMargins(dp(2), 0, dp(6), 0) })
      addView(count, dp(26), dp(26))
      addView(icon(R.drawable.ic_more) { showMenu(it) }, dp(34), dp(38))
    }
    topBar = top; paintBar()
    setContentView(LinearLayout(this).apply {
      orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.parseColor("#0B0A1C"))
      addView(top); addView(View(this@MainActivity).apply { setBackgroundColor(accentColor()) }, -1, dp(1)); addView(progress, -1, dp(2)); addView(androidx.swiperefreshlayout.widget.SwipeRefreshLayout(this@MainActivity).also { sw ->
        swipe = sw; sw.addView(view)
        sw.setColorSchemeColors(accentColor()); sw.setProgressBackgroundColorSchemeColor(Color.parseColor("#17143A"))
        sw.setOnChildScrollUpCallback { _, _ ->
          // refresh sirf tab jab ungli page ke upari hisse se khiche (chat scroll par reload na ho)
          val at = IntArray(2); sw.getLocationOnScreen(at)
          (cur?.y ?: 0) > 0 || downY > at[1] + sw.height / 4
        }
        sw.setOnRefreshListener { val x = cur?.session; if (x != null) x.reload() else sw.isRefreshing = false }
      }, LinearLayout.LayoutParams(-1, 0, 1f))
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
      Triple("\u25A6", "Tabs ${tabs.count { it.private == cur?.private }}", { showTabs() }),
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
      Triple("\u2606", "Add mark", {
        cur?.takeIf { it.url.startsWith("http") }?.let { extras.add("marks", it.title, it.url); toast("Bookmark ho gaya") }
      }),
      Triple("\u2605", "Bookmarks", { extras.show("marks", "Bookmarks") }),
      Triple("\u29D6", "History", { extras.show("hist", "History") }),
      Triple("\u2913", "Downloads", { extras.show("downloads", "Downloads") }),
      Triple("\u26BF", "Passwords", { openVault() }),
      Triple("\u2192", "Forward", { cur?.session?.goForward(); Unit }),
      Triple("\u2315", "Find", { findInPage() }),
      Triple("\u25A3", "VSB sandbox", { startActivity(Intent(this, SandboxActivity::class.java)) }),
      Triple("\u2726", "Customize", { customize() }),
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
    if (cur?.private == true) d.window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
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
      else -> engines[prefs.getInt("engine", 0)].second + Uri.encode(s)
    }
    cur?.session?.loadUri(if (url == home) homeUrl(cur?.private == true) else url)
  }

  private fun makeSession(tab: Tab): GeckoSession {
    val s = GeckoSession(GeckoSessionSettings.Builder().usePrivateMode(tab.private).useTrackingProtection(true).build())
    applyMode(s)
    s.navigationDelegate = object : GeckoSession.NavigationDelegate {
      override fun onLocationChange(session: GeckoSession, url: String?, perms: MutableList<GeckoSession.PermissionDelegate.ContentPermission>, hasUserGesture: Boolean) {
        if (url == null || url.startsWith("data:")) return
        if (url == "about:blank") return
        tab.url = url; tab.pending = false; tab.y = 0; saveTabs()
        if (tab == cur) bar.setText(if (url.startsWith(home)) "" else url)
      }
      override fun onLoadRequest(session: GeckoSession, request: GeckoSession.NavigationDelegate.LoadRequest): GeckoResult<AllowOrDeny>? {
        val u = Uri.parse(request.uri)
        if (u.scheme !in listOf("tel", "mailto", "sms", "geo", "upi", "whatsapp", "tg")) return null
        if (request.hasUserGesture && tab == cur) neon("Doosra app kholein?", request.uri.take(150), buttons = listOf("Nahi" to {}, "Kholo" to {
          try { startActivity(Intent(Intent.ACTION_VIEW, u)) } catch (e: Exception) { toast("Is link ka app nahi mila") }
        }))
        return GeckoResult.fromValue(AllowOrDeny.DENY)
      }
      override fun onLoadError(session: GeckoSession, uri: String?, error: WebRequestError): GeckoResult<String>? {
        val u = android.text.TextUtils.htmlEncode(uri ?: "")
        val page = "<meta name=viewport content='width=device-width'><body style='background:#0B0A1C;color:#fff;font-family:sans-serif;padding:30px'><h2>Page nahi khula</h2><p>$u</p><p>Error code: ${error.code}</p>" +
          (if (u.startsWith("http")) "<p><a style='color:#2FD8FF' href='$u'>Dobara koshish</a></p>" else "")
        return GeckoResult.fromValue("data:text/html;charset=utf-8," + Uri.encode(page))
      }
      override fun onCanGoBack(session: GeckoSession, canGoBack: Boolean) { tab.canBack = canGoBack }
      override fun onNewSession(session: GeckoSession, uri: String): GeckoResult<GeckoSession> {
        val t = Tab(tab.private, uri); val child = makeSession(t)
        t.session = child; t.pending = true; tabs.add(t)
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
    s.promptDelegate = prompts
    s.scrollDelegate = object : GeckoSession.ScrollDelegate {
      override fun onScrollChanged(session: GeckoSession, scrollX: Int, scrollY: Int) { tab.y = scrollY }
    }
    s.progressDelegate = object : GeckoSession.ProgressDelegate {
      override fun onPageStop(session: GeckoSession, success: Boolean) {
        if (tab == cur) swipe.isRefreshing = false
        if (success && !tab.private && tab.url.startsWith("http")) extras.add("hist", tab.title, tab.url)
      }
      override fun onProgressChange(session: GeckoSession, p: Int) {
        if (tab == cur) { progress.progress = p; progress.visibility = if (p < 100) View.VISIBLE else View.INVISIBLE }
      }
    }
    s.contentDelegate = object : GeckoSession.ContentDelegate {
      override fun onTitleChange(session: GeckoSession, title: String?) { tab.title = title ?: "" }
      override fun onExternalResponse(session: GeckoSession, response: WebResponse) { extras.download(response, tab.private) }
      override fun onFullScreen(session: GeckoSession, fullScreen: Boolean) { tab.full = fullScreen; if (tab == cur) fullScreen(fullScreen) }
      override fun onCloseRequest(session: GeckoSession) { close(tab) }
      override fun onContextMenu(session: GeckoSession, screenX: Int, screenY: Int, element: GeckoSession.ContentDelegate.ContextElement) { longPress(tab, element) }
      // Android ne memory ke liye band kiya: wahi page dobara, address mat khona
      override fun onKill(session: GeckoSession) { revive(tab) }
      override fun onCrash(session: GeckoSession) {
        val now = android.os.SystemClock.elapsedRealtime()
        val again = now - tab.crashed < 60000
        tab.crashed = now
        if (!again) revive(tab) else {
          drop(tab)
          if (tab == cur) neon("Page baar-baar crash ho raha hai", tab.url.take(120), buttons = listOf(
            "Home" to { tab.url = homeUrl(tab.private); cur = null; select(tab) },
            "Dobara" to { cur = null; select(tab) }))
        }
      }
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

  private fun newTab(private: Boolean, url: String) { val t = Tab(private, if (url == home) homeUrl(private) else url); tabs.add(t); select(t) }
  private fun drop(t: Tab) { t.session?.close(); t.session = null; t.canBack = false; t.playing = false; t.media = null; recent.remove(t); updateService() }

  private fun select(t: Tab) {
    cur?.takeIf { !it.playing }?.session?.setActive(false)
    view.releaseSession()
    cur = t
    val s = t.session ?: makeSession(t).also { t.session = it }
    if (!s.isOpen && !t.pending) { s.open(runtime); s.loadUri(t.url) }
    if (t.private) window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE) else window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
    view.setSession(s); s.setActive(true); applyKeyboard(); fullScreen(t.full)
    bar.setText(if (t.url.startsWith(home)) "" else t.url); count.text = tabs.count { it.private == cur?.private }.toString()
    // purane phone ke liye: sirf 3 tab memory mein
    recent.remove(t); recent.add(t)
    while (recent.size > 2) drop(recent.firstOrNull { !it.playing && it != t } ?: break)
    saveTabs()
  }

  private fun close(t: Tab) {
    if (t == cur) { view.releaseSession(); cur = null }
    drop(t); tabs.remove(t); saveTabs()
    if (tabs.isEmpty()) newTab(false, home) else if (cur == null) select(tabs.last()) else count.text = tabs.count { it.private == cur?.private }.toString()
  }

  private val engines = listOf("DuckDuckGo" to "https://duckduckgo.com/?q=", "Brave" to "https://search.brave.com/search?q=",
    "Google" to "https://www.google.com/search?q=", "Bing" to "https://www.bing.com/search?q=")
  private val themes = listOf("Neon" to "#241A5E", "Green" to "#0F4A38", "Red" to "#5A1830", "Black" to "#111111")
  private lateinit var topBar: View
  private fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_SHORT).show()

  private fun paintBar() {
    val mid = Color.parseColor(themes[prefs.getInt("theme", 0)].second)
    topBar.background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(Color.parseColor("#0B0A1C"), mid, Color.parseColor("#0B0A1C")))
  }

  private fun openVault() {
    val lock = getSystemService(KeyguardManager::class.java).createConfirmDeviceCredentialIntent("Passwords", "Phone ka lock kholo")
    if (lock == null) toast("Pehle phone mein screen lock lagao") else startActivityForResult(lock, 7)
  }
  private var upload: Pair<GeckoSession.PromptDelegate.FilePrompt, GeckoResult<GeckoSession.PromptDelegate.PromptResponse>>? = null
  private fun finishUpload(data: Intent?) {
    val (prompt, res) = upload ?: return
    upload = null
    val clip = data?.clipData
    val uris = if (clip != null) List(clip.itemCount) { clip.getItemAt(it).uri } else listOfNotNull(data?.data)
    // sirf picker se mili content files, app ki private file nahi
    val safe = uris.filter { it.scheme == "content" }
    res.complete(if (safe.isEmpty()) prompt.dismiss()
      else if (prompt.type == GeckoSession.PromptDelegate.FilePrompt.Type.MULTIPLE) prompt.confirm(this, safe.toTypedArray()) else prompt.confirm(this, safe[0]))
  }
  override fun onActivityResult(code: Int, result: Int, data: Intent?) {
    if (code == 7 && result == RESULT_OK) extras.vault()
    if (code == 8) finishUpload(if (result == RESULT_OK) data else null)
  }

  private fun findInPage() {
    val input = EditText(this).apply {
      hint = "Page mein dhundo"; setSingleLine(); setTextColor(Color.WHITE); setHintTextColor(Color.GRAY)
      background = neonBox("#14122A", 14); setPadding(dp(14), dp(12), dp(14), dp(12))
    }
    neon("Find in page", body = input, buttons = listOf("Band" to { cur?.session?.finder?.clear(); Unit }, "Dhundo" to { find(input.text.toString(), 0) }))
  }
  private fun find(text: String?, flags: Int) {
    cur?.session?.finder?.find(text, flags)?.accept { r ->
      if (r == null || !r.found) toast("Nahi mila") else neon("${r.current} / ${r.total}", buttons = listOf(
        "Band" to { cur?.session?.finder?.clear(); Unit },
        "Pichla" to { find(null, GeckoSession.FINDER_FIND_BACKWARDS) }, "Agla" to { find(null, 0) }))
    }
  }

  private fun fullScreen(on: Boolean) {
    val holder = view.parent as View
    val root = holder.parent as LinearLayout
    swipe.isEnabled = !on
    for (i in 0 until root.childCount) root.getChildAt(i).let { if (it != holder) it.visibility = if (on) View.GONE else View.VISIBLE }
    if (!on) progress.visibility = View.INVISIBLE
    window.decorView.systemUiVisibility = if (on) View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY else 0
    requestedOrientation = if (on) android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
  }

  private val prompts = object : GeckoSession.PromptDelegate {
    override fun onAlertPrompt(session: GeckoSession, prompt: GeckoSession.PromptDelegate.AlertPrompt): GeckoResult<GeckoSession.PromptDelegate.PromptResponse> {
      val res = GeckoResult<GeckoSession.PromptDelegate.PromptResponse>()
      neon("Site ka message", prompt.message ?: "", buttons = listOf("OK" to {}), onClose = { res.complete(prompt.dismiss()) })
      return res
    }
    override fun onButtonPrompt(session: GeckoSession, prompt: GeckoSession.PromptDelegate.ButtonPrompt): GeckoResult<GeckoSession.PromptDelegate.PromptResponse> {
      val res = GeckoResult<GeckoSession.PromptDelegate.PromptResponse>()
      var yes = false
      neon("Site puchh rahi hai", prompt.message ?: "", buttons = listOf("Cancel" to {}, "OK" to { yes = true }), onClose = {
        window.decorView.post { res.complete(prompt.confirm(if (yes) GeckoSession.PromptDelegate.ButtonPrompt.Type.POSITIVE else GeckoSession.PromptDelegate.ButtonPrompt.Type.NEGATIVE)) }
      })
      return res
    }
    override fun onLoginSave(session: GeckoSession, request: GeckoSession.PromptDelegate.AutocompleteRequest<Autocomplete.LoginSaveOption>): GeckoResult<GeckoSession.PromptDelegate.PromptResponse> {
      val res = GeckoResult<GeckoSession.PromptDelegate.PromptResponse>()
      val option = request.options[0]
      var yes = false
      neon("Password save karein?", "${option.value.origin}\n${option.value.username}", secure = true,
        buttons = listOf("Nahi" to {}, "Save" to { yes = true }), onClose = {
          window.decorView.post { res.complete(if (yes) request.confirm(option) else request.dismiss()) }
        })
      return res
    }
    override fun onLoginSelect(session: GeckoSession, request: GeckoSession.PromptDelegate.AutocompleteRequest<Autocomplete.LoginSelectOption>): GeckoResult<GeckoSession.PromptDelegate.PromptResponse> {
      val res = GeckoResult<GeckoSession.PromptDelegate.PromptResponse>()
      var picked: Autocomplete.LoginSelectOption? = null
      neon("Login chunein", items = request.options.map { o -> o.value.username to { picked = o } }, secure = true, onClose = {
        window.decorView.post { val p = picked; res.complete(if (p != null) request.confirm(p) else request.dismiss()) }
      })
      return res
    }
    override fun onFilePrompt(session: GeckoSession, prompt: GeckoSession.PromptDelegate.FilePrompt): GeckoResult<GeckoSession.PromptDelegate.PromptResponse> {
      val res = GeckoResult<GeckoSession.PromptDelegate.PromptResponse>()
      finishUpload(null)
      upload = prompt to res
      val i = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
        .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, prompt.type == GeckoSession.PromptDelegate.FilePrompt.Type.MULTIPLE)
      try { startActivityForResult(i, 8) } catch (e: Exception) { finishUpload(null) }
      return res
    }
    override fun onChoicePrompt(session: GeckoSession, prompt: GeckoSession.PromptDelegate.ChoicePrompt): GeckoResult<GeckoSession.PromptDelegate.PromptResponse>? {
      if (prompt.type == GeckoSession.PromptDelegate.ChoicePrompt.Type.MULTIPLE) return null
      val res = GeckoResult<GeckoSession.PromptDelegate.PromptResponse>()
      var picked: GeckoSession.PromptDelegate.ChoicePrompt.Choice? = null
      val list = prompt.choices.flatMap { c -> c.items?.toList() ?: listOf(c) }.filter { !it.separator && !it.disabled }
      neon("Chunein", items = list.map { c -> c.label to { picked = c } }, onClose = {
        window.decorView.post { val p = picked; res.complete(if (p != null) prompt.confirm(p) else prompt.dismiss()) }
      })
      return res
    }
  }

  private fun pick(title: String, names: List<String>, key: String, after: () -> Unit) {
    neon(title, items = names.mapIndexed { i, n ->
      (if (i == prefs.getInt(key, 0)) "\u25C9  $n" else "\u25CB  $n") to { prefs.edit().putInt(key, i).apply(); after() }
    })
  }

  private fun showSettings() {
    val strict = prefs.getBoolean("strict", false)
    neon("Settings", items = listOf<Pair<String, () -> Unit>>(
      "Search engine: ${engines[prefs.getInt("engine", 0)].first}" to { pick("Search engine", engines.map { it.first }, "engine") { toast("Ho gaya") } },
      "Customize" to { customize() },
      "Password autofill chunein" to {
        try { startActivity(Intent(android.provider.Settings.ACTION_REQUEST_SET_AUTOFILL_SERVICE, Uri.parse("package:$packageName"))) }
        catch (e: Exception) { toast("Phone Settings mein Autofill service chunein") }
      },
      "Strict tracking: ${if (strict) "ON" else "OFF"}" to { prefs.edit().putBoolean("strict", !strict).apply(); toast("App restart ke baad lagega") },
      "HTTPS-only: ${if (prefs.getBoolean("https", true)) "ON" else "OFF"}" to { prefs.edit().putBoolean("https", !prefs.getBoolean("https", true)).apply(); toast("App restart ke baad lagega") },
      "uBlock Origin on/off" to { toggleUblock() },
      "History saaf karo" to { extras.clear("hist"); toast("History saaf") },
      "Cookies aur cache saaf karo" to { runtime.storageController.clearData(StorageController.ClearFlags.ALL); toast("Data saaf") },
      "About aur Safe Browsing" to { showAbout() }
    ))
  }

  private fun shortcuts(): MutableList<Pair<String, String>> {
    val j = org.json.JSONArray(prefs.getString("sc", null) ?: """[["YouTube","https://m.youtube.com"],["Google","https://www.google.com"],["Discord","https://discord.com/app"],["GitHub","https://github.com"],["ChatGPT","https://chatgpt.com"]]""")
    return MutableList(j.length()) { j.getJSONArray(it).getString(0) to j.getJSONArray(it).getString(1) }
  }
  private fun homeUrl(private: Boolean): String {
    val o = org.json.JSONObject().put("u", ublockOn?.let { if (it) "ON" else "OFF" } ?: "...").put("p", private).put("g", prefs.getString("globe", "#4a24e0")).put("a", prefs.getString("accent", "#2FD8FF"))
      .put("s", org.json.JSONArray(shortcuts().map { org.json.JSONArray(listOf(it.first, it.second)) }))
    return home + "#" + Uri.encode(o.toString())
  }
  private fun refreshHome() {
    tabs.filter { it.url.startsWith(home) }.forEach { t -> t.url = homeUrl(t.private); t.session?.loadUri(t.url) }
  }

  private val colours = listOf("Cyan" to "#2FD8FF", "Purple" to "#A46BFF", "Green" to "#2EE88A", "Orange" to "#FF9F43", "Pink" to "#FF4FA8", "Red" to "#FF4D5E")
  private fun colour(title: String, key: String, after: () -> Unit) {
    neon(title, items = colours.map { (n, c) -> "\u25CF  $n" to { prefs.edit().putString(key, c).apply(); after() } })
  }
  private fun customize() {
    neon("Customize", items = listOf<Pair<String, () -> Unit>>(
      "Neon colour" to { colour("Neon colour", "accent") { view.releaseSession(); buildUi(); cur?.let { select(it) }; refreshHome() } },
      "Globe colour" to { colour("Globe colour", "globe") { refreshHome() } },
      "Top bar colour" to { pick("Top bar colour", themes.map { it.first }, "theme") { paintBar() } },
      "Shortcuts edit" to { editShortcuts() }
    ))
  }
  private fun editShortcuts() {
    val l = shortcuts()
    neon("Shortcuts", items = l.mapIndexed { i, x -> "\u270E  ${x.first}" to { editOne(l, i) } },
      buttons = listOf("Band" to {}, "+ Naya" to { editOne(l, -1) }))
  }
  private fun editOne(l: MutableList<Pair<String, String>>, i: Int) {
    fun field(h: String, v: String) = EditText(this).apply {
      hint = h; setText(v); setSingleLine(); setTextColor(Color.WHITE); setHintTextColor(Color.GRAY)
      background = neonBox("#14122A", 14); setPadding(dp(14), dp(12), dp(14), dp(12))
    }
    val name = field("Naam", if (i < 0) "" else l[i].first); val url = field("https://...", if (i < 0) "" else l[i].second)
    val box = LinearLayout(this).apply {
      orientation = LinearLayout.VERTICAL
      listOf(name, url).forEach { addView(it, LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, dp(4), 0, dp(4)) }) }
    }
    fun store() {
      prefs.edit().putString("sc", org.json.JSONArray(l.map { org.json.JSONArray(listOf(it.first, it.second)) }).toString()).apply()
      refreshHome(); editShortcuts()
    }
    val buttons = mutableListOf<Pair<String, () -> Unit>>("Cancel" to {}, "Save" to {
      var u = url.text.toString().trim()
      if (u.isNotEmpty() && !u.contains("://")) u = "https://$u"
      if (name.text.isBlank() || !(u.startsWith("https://") || u.startsWith("http://"))) toast("Naam aur sahi address likho")
      else { val x = name.text.toString().take(20) to u; if (i < 0) l.add(x) else l[i] = x; store() }
    })
    if (i >= 0) buttons.add(0, "Delete" to { l.removeAt(i); store() })
    neon(if (i < 0) "Naya shortcut" else "Shortcut badlo", body = box, buttons = buttons)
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
    if (tabs.any { it.private }) d.window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
    draw(); d.show()
  }

  // uBlock APK ke andar hi hai: download ka intezaar nahi, default ON
  private fun setupUblock() {
    val c = runtime.webExtensionController
    c.ensureBuiltIn("resource://android/assets/ubo/", "uBlock0@raymondhill.net").accept(
      { ext ->
        if (ext != null) {
          ublock = if (ext.metaData.enabled) "ON, v${ext.metaData.version}" else "OFF"
          ublockOn = ext.metaData.enabled; refreshHome()
          c.setAllowedInPrivateBrowsing(ext, true)
        }
      },
      { ublock = "load nahi hua"; ublockOn = false; refreshHome(); toast("uBlock load nahi hua") })
  }

  private fun toggleUblock() {
    val c = runtime.webExtensionController
    c.list().accept { list ->
      val ext = list?.firstOrNull { it.id == "uBlock0@raymondhill.net" }
      if (ext == null) toast("uBlock install nahi hai") else {
        val on = ext.metaData.enabled
        c.enableExtensionProcessSpawning()
        val result = if (on) c.disable(ext, WebExtensionController.EnableSource.APP) else c.enable(ext, WebExtensionController.EnableSource.APP)
        result.accept({ ublock = if (on) "OFF" else "ON"; ublockOn = !on; refreshHome(); toast(if (on) "uBlock OFF: ads dikh sakte hain" else "uBlock ON"); cur?.session?.reload() },
          { toast("uBlock badal nahi paya") })
      }
    }
  }

  private fun showAbout() {
    val safeOn = prefs.getBoolean("safe", false)
    neon("SutraWeb 1.17", "Engine: GeckoView (Mozilla)\nuBlock Origin: $ublock\nSafe Browsing (Google): ${if (safeOn) "ON" else "OFF"}\n\nBadlav app restart ke baad lagega.",
      buttons = listOf((if (safeOn) "Safe Browsing OFF" else "Safe Browsing ON") to { prefs.edit().putBoolean("safe", !safeOn).apply() }, "Band" to {}))
  }

  @Deprecated("Deprecated in Java")
  override fun onBackPressed() {
    val t = cur
    when {
      t?.full == true -> t.session?.exitFullScreen()
      t?.canBack == true -> t.session?.goBack()
      tabs.any { it.playing } -> moveTaskToBack(true)
      tabs.size > 1 && t != null -> close(t)
      else -> super.onBackPressed()
    }
  }
}

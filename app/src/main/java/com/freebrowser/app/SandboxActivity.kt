package com.freebrowser.app

import android.app.Activity
import android.content.ClipboardManager
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.*
import org.mozilla.geckoview.*

/** VSB: alag, ek-baar wala session. Permission aur prompt delegate nahi lagaye, isliye sab mana ho jata hai. */
class SandboxActivity : Activity() {
  companion object { var open = false }
  private var session: GeckoSession? = null
  private lateinit var view: GeckoView
  private lateinit var bar: EditText
  private var js = false
  private var desk = false
  private var contextId = ""
  private var canBack = false

  override fun onCreate(state: Bundle?) {
    super.onCreate(state)
    if (MainActivity.rt == null) { finish(); return }
    open = true
    window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
    val dp = { n: Int -> (n * resources.displayMetrics.density).toInt() }
    view = GeckoView(this)
    view.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
    bar = EditText(this).apply {
      hint = "Shak wala link yahan paste karo"; setSingleLine(); textSize = 14f
      setTextColor(Color.WHITE); setHintTextColor(Color.GRAY); background = neonBox("#14122A", 18)
      setPadding(dp(14), dp(10), dp(14), dp(10)); importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
      imeOptions = EditorInfo.IME_ACTION_GO or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
      inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
      setOnEditorActionListener { _, _, _ -> go(); true }
    }
    fun button(t: String, act: (Button) -> Unit) = Button(this).apply {
      text = t; isAllCaps = false; textSize = 12f; setTextColor(Color.WHITE); background = neonBox("#221F4A", 14)
      setOnClickListener { act(this) }
    }
    val row = LinearLayout(this).apply {
      listOf(
        button("Paste") { val t = getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.text?.toString() ?: ""
          bar.setText(Regex("https?://\\S+").find(t)?.value ?: t.trim()) },
        button("JS: OFF") { js = !js; it.text = if (js) "JS: ON" else "JS: OFF"; fresh(); go() },
        button("Mobile") { desk = !desk; it.text = if (desk) "Desktop" else "Mobile"; fresh(); go() },
        button("Destroy") { finish() }
      ).forEach { addView(it, LinearLayout.LayoutParams(0, dp(42), 1f).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) }) }
    }
    setContentView(LinearLayout(this).apply {
      orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.parseColor("#1A0712"))
      addView(neonText("VSB: yahan koi password ya niji jankari mat daalo", 12f, accentColor()).apply { setPadding(dp(10), dp(6), dp(10), dp(6)) })
      addView(bar); addView(row); addView(view, LinearLayout.LayoutParams(-1, 0, 1f))
    })
    fresh()
  }

  // purana session aur uska data mita kar naya
  private fun wipe() {
    canBack = false
    view.releaseSession(); session?.close(); session = null
    if (contextId.isNotEmpty()) MainActivity.rt?.storageController?.clearDataForSessionContext(contextId)
  }

  private fun fresh() {
    wipe()
    contextId = "vsb" + System.nanoTime()
    val platform = if (desk) "X11; Linux x86_64" else "Android 10; Mobile"
    val s = GeckoSession(GeckoSessionSettings.Builder().usePrivateMode(true).useTrackingProtection(true)
      .contextId(contextId).allowJavascript(js)
      .userAgentOverride("Mozilla/5.0 ($platform; rv:162.0) Gecko/${if (desk) "20100101" else "162.0"} Firefox/162.0")
      .viewportMode(if (desk) GeckoSessionSettings.VIEWPORT_MODE_DESKTOP else GeckoSessionSettings.VIEWPORT_MODE_MOBILE).build())
    s.navigationDelegate = object : GeckoSession.NavigationDelegate {
      // sirf web link; intent, market, tel, file sab band
      // asli address hamesha dikhe, taaki nakli site pakdi ja sake
      override fun onLocationChange(session: GeckoSession, url: String?, perms: MutableList<GeckoSession.PermissionDelegate.ContentPermission>, hasUserGesture: Boolean) {
        if (url != null && url != "about:blank") bar.setText(url)
      }
      override fun onCanGoBack(session: GeckoSession, canGoBack: Boolean) { canBack = canGoBack }
      override fun onNewSession(session: GeckoSession, uri: String): GeckoResult<GeckoSession>? {
        if (uri.startsWith("https://") || uri.startsWith("http://")) view.post { session.loadUri(uri) }
        return null
      }
      override fun onLoadRequest(session: GeckoSession, request: GeckoSession.NavigationDelegate.LoadRequest): GeckoResult<AllowOrDeny> {
        val ok = request.uri.startsWith("https://") || request.uri.startsWith("http://") || request.uri == "about:blank"
        return GeckoResult.fromValue(if (ok) AllowOrDeny.ALLOW else AllowOrDeny.DENY)
      }
    }
    s.contentDelegate = object : GeckoSession.ContentDelegate {
      override fun onCrash(session: GeckoSession) { view.post { fresh() } }
      override fun onKill(session: GeckoSession) { view.post { fresh() } }
      override fun onExternalResponse(session: GeckoSession, response: WebResponse) {
        response.body?.close()
        Toast.makeText(this@SandboxActivity, "Download block kiya: ${Uri.parse(response.uri).host}", Toast.LENGTH_LONG).show()
      }
    }
    s.open(MainActivity.rt!!); view.setSession(s); session = s
  }

  private fun go() {
    var u = bar.text.toString().trim()
    if (u.isEmpty()) return
    if (!u.contains("://")) u = "https://$u"
    if (u.startsWith("https://") || u.startsWith("http://")) session?.loadUri(u)
  }

  @Deprecated("Deprecated in Java")
  override fun onBackPressed() { if (canBack) session?.goBack() else finish() }

  override fun onDestroy() { if (session != null) wipe(); open = false; super.onDestroy() }
}

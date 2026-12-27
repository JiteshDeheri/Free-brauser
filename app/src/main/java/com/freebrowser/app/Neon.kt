package com.freebrowser.app

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.*

fun Activity.accentColor() = Color.parseColor(getSharedPreferences("s", 0).getString("accent", "#2FD8FF"))

fun Activity.neonBox(fill: String, r: Int) = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(Color.parseColor(fill), Color.parseColor("#0C0E26"))).apply {
  val d = resources.displayMetrics.density
  cornerRadius = r * d; setStroke((1.5f * d).toInt(), accentColor())
}

fun Activity.neonText(t: String, size: Float, color: Int = Color.WHITE) = TextView(this).apply { text = t; textSize = size; setTextColor(color) }

/** Neon bottom sheet: har list, sawal aur form isi se banta hai */
fun Activity.neon(title: String, msg: String? = null, items: List<Pair<String, () -> Unit>> = emptyList(), body: View? = null,
    buttons: List<Pair<String, () -> Unit>> = listOf("Band" to {}), secure: Boolean = false, onClose: () -> Unit = {}): Dialog {
  val dp = { n: Int -> (n * resources.displayMetrics.density).toInt() }
  val d = Dialog(this, android.R.style.Theme_Material_Dialog_NoActionBar)
  val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = neonBox("#17143A", 26); setPadding(dp(16), dp(16), dp(16), dp(12)) }
  box.addView(neonText(title, 20f, accentColor()).apply { setShadowLayer(18f, 0f, 0f, accentColor()) })
  val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(8), 0, 0) }
  if (msg != null) list.addView(neonText(msg, 15f))
  if (body != null) list.addView(body)
  items.forEach { (name, act) ->
    list.addView(neonText(name, 15f).apply {
      maxLines = 2; background = neonBox("#221F4A", 14); setPadding(dp(14), dp(13), dp(14), dp(13))
      setOnClickListener { d.dismiss(); act() }
    }, LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, dp(4), 0, dp(4)) })
  }
  val scroll = ScrollView(this).apply { addView(list) }
  val tall = items.size > 6
  box.addView(scroll, LinearLayout.LayoutParams(-1, if (tall) (resources.displayMetrics.heightPixels * 0.55).toInt() else -2))
  val bar = LinearLayout(this).apply { gravity = Gravity.END; setPadding(0, dp(10), 0, 0) }
  buttons.forEach { (name, act) ->
    bar.addView(neonText(name, 14f, accentColor()).apply {
      background = neonBox("#1B1940", 20); setPadding(dp(18), dp(9), dp(18), dp(9))
      setOnClickListener { d.dismiss(); act() }
    }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
  }
  box.addView(bar)
  d.setContentView(box)
  d.setOnDismissListener { onClose() }
  d.window?.apply {
    setBackgroundDrawableResource(android.R.color.transparent); setGravity(Gravity.BOTTOM)
    if (secure || (window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE) != 0) addFlags(WindowManager.LayoutParams.FLAG_SECURE)
  }
  d.show()
  d.window?.setLayout(-1, -2)
  return d
}

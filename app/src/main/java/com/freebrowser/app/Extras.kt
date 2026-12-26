package com.freebrowser.app

import android.app.*
import android.content.*
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.PersistableBundle
import android.provider.MediaStore
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.view.WindowManager
import android.webkit.URLUtil
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import org.json.JSONArray
import org.mozilla.geckoview.WebResponse

class Extras(private val a: Activity, private val open: (String) -> Unit) {
  private val p = a.getSharedPreferences("x", Context.MODE_PRIVATE)
  private fun toast(t: String) = Toast.makeText(a, t, Toast.LENGTH_LONG).show()
  private fun dialog(t: String) = AlertDialog.Builder(a, android.R.style.Theme_Material_Dialog_Alert).setTitle(t)
  private fun items(key: String): MutableList<Pair<String, String>> {
    val j = JSONArray(p.getString(key, "[]"))
    return MutableList(j.length()) { j.getJSONArray(it).getString(0) to j.getJSONArray(it).getString(1) }
  }
  private fun save(key: String, l: List<Pair<String, String>>) =
    p.edit().putString(key, JSONArray(l.map { JSONArray(listOf(it.first, it.second)) }).toString()).apply()

  fun add(key: String, title: String, url: String) {
    if (!url.startsWith("http") && !url.startsWith("content:")) return
    save(key, (listOf(title.ifEmpty { url } to url) + items(key).filter { it.second != url }).take(200))
  }
  fun clear(key: String) = p.edit().remove(key).apply()

  fun show(key: String, name: String) {
    val l = items(key)
    val rows = l.map { (t, u) -> t to {
      if (!u.startsWith("content:")) open(u) else try {
        a.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
      } catch (e: Exception) { toast("File kholne wala app nahi mila") }
    } }
    a.neon("$name (${l.size})", if (l.isEmpty()) "Abhi khali hai" else null, rows,
      buttons = if (l.isEmpty()) listOf("Band" to {}) else listOf("List saaf" to { clear(key) }, "Band" to {}))
  }

  fun download(r: WebResponse, private: Boolean) {
    val body = r.body ?: return
    fun head(n: String) = r.headers.entries.firstOrNull { it.key.equals(n, true) }?.value
    val type = head("content-type")?.substringBefore(';') ?: "application/octet-stream"
    // naam se folder wale characters hatao
    val name = URLUtil.guessFileName(r.uri, head("content-disposition"), type)
      .replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").trimStart('.').takeLast(100).ifEmpty { "download" }
    var go = false
    a.neon("Download karein?", "$name\n\n${Uri.parse(r.uri).host ?: ""}", buttons = listOf("Nahi" to {}, "Download" to {
      go = true
        toast("Download shuru: $name")
        Thread {
          var target: Uri? = null
          try {
            var saved = ""
            if (Build.VERSION.SDK_INT >= 29) {
              val v = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name); put(MediaStore.Downloads.MIME_TYPE, type)
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
              }
              target = a.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v)
              a.contentResolver.openOutputStream(target!!)!!.use { out -> body.use { it.copyTo(out) } }
              saved = target.toString()
            } else {
              val f = java.io.File(a.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "${System.currentTimeMillis()}-$name")
              f.outputStream().use { out -> body.use { it.copyTo(out) } }
              saved = f.path
            }
            a.runOnUiThread { if (!private && saved.startsWith("content:")) add("downloads", name, saved); toast("Download ho gaya: $name") }
          } catch (e: Exception) {
            target?.let { a.contentResolver.delete(it, null, null) }
            a.runOnUiThread { toast("Download fail hua") }
          }
        }.start()
    }), onClose = { a.window.decorView.post { if (!go) body.close() } })
  }

  private fun key(): SecretKey {
    val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    (ks.getKey("vault", null) as? SecretKey)?.let { return it }
    return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
      init(KeyGenParameterSpec.Builder("vault", KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
        .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
    }.generateKey()
  }
  private fun readVault(): MutableList<Pair<String, String>> {
    val s = p.getString("vault", null) ?: return mutableListOf()
    val (iv, data) = s.split(":").map { Base64.decode(it, Base64.NO_WRAP) }
    val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv)) }
    val j = JSONArray(String(c.doFinal(data)))
    return MutableList(j.length()) { j.getJSONArray(it).getString(0) to j.getJSONArray(it).getString(1) }
  }
  private fun writeVault(l: List<Pair<String, String>>) {
    val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
    val data = c.doFinal(JSONArray(l.map { JSONArray(listOf(it.first, it.second)) }).toString().toByteArray())
    p.edit().putString("vault", Base64.encodeToString(c.iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(data, Base64.NO_WRAP)).apply()
  }
  // autofill: sirf usi site ka password, milta-julta naam nahi chalega
  fun logins(domain: String): List<Triple<String, String, String>> = try {
    readVault().mapNotNull { (name, body) ->
      val site = name.substringBeforeLast(" (").trim()
      val origin = if (site.contains("://")) site else "https://$site"
      val host = Uri.parse(origin).host ?: return@mapNotNull null
      if (host != domain && !host.endsWith(".$domain")) null
      else Triple(origin, body.substringAfter("Username: ").substringBefore('\n'), body.substringAfter("\nPassword: "))
    }
  } catch (e: Exception) { emptyList() }

  fun saveLogin(origin: String, user: String, pass: String) {
    try {
      val name = "$origin ($user)"
      val l = readVault().filter { it.first != name }.toMutableList()
      l.add(0, name to "Username: $user\nPassword: $pass"); writeVault(l)
    } catch (e: Exception) { toast("Password save nahi hua") }
  }

  fun vault() {
    val l = try { readVault() } catch (e: Exception) { toast("Password vault khul nahi paya"); return }
    val rows = l.mapIndexed { i, x -> "\uD83D\uDD11  ${x.first}" to { entry(l, i) } }
    a.neon("Password Vault (${l.size})", if (l.isEmpty()) "Koi password save nahi hai" else null, rows,
      buttons = listOf("Band" to {}, "+ Naya" to { addPassword(l) }), secure = true)
  }
  private fun entry(l: MutableList<Pair<String, String>>, i: Int) {
    a.neon(l[i].first, l[i].second, secure = true, buttons = listOf(
      "Delete" to { l.removeAt(i); writeVault(l); vault() },
      "Copy" to {
        val clip = ClipData.newPlainText("password", l[i].second.substringAfter("\nPassword: "))
        if (Build.VERSION.SDK_INT >= 24) clip.description.extras = PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
        a.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
      },
      "Band" to {}))
  }
  private fun addPassword(l: MutableList<Pair<String, String>>) {
    fun field(h: String, t: Int) = EditText(a).apply {
      hint = h; inputType = t; imeOptions = android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
      setTextColor(-1); setHintTextColor(0xFF8F8BB0.toInt()); background = a.neonBox("#14122A", 14); setPadding(36, 28, 36, 28)
    }
    val site = field("Site", 1); val user = field("Username", 1); val pass = field("Password", 129)
    val box = LinearLayout(a).apply {
      orientation = LinearLayout.VERTICAL
      listOf(site, user, pass).forEach { addView(it, LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, 8, 0, 8) }) }
    }
    a.neon("Naya password", body = box, secure = true, buttons = listOf("Cancel" to {}, "Save" to {
      if (site.text.isNotBlank() && pass.text.isNotEmpty()) {
        l.add("${site.text} (${user.text})" to "Username: ${user.text}\nPassword: ${pass.text}"); writeVault(l)
      }
      vault()
    }))
  }
}


name: Build Aurora Browser

on:
  workflow_dispatch:
  push:
    branches: [main]

permissions:
  contents: read

jobs:
  build:
    runs-on: ubuntu-latest

    steps:
      - name: Checkout
        uses: actions/checkout@v4

      - name: Java 17
        uses: actions/setup-java@v4
        with:
          distribution: temurin
          java-version: '17'

      - name: Gradle
        uses: gradle/actions/setup-gradle@v4
        with:
          gradle-version: '8.13'

      - name: Generate Android project
        shell: bash
        run: |
          mkdir -p app/src/main/java/com/aurora/browser

          cat > settings.gradle.kts <<'EOF'
          pluginManagement {
              repositories {
                  google()
                  mavenCentral()
                  gradlePluginPortal()
              }
          }
          dependencyResolutionManagement {
              repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
              repositories {
                  google()
                  mavenCentral()
                  maven("https://maven.mozilla.org/maven2/")
              }
          }
          rootProject.name = "AuroraBrowser"
          include(":app")
          EOF

          cat > build.gradle.kts <<'EOF'
          plugins {
              id("com.android.application") version "8.9.2" apply false
              id("org.jetbrains.kotlin.android") version "2.0.21" apply false
          }
          EOF

          cat > app/build.gradle.kts <<'EOF'
          plugins {
              id("com.android.application")
              id("org.jetbrains.kotlin.android")
          }

          android {
              namespace = "com.aurora.browser"
              compileSdk = 35

              defaultConfig {
                  applicationId = "com.aurora.browser"
                  minSdk = 23
                  targetSdk = 35
                  versionCode = 1
                  versionName = "1.0"
              }

              compileOptions {
                  sourceCompatibility = JavaVersion.VERSION_17
                  targetCompatibility = JavaVersion.VERSION_17
              }

              kotlinOptions {
                  jvmTarget = "17"
              }
          }

          dependencies {
              implementation("org.mozilla.geckoview:geckoview:161.0.20261118180411")
          }
          EOF

          cat > app/src/main/AndroidManifest.xml <<'EOF'
          <manifest xmlns:android="http://schemas.android.com/apk/res/android">
              <uses-permission android:name="android.permission.INTERNET"/>
              <uses-permission android:name="android.permission.ACCESS_NETWORK_STATE"/>

              <application
                  android:theme="@android:style/Theme.Material.Light.NoActionBar"
                  android:label="Aurora Browser"
                  android:usesCleartextTraffic="false"
                  android:hardwareAccelerated="true">

                  <activity
                      android:name=".MainActivity"
                      android:exported="true"
                      android:configChanges="orientation|screenSize|keyboardHidden"
                      android:windowSoftInputMode="adjustResize">

                      <intent-filter>
                          <action android:name="android.intent.action.MAIN"/>
                          <category android:name="android.intent.category.LAUNCHER"/>
                      </intent-filter>
                  </activity>
              </application>
          </manifest>
          EOF

          cat > app/src/main/java/com/aurora/browser/MainActivity.kt <<'EOF'
          package com.aurora.browser

          import android.app.*
          import android.os.*
          import android.content.*
          import android.graphics.Color
          import android.net.Uri
          import android.view.*
          import android.view.inputmethod.EditorInfo
          import android.widget.*
          import org.mozilla.geckoview.*
          import org.json.JSONArray

          class MainActivity : Activity() {

              private lateinit var runtime: GeckoRuntime
              private lateinit var root: LinearLayout
              private lateinit var browserHost: FrameLayout
              private lateinit var address: EditText
              private lateinit var status: TextView
              private lateinit var prefs: android.content.SharedPreferences

              private val purple = Color.rgb(131, 58, 180)
              private val pink = Color.rgb(253, 29, 125)
              private val orange = Color.rgb(245, 96, 64)

              private data class Tab(
                  val session: GeckoSession,
                  val privateMode: Boolean,
                  var url: String = "about:blank"
              )

              private val tabs = mutableListOf<Tab>()
              private var active = 0
              private var desktopMode = false
              private var trackingProtection = true

              private fun current(): Tab? =
                  tabs.getOrNull(active)

              override fun onCreate(savedInstanceState: Bundle?) {
                  super.onCreate(savedInstanceState)

                  window.statusBarColor = purple
                  window.navigationBarColor = Color.BLACK

                  prefs = getSharedPreferences("aurora", MODE_PRIVATE)
                  desktopMode = prefs.getBoolean("desktop", false)
                  trackingProtection = prefs.getBoolean("tracking", true)

                  runtime = GeckoRuntime.create(this)

                  createInterface()
                  newTab(false, "https://www.google.com")
              }

              private fun createInterface() {
                  root = LinearLayout(this).apply {
                      orientation = LinearLayout.VERTICAL
                      setBackgroundColor(Color.WHITE)
                  }

                  val header = TextView(this).apply {
                      text = "✦ AURORA BROWSER"
                      textSize = 19f
                      setTextColor(Color.WHITE)
                      setPadding(16, 14, 16, 14)
                      setBackgroundColor(purple)
                  }
                  root.addView(header)

                  val addressRow = LinearLayout(this).apply {
                      orientation = LinearLayout.HORIZONTAL
                      gravity = Gravity.CENTER_VERTICAL
                      setPadding(6, 6, 6, 6)
                      setBackgroundColor(Color.rgb(245, 242, 250))
                  }

                  address = EditText(this).apply {
                      hint = "Search or enter website"
                      singleLine = true
                      textSize = 14f
                      setPadding(12, 5, 12, 5)
                      setBackgroundColor(Color.WHITE)
                      imeOptions = EditorInfo.IME_ACTION_GO
                  }

                  addressRow.addView(
                      address,
                      LinearLayout.LayoutParams(0, 48, 1f)
                  )

                  val go = Button(this).apply {
                      text = "GO"
                      setTextColor(Color.WHITE)
                      setBackgroundColor(pink)
                      setOnClickListener { navigate() }
                  }
                  addressRow.addView(go)
                  root.addView(addressRow)

                  address.setOnEditorActionListener { _, action, _ ->
                      if (action == EditorInfo.IME_ACTION_GO) {
                          navigate()
                          true
                      } else false
                  }

                  val toolbar = LinearLayout(this).apply {
                      orientation = LinearLayout.HORIZONTAL
                      gravity = Gravity.CENTER
                      setBackgroundColor(Color.rgb(250, 247, 255))
                  }

                  fun addButton(
                      parent: LinearLayout,
                      label: String,
                      action: () -> Unit
                  ) {
                      val b = Button(this).apply {
                          text = label
                          textSize = 11f
                          setTextColor(purple)
                          setBackgroundColor(Color.TRANSPARENT)
                          setOnClickListener { action() }
                      }
                      parent.addView(
                          b,
                          LinearLayout.LayoutParams(0, 46, 1f)
                      )
                  }

                  addButton(toolbar, "Back") {
                      current()?.session?.goBack()
                  }
                  addButton(toolbar, "Next") {
                      current()?.session?.goForward()
                  }
                  addButton(toolbar, "Reload") {
                      current()?.session?.reload()
                  }
                  addButton(toolbar, "Home") {
                      load("https://www.google.com")
                  }
                  addButton(toolbar, "Tabs") {
                      showTabs()
                  }
                  root.addView(toolbar)

                  val menuRow = LinearLayout(this).apply {
                      orientation = LinearLayout.HORIZONTAL
                      gravity = Gravity.CENTER
                  }

                  addButton(menuRow, "New") {
                      newTab(false, "https://www.google.com")
                  }
                  addButton(menuRow, "Private") {
                      newTab(true, "https://www.google.com")
                  }
                  addButton(menuRow, "Menu") {
                      showMenu()
                  }
                  root.addView(menuRow)

                  browserHost = FrameLayout(this)
                  root.addView(
                      browserHost,
                      LinearLayout.LayoutParams(
                          LinearLayout.LayoutParams.MATCH_PARENT,
                          0,
                          1f
                      )
                  )

                  status = TextView(this).apply {
                      text = "Aurora is ready"
                      textSize = 12f
                      setTextColor(Color.WHITE)
                      setPadding(12, 8, 12, 8)
                      setBackgroundColor(purple)
                  }
                  root.addView(status)
                  setContentView(root)
              }

              private fun makeSession(privateMode: Boolean): GeckoSession {
                  val settings = GeckoSessionSettings.Builder()
                      .usePrivateMode(privateMode)
                      .useTrackingProtection(trackingProtection)
                      .build()

                  return GeckoSession(settings).also { session ->
                      session.open(runtime)

                      session.progressDelegate =
                          object : GeckoSession.ProgressDelegate {
                              override fun onPageStart(
                                  session: GeckoSession,
                                  url: String
                              ) {
                                  runOnUiThread {
                                      current()?.let {
                                          if (it.session === session) {
                                              it.url = url
                                              address.setText(url)
                                              status.text = "Loading..."
                                          }
                                      }
                                  }
                              }

                              override fun onPageStop(
                                  session: GeckoSession,
                                  success: Boolean
                              ) {
                                  runOnUiThread {
                                      if (current()?.session === session) {
                                          status.text =
                                              if (success) "Page loaded"
                                              else "Page load failed"
                                          saveHistory(current()?.url ?: "")
                                      }
                                  }
                              }
                          }
                  }
              }

              private fun newTab(
                  privateMode: Boolean,
                  url: String
              ) {
                  val session = makeSession(privateMode)
                  tabs.add(Tab(session, privateMode, url))
                  active = tabs.lastIndex
                  showActiveTab()
                  session.loadUri(url)
              }

              private fun showActiveTab() {
                  val tab = current() ?: return
                  browserHost.removeAllViews()

                  val view = GeckoView(this)
                  browserHost.addView(
                      view,
                      FrameLayout.LayoutParams(
                          -1,
                          -1
                      )
                  )

                  view.setSession(tab.session)
                  address.setText(tab.url)

                  status.text =
                      if (tab.privateMode) "Private browsing"
                      else "Normal browsing"
              }

              private fun switchTab(index: Int) {
                  if (index !in tabs.indices) return
                  active = index
                  showActiveTab()
              }

              private fun closeTab(index: Int) {
                  if (index !in tabs.indices) return

                  tabs[index].session.close()
                  tabs.removeAt(index)

                  if (tabs.isEmpty()) {
                      newTab(false, "https://www.google.com")
                      return
                  }

                  active = index.coerceAtMost(tabs.lastIndex)
                  showActiveTab()
              }

              private fun showTabs() {
                  val labels = tabs.mapIndexed { i, tab ->
                      val mode =
                          if (tab.privateMode) "Private" else "Normal"
                      "${i + 1}. $mode — ${tab.url.take(45)}"
                  }.toTypedArray()

                  AlertDialog.Builder(this)
                      .setTitle("Open tabs (${tabs.size})")
                      .setItems(labels) { _, which ->
                          switchTab(which)
                      }
                      .setNeutralButton("Close current") { _, _ ->
                          closeTab(active)
                      }
                      .setPositiveButton("New tab") { _, _ ->
                          newTab(false, "https://www.google.com")
                      }
                      .show()
              }

              private fun navigate() {
                  var text = address.text.toString().trim()
                  if (text.isBlank()) return

                  if (!text.contains("://")) {
                      text = if (
                          text.contains(".") &&
                          !text.contains(" ")
                      ) {
                          "https://$text"
                      } else {
                          "https://www.google.com/search?q=" +
                              Uri.encode(text)
                      }
                  }

                  load(text)
              }

              private fun load(url: String) {
                  current()?.let {
                      it.url = url
                      it.session.loadUri(url)
                  }
              }

              private fun saveHistory(url: String) {
                  val tab = current() ?: return
                  if (tab.privateMode || url.isBlank()) return

                  val list = JSONArray(
                      prefs.getString("history", "[]")
                  )

                  list.put(url)

                  while (list.length() > 500) {
                      list.remove(0)
                  }

                  prefs.edit()
                      .putString("history", list.toString())
                      .apply()
              }

              private fun showHistory() {
                  val list = JSONArray(
                      prefs.getString("history", "[]")
                  )

                  val items = ArrayList<String>()
                  for (i in list.length() - 1 downTo 0) {
                      items.add(list.optString(i))
                  }

                  if (items.isEmpty()) {
                      message("History", "No browsing history yet.")
                      return
                  }

                  AlertDialog.Builder(this)
                      .setTitle("Browsing history")
                      .setItems(items.toTypedArray()) { _, which ->
                          load(items[which])
                      }
                      .setNeutralButton("Clear history") { _, _ ->
                          prefs.edit().remove("history").apply()
                          message("History", "History cleared.")
                      }
                      .setNegativeButton("Close", null)
                      .show()
              }

              private fun addBookmark() {
                  val url = current()?.url ?: return
                  if (url.isBlank()) return

                  val list = JSONArray(
                      prefs.getString("bookmarks", "[]")
                  )

                  if ((0 until list.length()).any {
                      list.optString(it) == url
                  }) {
                      message("Bookmark", "Already bookmarked.")
                      return
                  }

                  list.put(url)
                  prefs.edit()
                      .putString("bookmarks", list.toString())
                      .apply()

                  message("Bookmark", "Bookmark saved.")
              }

              private fun showBookmarks() {
                  val list = JSONArray(
                      prefs.getString("bookmarks", "[]")
                  )

                  val items = ArrayList<String>()
                  for (i in 0 until list.length()) {
                      items.add(list.optString(i))
                  }

                  if (items.isEmpty()) {
                      message("Bookmarks", "No bookmarks saved.")
                      return
                  }

                  AlertDialog.Builder(this)
                      .setTitle("Bookmarks")
                      .setItems(items.toTypedArray()) { _, which ->
                          load(items[which])
                      }
                      .setNeutralButton("Clear all") { _, _ ->
                          prefs.edit().remove("bookmarks").apply()
                      }
                      .setNegativeButton("Close", null)
                      .show()
              }

              private fun showMenu() {
                  val options = arrayOf(
                      "Add bookmark",
                      "Bookmarks",
                      "History",
                      "Find in page",
                      "Download current URL",
                      "Desktop mode",
                      "Tracking protection",
                      "Clear saved browser history",
                      "Share page",
                      "Close current tab"
                  )

                  AlertDialog.Builder(this)
                      .setTitle("Aurora menu")
                      .setItems(options) { _, which ->
                          when (which) {
                              0 -> addBookmark()
                              1 -> showBookmarks()
                              2 -> showHistory()
                              3 -> findInPage()
                              4 -> downloadCurrent()
                              5 -> toggleDesktop()
                              6 -> toggleTracking()
                              7 -> clearHistory()
                              8 -> sharePage()
                              9 -> closeTab(active)
                          }
                      }
                      .show()
              }

              private fun findInPage() {
                  val input = EditText(this)
                  input.hint = "Text to find"

                  AlertDialog.Builder(this)
                      .setTitle("Find in page")
                      .setView(input)
                      .setPositiveButton("Find") { _, _ ->
                          val query = input.text.toString()
                          if (query.isNotBlank()) {
                              current()?.session?.getFinder()
                                  ?.find(query, 0)
                          }
                      }
                      .setNegativeButton("Cancel", null)
                      .show()
              }

              private fun downloadCurrent() {
                  val url = current()?.url ?: return

                  if (!url.startsWith("https://") &&
                      !url.startsWith("http://")) {
                      message("Download", "No downloadable web URL.")
                      return
                  }

                  try {
                      val request =
                          DownloadManager.Request(Uri.parse(url))
                              .setTitle("Aurora download")
                              .setDescription(url)
                              .setNotificationVisibility(
                                  DownloadManager.Request
                                      .VISIBILITY_VISIBLE_NOTIFY_COMPLETED
                              )
                              .setDestinationInExternalFilesDir(
                                  this,
                                  Environment.DIRECTORY_DOWNLOADS,
                                  "aurora_${System.currentTimeMillis()}"
                              )

                      val manager = getSystemService(
                          DOWNLOAD_SERVICE
                      ) as DownloadManager

                      manager.enqueue(request)
                      message(
                          "Download",
                          "Download requested. Check Android notifications."
                      )
                  } catch (e: Exception) {
                      message("Download error", e.message ?: "Unknown error")
                  }
              }

              private fun toggleDesktop() {
                  desktopMode = !desktopMode
                  prefs.edit().putBoolean("desktop", desktopMode).apply()

                  message(
                      "Desktop mode",
                      "Setting saved. Reload the page to apply where supported."
                  )
                  current()?.session?.reload()
              }

              private fun toggleTracking() {
                  trackingProtection = !trackingProtection
                  prefs.edit()
                      .putBoolean("tracking", trackingProtection)
                      .apply()

                  message(
                      "Tracking protection",
                      "New tabs will use the updated setting."
                  )
              }

              private fun clearHistory() {
                  prefs.edit().remove("history").apply()
                  message("History", "Saved history cleared.")
              }

              private fun sharePage() {
                  val url = current()?.url ?: return

                  val intent = Intent(Intent.ACTION_SEND).apply {
                      type = "text/plain"
                      putExtra(Intent.EXTRA_TEXT, url)
                  }

                  startActivity(
                      Intent.createChooser(intent, "Share page")
                  )
              }

              private fun message(title: String, text: String) {
                  AlertDialog.Builder(this)
                      .setTitle(title)
                      .setMessage(text)
                      .setPositiveButton("OK", null)
                      .show()
              }

              override fun onBackPressed() {
                  val session = current()?.session
                  if (session?.canGoBack() == true) {
                      session.goBack()
                  } else if (tabs.size > 1) {
                      closeTab(active)
                  } else {
                      super.onBackPressed()
                  }
              }

              override fun onDestroy() {
                  tabs.forEach {
                      try {
                          it.session.close()
                      } catch (_: Exception) {
                      }
                  }
                  tabs.clear()
                  super.onDestroy()
              }
          }
          EOF

      - name: Build debug APK
        run: gradle --no-daemon assembleDebug

      - name: Upload APK
        uses: actions/upload-artifact@v4
        with:
          name: Aurora-Browser-APK
          path: app/build/outputs/apk/debug/app-debug.apk
          if-no-files-found: error

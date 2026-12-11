package com.shashika.securevideo

import android.Manifest
import android.annotation.SuppressLint
import android.app.DownloadManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import java.io.ByteArrayInputStream
import java.io.File
import java.net.URLEncoder
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

data class VideoItem(val url: String, val name: String, val referer: String?)

class Tab {
    lateinit var web: WebView
    val found = LinkedHashMap<String, VideoItem>()
}

@Suppress("DEPRECATION")
class MainActivity : AppCompatActivity() {

    private lateinit var host: FrameLayout
    private lateinit var urlBar: EditText
    private lateinit var progress: ProgressBar
    private lateinit var fab: TextView
    private lateinit var lock: TextView
    private lateinit var topBar: View
    private lateinit var privBtn: TextView
    private lateinit var adsBtn: TextView
    private lateinit var tabsBtn: TextView
    private lateinit var fullscreen: FrameLayout
    private lateinit var prefs: SharedPreferences

    private val tabs = ArrayList<Tab>()
    private lateinit var cur: Tab
    private val web: WebView get() = cur.web

    private var adBlock = true
    private var privateMode = false
    private val blocked = AtomicInteger(0)
    private var customView: View? = null
    private var customCb: WebChromeClient.CustomViewCallback? = null
    private var notifId = 1000

    private val home = "https://duckduckgo.com/"
    private val videoExt = Regex("""\.(mp4|webm|m3u8|mkv|mov|m4v|3gp)(\?|#|$)""", RegexOption.IGNORE_CASE)
    private val adHosts = listOf(
        "doubleclick.net", "googlesyndication.com", "googleadservices.com", "adservice.google.com",
        "exoclick.com", "popads.net", "propellerads.com", "adsterra.com", "juicyads.com",
        "trafficjunky.net", "outbrain.com", "taboola.com", "adnxs.com", "adsrvr.org",
        "criteo.com", "pubmatic.com", "rubiconproject.com", "openx.net", "moatads.com",
        "scorecardresearch.com", "amazon-adsystem.com", "adform.net", "mgid.com",
        "revcontent.com", "clickadu.com", "hilltopads.net", "adcash.com", "onclickads.net"
    )

    private val detectJs = """
        (function(){ if(window.__svb) return; window.__svb=1;
          function rep(u){ if(u && /^https?:/i.test(u)) SVB.onVideo(u); }
          function scan(){ document.querySelectorAll('video,video source,audio').forEach(function(v){ rep(v.currentSrc||v.src); }); }
          scan();
          new MutationObserver(scan).observe(document.documentElement,{childList:true,subtree:true,attributes:true,attributeFilter:['src']});
          document.addEventListener('play',scan,true);
          setInterval(scan,2000);
        })();
    """.trimIndent()

    private val adCssJs = """
        (function(){var s=document.getElementById('__svb_css');if(s)return;s=document.createElement('style');s.id='__svb_css';
        s.textContent='ins.adsbygoogle,[id^="google_ads"],[id^="div-gpt-ad"],[class*="adsbygoogle"],iframe[src*="doubleclick"],iframe[src*="googlesyndication"],[class*="ad-banner"],[id*="ad-banner"]{display:none!important}';
        document.documentElement.appendChild(s);})();
    """.trimIndent()

    inner class Bridge(private val t: Tab) {
        @JavascriptInterface
        fun onVideo(url: String) = addVideo(t, url, trusted = true)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        DownloadStore.init(this)
        prefs = getSharedPreferences("svb", MODE_PRIVATE)
        adBlock = prefs.getBoolean("ads", true)

        host = findViewById(R.id.webHost)
        urlBar = findViewById(R.id.urlBar)
        progress = findViewById(R.id.progress)
        fab = findViewById(R.id.dlFab)
        lock = findViewById(R.id.lock)
        topBar = findViewById(R.id.topBar)
        privBtn = findViewById(R.id.btnPrivate)
        adsBtn = findViewById(R.id.btnAds)
        tabsBtn = findViewById(R.id.btnTabs)
        fullscreen = findViewById(R.id.fullscreen)

        createChannel()
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)

        urlBar.setOnEditorActionListener { _, a, _ ->
            if (a == EditorInfo.IME_ACTION_GO) { go(urlBar.text.toString()); true } else false
        }
        findViewById<View>(R.id.dlBtn).setOnClickListener { startActivity(Intent(this, DownloadsActivity::class.java)) }
        findViewById<View>(R.id.btnBack).setOnClickListener { if (web.canGoBack()) web.goBack() }
        findViewById<View>(R.id.btnFwd).setOnClickListener { if (web.canGoForward()) web.goForward() }
        findViewById<View>(R.id.btnHome).setOnClickListener { web.loadUrl(home) }
        tabsBtn.setOnClickListener { showTabs() }
        adsBtn.setOnClickListener { setAds(!adBlock) }
        privBtn.setOnClickListener { setPrivate(!privateMode) }
        findViewById<View>(R.id.btnMenu).setOnClickListener { showMenu() }
        fab.setOnClickListener { showVideos() }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    customView != null -> hideCustom()
                    web.canGoBack() -> web.goBack()
                    tabs.size > 1 -> closeTab(cur)
                    else -> { isEnabled = false; onBackPressedDispatcher.onBackPressed() }
                }
            }
        })

        refreshKeys()
        newTab()
    }

    // ---------- Tabs ----------
    @SuppressLint("SetJavaScriptEnabled", "AddJavascriptInterface")
    private fun buildWebView(t: Tab): WebView {
        val w = WebView(this)
        w.layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        w.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            allowFileAccessFromFileURLs = false
            allowUniversalAccessFromFileURLs = false
            setGeolocationEnabled(false)
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            if (Build.VERSION.SDK_INT >= 26) safeBrowsingEnabled = true
            saveFormData = false
            cacheMode = if (privateMode) WebSettings.LOAD_NO_CACHE else WebSettings.LOAD_DEFAULT
        }
        CookieManager.getInstance().setAcceptThirdPartyCookies(w, false)
        w.addJavascriptInterface(Bridge(t), "SVB")

        w.setDownloadListener { url, _, _, mime, _ ->
            if (mime != null && mime.startsWith("video/")) { addVideo(t, url, true); toast("Video found - tap ⬇ Download") }
            else toast("Blocked: only video downloads are allowed")
        }

        w.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val u = request.url
                if (isAd(u.host)) { blocked.incrementAndGet(); return true }
                return when (u.scheme) {
                    "https" -> false
                    "http" -> { view.loadUrl(u.buildUpon().scheme("https").build().toString()); true }
                    else -> { toast("Blocked: ${u.scheme} link"); true }
                }
            }

            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                if (isAd(request.url.host)) {
                    blocked.incrementAndGet()
                    return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                }
                addVideo(t, request.url.toString(), trusted = false)
                return null
            }

            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                t.found.clear()
                if (t === cur) {
                    updateFab()
                    lock.text = if (url.startsWith("https://")) "🔒" else "⚠"
                    if (!urlBar.hasFocus()) urlBar.setText(url)
                }
            }

            override fun onPageFinished(view: WebView, url: String) {
                view.evaluateJavascript(detectJs, null)
                if (adBlock) view.evaluateJavascript(adCssJs, null)
            }

            override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
                handler.cancel()
                toast("Blocked: unsafe connection (bad certificate)")
            }
        }

        w.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, p: Int) {
                if (t !== cur) return
                progress.progress = p
                progress.visibility = if (p in 1..99) View.VISIBLE else View.INVISIBLE
            }
            override fun onPermissionRequest(request: PermissionRequest) { request.deny() }
            override fun onShowCustomView(view: View, callback: WebChromeClient.CustomViewCallback) {
                customView = view; customCb = callback
                fullscreen.addView(view); fullscreen.visibility = View.VISIBLE
                WindowCompat.getInsetsController(window, window.decorView).hide(WindowInsetsCompat.Type.systemBars())
            }
            override fun onHideCustomView() = hideCustom()
        }
        return w
    }

    private fun hideCustom() {
        fullscreen.removeAllViews(); fullscreen.visibility = View.GONE
        customCb?.onCustomViewHidden(); customView = null; customCb = null
        WindowCompat.getInsetsController(window, window.decorView).show(WindowInsetsCompat.Type.systemBars())
    }

    private fun newTab(url: String? = home) {
        if (tabs.size >= 10) { toast("Maximum 10 tabs"); return }
        val t = Tab()
        t.web = buildWebView(t)
        tabs.add(t)
        switchTo(t)
        if (url != null) t.web.loadUrl(url)
    }

    private fun switchTo(t: Tab) {
        if (::cur.isInitialized && cur !== t && tabs.contains(cur)) cur.web.onPause()
        cur = t
        host.removeAllViews()
        host.addView(t.web)
        t.web.onResume()
        urlBar.setText(t.web.url ?: "")
        lock.text = if ((t.web.url ?: "").startsWith("https://")) "🔒" else "⚠"
        progress.visibility = View.INVISIBLE
        updateFab()
        tabsBtn.text = "▣ ${tabs.size}"
    }

    private fun closeTab(t: Tab) {
        val idx = tabs.indexOf(t)
        if (idx < 0) return
        tabs.removeAt(idx)
        if (t === cur) host.removeAllViews()
        t.web.destroy()
        when {
            tabs.isEmpty() -> newTab()
            t === cur -> switchTo(tabs[minOf(idx, tabs.size - 1)])
            else -> tabsBtn.text = "▣ ${tabs.size}"
        }
    }

    private fun showTabs() {
        val labels = tabs.map { t ->
            (if (t === cur) "● " else "○ ") + ((t.web.title?.takeIf { it.isNotBlank() } ?: t.web.url ?: "New tab").take(45))
        }.toTypedArray()
        val d = AlertDialog.Builder(this)
            .setTitle("Tabs · tap to switch · hold to close")
            .setItems(labels) { _, i -> switchTo(tabs[i]) }
            .setPositiveButton("＋ New tab") { _, _ -> newTab() }
            .setNegativeButton("Close", null)
            .create()
        d.setOnShowListener {
            d.listView.setOnItemLongClickListener { _, _, pos, _ -> closeTab(tabs[pos]); d.dismiss(); true }
        }
        d.show()
    }

    // ---------- Navigation ----------
    private fun go(input: String) {
        val t = input.trim()
        if (t.isEmpty()) return
        val url = when {
            t.startsWith("https://") -> t
            t.startsWith("http://") -> "https://" + t.removePrefix("http://")
            !t.contains(" ") && t.contains(".") -> "https://$t"
            else -> "https://duckduckgo.com/?q=" + URLEncoder.encode(t, "UTF-8")
        }
        web.loadUrl(url)
        urlBar.clearFocus()
        (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
            .hideSoftInputFromWindow(urlBar.windowToken, 0)
    }

    // ---------- Ad block ----------
    private fun isAd(host: String?): Boolean {
        if (!adBlock || host == null) return false
        return adHosts.any { host == it || host.endsWith(".$it") }
    }

    private fun setAds(on: Boolean) {
        adBlock = on
        prefs.edit().putBoolean("ads", on).apply()
        refreshKeys()
        toast(if (on) "Ad block ON" else "Ad block OFF")
        web.reload()
    }

    // ---------- Private mode ----------
    private fun wipe() {
        web.clearCache(true)
        tabs.forEach { it.web.clearHistory(); it.web.clearFormData() }
        CookieManager.getInstance().removeAllCookies(null)
        CookieManager.getInstance().flush()
        WebStorage.getInstance().deleteAllData()
    }

    private fun setPrivate(on: Boolean) {
        privateMode = on
        tabs.forEach { it.web.settings.cacheMode = if (on) WebSettings.LOAD_NO_CACHE else WebSettings.LOAD_DEFAULT }
        wipe()
        if (on) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        topBar.setBackgroundColor(if (on) 0xFF3B1F5C.toInt() else 0xFF14161A.toInt())
        refreshKeys()
        toast(if (on) "Private mode ON - nothing is kept, screenshots blocked" else "Private mode OFF - data cleared")
        web.reload()
    }

    private fun refreshKeys() {
        adsBtn.setBackgroundResource(if (adBlock) R.drawable.key_on else R.drawable.key_bg)
        privBtn.setBackgroundResource(if (privateMode) R.drawable.key_priv else R.drawable.key_bg)
    }

    private fun showMenu() {
        val labels = arrayOf(
            "⬇  Downloads",
            "＋  New tab",
            "⟳  Reload",
            "🛡  Ad block: ${if (adBlock) "ON" else "OFF"} · ${blocked.get()} blocked (tap to switch)",
            "🧹  Clear all browsing data"
        )
        AlertDialog.Builder(this).setItems(labels) { _, i ->
            when (i) {
                0 -> startActivity(Intent(this, DownloadsActivity::class.java))
                1 -> newTab()
                2 -> web.reload()
                3 -> setAds(!adBlock)
                4 -> { wipe(); toast("Cleared") }
            }
        }.show()
    }

    // ---------- Video detection ----------
    private fun addVideo(t: Tab, url: String, trusted: Boolean) {
        if (!url.startsWith("https://") && !url.startsWith("http://")) return
        if (!trusted && !videoExt.containsMatchIn(url)) return
        runOnUiThread {
            if (t.found.size >= 40 || t.found.containsKey(url) || !tabs.contains(t)) return@runOnUiThread
            t.found[url] = VideoItem(url, nameFor(t, url), t.web.url)
            if (t === cur) updateFab()
        }
    }

    private fun nameFor(t: Tab, url: String): String {
        val seg = Uri.parse(url).lastPathSegment ?: ""
        return if (videoExt.containsMatchIn("$seg?")) seg else (t.web.title ?: "video").take(40) + ".mp4"
    }

    private fun updateFab() {
        fab.visibility = if (cur.found.isEmpty()) View.GONE else View.VISIBLE
        fab.text = "⬇ Download (${cur.found.size})"
    }

    private fun showVideos() {
        if (cur.found.isEmpty()) { toast("No video detected on this page yet. Press play first."); return }
        val items = cur.found.values.toList()
        val labels = items.map { it.name.take(50) + "\n" + (Uri.parse(it.url).host ?: "") }.toTypedArray()
        AlertDialog.Builder(this).setTitle("Tap a video to download")
            .setItems(labels) { _, i -> askName(items[i]) }.show()
    }

    // ---------- Downloading ----------
    private fun cleanName(n: String) =
        n.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), " ").replace(Regex("\\s+"), " ").trim().take(80).trim().ifBlank { "video" }

    private fun extOf(url: String): String {
        val m = videoExt.find(url)?.groupValues?.get(1)?.lowercase() ?: "mp4"
        return if (m == "m3u8") "ts" else m
    }

    /** Default file name = the page title (falls back to the video link's own name). */
    private fun defaultName(v: VideoItem): String {
        val title = web.title?.trim().orEmpty()
        val base = if (title.isNotBlank() && !title.startsWith("http")) title
        else (Uri.parse(v.url).lastPathSegment ?: "video").substringBeforeLast('.')
        return cleanName(base) + "." + extOf(v.url)
    }

    private fun askName(v: VideoItem) {
        val input = EditText(this).apply {
            setText(defaultName(v)); setSingleLine(); setPadding(56, 32, 56, 32)
        }
        AlertDialog.Builder(this).setTitle("Save as").setView(input)
            .setPositiveButton("Download") { _, _ -> startDownload(v, input.text.toString()) }
            .setNegativeButton("Cancel", null).show()
    }

    private fun uniqueName(dir: File, name: String): String {
        if (!File(dir, name).exists()) return name
        val base = name.substringBeforeLast('.'); val ext = name.substringAfterLast('.', "")
        var i = 2
        while (File(dir, "$base ($i).$ext").exists()) i++
        return "$base ($i).$ext"
    }

    private fun hasStoragePermission(): Boolean {
        if (Build.VERSION.SDK_INT > 28) return true
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED) return true
        ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE), 2)
        toast("Allow storage, then tap download again")
        return false
    }

    private fun startDownload(v: VideoItem, typed: String) {
        if (!hasStoragePermission()) return
        val ext = extOf(v.url)
        val base = if (typed.trim().endsWith(".$ext", true)) typed.trim().dropLast(ext.length + 1) else typed
        val wanted = cleanName(base) + "." + ext
        if (v.url.contains(".m3u8", ignoreCase = true)) { downloadHls(v, wanted); return }
        val name = uniqueName(File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "SecureVideo"), wanted)
        val req = DownloadManager.Request(Uri.parse(v.url))
            .setTitle(name)
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, "SecureVideo/$name")
            .addRequestHeader("User-Agent", web.settings.userAgentString)
        v.referer?.let { req.addRequestHeader("Referer", it) }
        CookieManager.getInstance().getCookie(v.url)?.let { req.addRequestHeader("Cookie", it) }
        val id = (getSystemService(DOWNLOAD_SERVICE) as DownloadManager).enqueue(req)
        DownloadStore.add(DlItem(UUID.randomUUID().toString(), name, id, null, DownloadStore.RUNNING, 0, 0))
        toast("Download started - see the ⬇ page")
    }

    private fun downloadHls(v: VideoItem, wantedName: String) {
        val headers = HashMap<String, String>()
        headers["User-Agent"] = web.settings.userAgentString
        v.referer?.let { headers["Referer"] = it }
        CookieManager.getInstance().getCookie(v.url)?.let { headers["Cookie"] = it }
        val dir = getExternalFilesDir(Environment.DIRECTORY_MOVIES)!!
        val name = uniqueName(dir, wantedName)
        val out = File(dir, name)
        val item = DlItem(UUID.randomUUID().toString(), name, -1, out.absolutePath, DownloadStore.RUNNING, 0, 0)
        DownloadStore.add(item)
        val id = notifId++
        val nm = getSystemService(NotificationManager::class.java)
        fun note(text: String, done: Boolean, cur: Int = 0, max: Int = 0) {
            val b = NotificationCompat.Builder(this, "dl")
                .setSmallIcon(if (done) android.R.drawable.stat_sys_download_done else android.R.drawable.stat_sys_download)
                .setContentTitle(name).setContentText(text).setOngoing(!done).setOnlyAlertOnce(true)
            if (!done) b.setProgress(max, cur, max == 0)
            try { nm.notify(id, b.build()) } catch (_: SecurityException) {}
        }
        toast("Stream download started - see the ⬇ page")
        note("Starting...", false)
        Thread {
            try {
                Hls.download(v.url, headers, out) { c, t ->
                    item.done = c.toLong(); item.total = t.toLong(); note("$c / $t", false, c, t)
                }
                item.status = DownloadStore.DONE
                note("Saved: Movies/$name", true)
            } catch (e: Exception) {
                item.status = DownloadStore.FAILED
                item.msg = e.message ?: "Failed"
                note("Failed: ${item.msg}", true)
            }
            DownloadStore.save()
        }.start()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26)
            getSystemService(NotificationManager::class.java)
                .createNotificationChannel(NotificationChannel("dl", "Downloads", NotificationManager.IMPORTANCE_LOW))
    }

    private fun toast(s: String) = runOnUiThread { Toast.makeText(this, s, Toast.LENGTH_SHORT).show() }

    override fun onPause() { if (::cur.isInitialized) cur.web.onPause(); super.onPause() }
    override fun onResume() { super.onResume(); if (::cur.isInitialized) cur.web.onResume() }

    override fun onDestroy() {
        if (privateMode && ::cur.isInitialized) wipe()
        host.removeAllViews()
        tabs.forEach { it.web.destroy() }
        super.onDestroy()
    }
}

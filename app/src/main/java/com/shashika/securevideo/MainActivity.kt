package com.shashika.securevideo

import android.Manifest
import android.annotation.SuppressLint
import android.app.DownloadManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.view.View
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
import android.net.http.SslError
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

data class VideoItem(val url: String, val name: String, val referer: String?)

@Suppress("DEPRECATION")
class MainActivity : AppCompatActivity() {

    private lateinit var web: WebView
    private lateinit var urlBar: EditText
    private lateinit var progress: ProgressBar
    private lateinit var fab: TextView
    private lateinit var lock: TextView
    private lateinit var topBar: View
    private lateinit var privBtn: TextView
    private lateinit var fullscreen: FrameLayout

    private val found = LinkedHashMap<String, VideoItem>()
    private var privateMode = false
    private var customView: View? = null
    private var customCb: WebChromeClient.CustomViewCallback? = null
    private var notifId = 1000

    private val home = "https://duckduckgo.com/"
    private val videoExt = Regex("""\.(mp4|webm|m3u8|mkv|mov|m4v|3gp)(\?|#|$)""", RegexOption.IGNORE_CASE)
    private val adHosts = listOf(
        "doubleclick.net", "googlesyndication.com", "adservice.google.com",
        "exoclick.com", "popads.net", "propellerads.com", "adsterra.com",
        "juicyads.com", "trafficjunky.net", "outbrain.com", "taboola.com"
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

    inner class Bridge {
        @JavascriptInterface
        fun onVideo(url: String) = addVideo(url, trusted = true)
    }

    @SuppressLint("SetJavaScriptEnabled", "AddJavascriptInterface")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        web = findViewById(R.id.web)
        urlBar = findViewById(R.id.urlBar)
        progress = findViewById(R.id.progress)
        fab = findViewById(R.id.dlFab)
        lock = findViewById(R.id.lock)
        topBar = findViewById(R.id.topBar)
        privBtn = findViewById(R.id.btnPrivate)
        fullscreen = findViewById(R.id.fullscreen)

        createChannel()
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)

        // ---- Secure WebView settings ----
        web.settings.apply {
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
            mediaPlaybackRequiresUserGesture = true
        }
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, false)
        web.addJavascriptInterface(Bridge(), "SVB")

        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val u = request.url
                return when (u.scheme) {
                    "https" -> false
                    "http" -> { view.loadUrl(u.buildUpon().scheme("https").build().toString()); true }
                    else -> { toast("Blocked: ${u.scheme} link"); true }
                }
            }

            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                val host = request.url.host ?: ""
                if (adHosts.any { host == it || host.endsWith(".$it") })
                    return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                addVideo(request.url.toString(), trusted = false)
                return null
            }

            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                found.clear(); updateFab()
                lock.text = if (url.startsWith("https://")) "🔒" else "⚠"
                if (!urlBar.hasFocus()) urlBar.setText(url)
            }

            override fun onPageFinished(view: WebView, url: String) {
                view.evaluateJavascript(detectJs, null)
            }

            override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
                handler.cancel()
                toast("Blocked: unsafe connection (bad certificate)")
            }
        }

        web.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, p: Int) {
                progress.progress = p
                progress.visibility = if (p in 1..99) View.VISIBLE else View.INVISIBLE
            }
            override fun onPermissionRequest(request: PermissionRequest) { request.deny() }
            override fun onShowCustomView(view: View, callback: CustomViewCallback) {
                customView = view; customCb = callback
                fullscreen.addView(view); fullscreen.visibility = View.VISIBLE
                WindowCompat.getInsetsController(window, window.decorView).hide(WindowInsetsCompat.Type.systemBars())
            }
            override fun onHideCustomView() {
                fullscreen.removeAllViews(); fullscreen.visibility = View.GONE
                customCb?.onCustomViewHidden(); customView = null; customCb = null
                WindowCompat.getInsetsController(window, window.decorView).show(WindowInsetsCompat.Type.systemBars())
            }
        }

        // ---- UI wiring ----
        urlBar.setOnEditorActionListener { _, a, _ ->
            if (a == EditorInfo.IME_ACTION_GO) { go(urlBar.text.toString()); true } else false
        }
        findViewById<View>(R.id.goBtn).setOnClickListener { go(urlBar.text.toString()) }
        findViewById<View>(R.id.btnBack).setOnClickListener { if (web.canGoBack()) web.goBack() }
        findViewById<View>(R.id.btnFwd).setOnClickListener { if (web.canGoForward()) web.goForward() }
        findViewById<View>(R.id.btnHome).setOnClickListener { web.loadUrl(home) }
        findViewById<View>(R.id.btnRefresh).setOnClickListener { web.reload() }
        privBtn.setOnClickListener { setPrivate(!privateMode) }
        findViewById<View>(R.id.btnList).setOnClickListener { showMenu() }
        fab.setOnClickListener { showVideos() }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    customView != null -> web.webChromeClient?.onHideCustomView()
                    web.canGoBack() -> web.goBack()
                    else -> { isEnabled = false; onBackPressedDispatcher.onBackPressed() }
                }
            }
        })

        web.loadUrl(home)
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

    // ---------- Private mode ----------
    private fun wipe() {
        web.clearCache(true); web.clearHistory(); web.clearFormData()
        CookieManager.getInstance().removeAllCookies(null)
        CookieManager.getInstance().flush()
        WebStorage.getInstance().deleteAllData()
    }

    private fun setPrivate(on: Boolean) {
        privateMode = on
        web.settings.cacheMode = if (on) WebSettings.LOAD_NO_CACHE else WebSettings.LOAD_DEFAULT
        web.settings.saveFormData = false
        wipe()
        if (on) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        topBar.setBackgroundColor(if (on) 0xFF3B1F5C.toInt() else 0xFF14161A.toInt())
        privBtn.setBackgroundColor(if (on) 0xFF7A4BC4.toInt() else 0)
        if (!on) privBtn.setBackgroundResource(R.drawable.key_bg)
        toast(if (on) "Private mode ON - nothing is kept, screenshots blocked" else "Private mode OFF - data cleared")
        web.reload()
    }

    private fun showMenu() {
        AlertDialog.Builder(this)
            .setItems(arrayOf("Detected videos", "Clear all browsing data", "Where are my downloads?")) { _, i ->
                when (i) {
                    0 -> showVideos()
                    1 -> { wipe(); toast("Cleared") }
                    2 -> AlertDialog.Builder(this)
                        .setMessage("Direct videos (mp4/webm...): Downloads/SecureVideo\nStreams (m3u8): Android/data/com.shashika.securevideo/files/Movies")
                        .setPositiveButton("OK", null).show()
                }
            }.show()
    }

    // ---------- Video detection ----------
    private fun addVideo(url: String, trusted: Boolean) {
        if (!url.startsWith("https://") && !url.startsWith("http://")) return
        if (!trusted && !videoExt.containsMatchIn(url)) return
        runOnUiThread {
            if (found.size >= 40 || found.containsKey(url)) return@runOnUiThread
            found[url] = VideoItem(url, nameFor(url), web.url)
            updateFab()
        }
    }

    private fun nameFor(url: String): String {
        val seg = Uri.parse(url).lastPathSegment ?: ""
        return if (videoExt.containsMatchIn(seg + "?")) seg
        else (web.title ?: "video").take(40) + ".mp4"
    }

    private fun updateFab() {
        fab.visibility = if (found.isEmpty()) View.GONE else View.VISIBLE
        fab.text = "⬇ Download (${found.size})"
    }

    private fun showVideos() {
        if (found.isEmpty()) { toast("No video detected on this page yet. Press play first."); return }
        val items = found.values.toList()
        val labels = items.map { it.name.take(50) + "\n" + (Uri.parse(it.url).host ?: "") }.toTypedArray()
        AlertDialog.Builder(this).setTitle("Tap a video to download")
            .setItems(labels) { _, i -> startDownload(items[i]) }.show()
    }

    // ---------- Downloading ----------
    private fun safeName(n: String) = n.replace(Regex("[^A-Za-z0-9._-]"), "_").take(80).ifBlank { "video.mp4" }

    private fun hasStoragePermission(): Boolean {
        if (Build.VERSION.SDK_INT > 28) return true
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED) return true
        ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE), 2)
        toast("Allow storage, then tap download again")
        return false
    }

    private fun startDownload(v: VideoItem) {
        if (!hasStoragePermission()) return
        val name = safeName(v.name)
        if (v.url.contains(".m3u8", ignoreCase = true)) downloadHls(v, name.substringBeforeLast('.') + ".ts")
        else {
            val req = DownloadManager.Request(Uri.parse(v.url))
                .setTitle(name)
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, "SecureVideo/$name")
                .addRequestHeader("User-Agent", web.settings.userAgentString)
            v.referer?.let { req.addRequestHeader("Referer", it) }
            CookieManager.getInstance().getCookie(v.url)?.let { req.addRequestHeader("Cookie", it) }
            (getSystemService(DOWNLOAD_SERVICE) as DownloadManager).enqueue(req)
            toast("Download started")
        }
    }

    private fun downloadHls(v: VideoItem, name: String) {
        val headers = HashMap<String, String>()
        headers["User-Agent"] = web.settings.userAgentString
        v.referer?.let { headers["Referer"] = it }
        CookieManager.getInstance().getCookie(v.url)?.let { headers["Cookie"] = it }
        val out = File(getExternalFilesDir(Environment.DIRECTORY_MOVIES), name)
        val id = notifId++
        val nm = getSystemService(NotificationManager::class.java)
        fun note(text: String, done: Boolean, cur: Int = 0, max: Int = 0) {
            val b = NotificationCompat.Builder(this, "dl")
                .setSmallIcon(if (done) android.R.drawable.stat_sys_download_done else android.R.drawable.stat_sys_download)
                .setContentTitle(name).setContentText(text).setOngoing(!done).setOnlyAlertOnce(true)
            if (!done) b.setProgress(max, cur, max == 0)
            try { nm.notify(id, b.build()) } catch (_: SecurityException) {}
        }
        toast("Stream download started")
        note("Starting...", false)
        Thread {
            try {
                Hls.download(v.url, headers, out) { c, t -> note("$c / $t", false, c, t) }
                note("Saved: Movies/$name", true)
            } catch (e: Exception) {
                note("Failed: ${e.message}", true)
                runOnUiThread { toast("Failed: ${e.message}") }
            }
        }.start()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26)
            getSystemService(NotificationManager::class.java)
                .createNotificationChannel(NotificationChannel("dl", "Downloads", NotificationManager.IMPORTANCE_LOW))
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    override fun onDestroy() {
        if (privateMode) wipe()
        web.destroy()
        super.onDestroy()
    }
}

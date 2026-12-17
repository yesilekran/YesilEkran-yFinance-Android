package com.yesilekran.app

import android.annotation.SuppressLint
import android.Manifest
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ApplicationInfo
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Base64
import android.webkit.JavascriptInterface
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.Toast
import androidx.activity.addCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import com.chaquo.python.Python
import java.io.File

/** YeşilEkran-yFinance ana ekranı: uygulama içindeki Python sunucusunu başlatır, arayüzü WebView'de gösterir. */
class MainActivity : AppCompatActivity() {

    companion object {
        const val PORT = 8765
        /** Uygulama ekranda mı (öndeyken bildirimi arayüz kendi içinde gösterir). */
        @Volatile var visible = false
    }

    private lateinit var web: WebView
    private var fileCb: ValueCallback<Array<Uri>>? = null
    private var shim: String = ""
    @Volatile private var pageOk = false
    private var tries = 0

    /** Arayüz ~12 sn içinde açılmazsa: önce yerel sunucuyu yenile; yine olmazsa süreci kapatıp yeniden aç (ayarlardan zorla durdurmaya gerek kalmaz). */
    private fun scheduleWatchdog() {
        web.postDelayed({
            if (pageOk || isFinishing || isDestroyed) return@postDelayed
            tries++
            if (tries == 1) {
                Thread {
                    try { Python.getInstance().getModule("android_main").callAttr("ensure_server", filesDir.absolutePath, PORT) } catch (_: Throwable) {}
                    runOnUiThread { if (!pageOk) { web.stopLoading(); web.loadUrl("http://127.0.0.1:$PORT/YesilEkran-yFinance.html") } }
                }.start()
                scheduleWatchdog()
            } else restartProcess()
        }, 12000)
    }

    private fun restartProcess() {
        try {
            val i = packageManager.getLaunchIntentForPackage(packageName)?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            if (i != null) {
                val pi = PendingIntent.getActivity(this, 1, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_CANCEL_CURRENT)
                (getSystemService(Context.ALARM_SERVICE) as AlarmManager).set(AlarmManager.RTC, System.currentTimeMillis() + 800, pi)
            }
        } catch (_: Exception) {}
        android.os.Process.killProcess(android.os.Process.myPid())
    }

    private val picker = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        fileCb?.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(r.resultCode, r.data))
        fileCb = null
    }

    private val notifPerm = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    private fun askNotifPermission() {
        if (Build.VERSION.SDK_INT >= 33 && !Notifier.hasPermission(this)) {
            try { notifPerm.launch(Manifest.permission.POST_NOTIFICATIONS) } catch (_: Exception) {}
        }
    }

    private fun pyWatcher(fn: String, vararg args: Any) {
        Thread {
            try { Python.getInstance().getModule("alarm_watcher").callAttr(fn, *args) } catch (_: Throwable) {}
        }.start()
    }

    private fun alarmCount(): Int = getSharedPreferences("yesilekran", Context.MODE_PRIVATE).getInt("alarmCount", 0)

    override fun onStart() {
        super.onStart()
        visible = true
        PowerCtl.cancelWake()                       // ekrandayken arayüz alarmları kendisi izler
        pyWatcher("set_foreground", true)
        if (::web.isInitialized) web.evaluateJavascript("window.__pcFg&&window.__pcFg(true)", null)
    }

    override fun onStop() {
        visible = false
        pyWatcher("set_foreground", false)
        if (alarmCount() > 0) PowerCtl.scheduleWake(20_000L)   // arka plan kontrol zinciri (kalıcı servis/bildirim yok)
        super.onStop()
    }

    /** Ekran yok olurken WebView'ı gerçekten kapat: açık kalan canlı akış bağlantıları yerel sunucuya (127.0.0.1) yapılan
     *  süreç genelindeki bağlantı sınırını doldurup sonraki açılışta sayfanın hiç yüklenmemesine yol açıyordu. */
    override fun onDestroy() {
        try {
            if (::web.isInitialized) {
                web.stopLoading()
                web.loadUrl("about:blank")
                web.webViewClient = WebViewClient()
                web.webChromeClient = WebChromeClient()
                (web.parent as? android.view.ViewGroup)?.removeView(web)
                web.removeAllViews()
                web.destroy()
            }
        } catch (_: Throwable) {}
        super.onDestroy()
    }

    @SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppContext.ctx = applicationContext
        Notifier.ensureChannels(this)
        askNotifPermission()

        web = WebView(this)
        web.setBackgroundColor(0xFF14110D.toInt())
        setContentView(web)

        if ((applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            WebView.setWebContentsDebuggingEnabled(true)
        }
        val s = web.settings
        s.javaScriptEnabled = true
        s.domStorageEnabled = true
        s.allowFileAccess = false
        s.allowContentAccess = false
        s.mediaPlaybackRequiresUserGesture = false
        web.addJavascriptInterface(JsBridge(), "AndroidBridge")

        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val u = request.url
                if (u.host == "127.0.0.1") return false
                try { startActivity(Intent(Intent.ACTION_VIEW, u)) } catch (_: Exception) {}
                return true
            }
            override fun onPageFinished(view: WebView, url: String?) {
                if (url != null && url.startsWith("http://127.0.0.1")) pageOk = true
                if (shim.isNotEmpty()) view.evaluateJavascript(shim, null)
            }
        }
        web.webChromeClient = object : WebChromeClient() {
            override fun onJsAlert(view: WebView?, url: String?, message: String?, result: JsResult): Boolean {
                AlertDialog.Builder(this@MainActivity).setMessage(message)
                    .setPositiveButton("Tamam") { _, _ -> result.confirm() }
                    .setOnCancelListener { result.confirm() }.show()
                return true
            }
            override fun onJsConfirm(view: WebView?, url: String?, message: String?, result: JsResult): Boolean {
                AlertDialog.Builder(this@MainActivity).setMessage(message)
                    .setPositiveButton("Tamam") { _, _ -> result.confirm() }
                    .setNegativeButton("İptal") { _, _ -> result.cancel() }
                    .setOnCancelListener { result.cancel() }.show()
                return true
            }
            override fun onJsPrompt(view: WebView?, url: String?, message: String?, defaultValue: String?, result: JsPromptResult): Boolean {
                val et = EditText(this@MainActivity)
                et.setText(defaultValue ?: "")
                AlertDialog.Builder(this@MainActivity).setMessage(message).setView(et)
                    .setPositiveButton("Tamam") { _, _ -> result.confirm(et.text.toString()) }
                    .setNegativeButton("İptal") { _, _ -> result.cancel() }
                    .setOnCancelListener { result.cancel() }.show()
                return true
            }
            override fun onShowFileChooser(view: WebView?, cb: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean {
                fileCb?.onReceiveValue(null)
                fileCb = cb
                return try {
                    picker.launch(params.createIntent())
                    true
                } catch (e: Exception) {
                    fileCb = null
                    false
                }
            }
        }

        // Geri tuşu uygulamayı kapatmaz, arka plana alır (sunucu ve canlı akış açık kalır)
        onBackPressedDispatcher.addCallback(this) { moveTaskToBack(true) }

        web.loadDataWithBaseURL(
            null,
            "<html><body style='background:#14110d;color:#a39a88;font-family:sans-serif;padding:28px'>YeşilEkran-yFinance başlatılıyor…</body></html>",
            "text/html", "utf-8", null
        )
        Thread { startServer() }.start()
        scheduleWatchdog()
    }

    private fun startServer() {
        try {
            val app = File(filesDir, "app").apply { mkdirs() }
            assets.open("YesilEkran-yFinance.html").use { i -> File(app, "YesilEkran-yFinance.html").outputStream().use { o -> i.copyTo(o) } }
            for (name in listOf("bist_symbols.json", "world_markets.json")) {
                try { assets.open(name).use { i -> File(app, name).outputStream().use { o -> i.copyTo(o) } } } catch (_: Exception) {}
            }
            shim = assets.open("shim.js").bufferedReader().use { it.readText() }

            Python.getInstance().getModule("android_main").callAttr("start", filesDir.absolutePath, PORT)
            runOnUiThread { web.loadUrl("http://127.0.0.1:$PORT/YesilEkran-yFinance.html") }
        } catch (t: Throwable) {
            val msg = (t.message ?: t.toString()).replace("&", "&amp;").replace("<", "&lt;")
            runOnUiThread {
                web.loadDataWithBaseURL(
                    null,
                    "<html><body style='background:#14110d;color:#f2495c;font-family:monospace;padding:20px;white-space:pre-wrap'>Başlatılamadı:\n$msg</body></html>",
                    "text/html", "utf-8", null
                )
            }
        }
    }

    inner class JsBridge {
        /** Aktif fiyat alarmlarını Python izleyicisine iletir; sayıyı saklar (arka plan kontrolü AlarmManager ile yapılır; alarm yoksa zincir iptal edilir). */
        @JavascriptInterface
        fun syncAlarms(json: String, count: Int) {
            pyWatcher("set_alarms", json)
            getSharedPreferences("yesilekran", Context.MODE_PRIVATE).edit().putInt("alarmCount", count).apply()
            if (count > 0) runOnUiThread { askNotifPermission() } else PowerCtl.cancelWake()
        }

        /** Arka planda tetiklenen alarmlar (JSON dizisi); okununca temizlenir. */
        @JavascriptInterface
        fun takeFired(): String = try {
            Python.getInstance().getModule("alarm_watcher").callAttr("take_fired").toString()
        } catch (_: Throwable) { "[]" }

        /** Arayüzde tetiklenen alarm için sistem bildirimi (uygulama ekrandayken arayüz kendi bildirimini gösterir). */
        @JavascriptInterface
        fun showNotification(title: String, text: String, key: String) {
            if (!visible) Notifier.notifyAlarm(title, text, key)
        }

        /** Arayüzdeki "indir" bağlantıları (.pine, .txt, PNG) -> Android paylaşım menüsü */
        @JavascriptInterface
        fun saveFile(name: String, b64: String, mime: String) {
            try {
                val safe = name.replace(Regex("[\\\\/:*?\"<>|]"), "_")
                val dir = File(cacheDir, "exports").apply { mkdirs() }
                val f = File(dir, safe)
                f.writeBytes(Base64.decode(b64, Base64.DEFAULT))
                val uri = FileProvider.getUriForFile(this@MainActivity, "$packageName.fileprovider", f)
                val send = Intent(Intent.ACTION_SEND)
                    .setType(if (mime.isEmpty()) "application/octet-stream" else mime)
                    .putExtra(Intent.EXTRA_STREAM, uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                runOnUiThread { startActivity(Intent.createChooser(send, safe)) }
            } catch (e: Exception) {
                runOnUiThread { Toast.makeText(this@MainActivity, "Dosya kaydedilemedi: ${e.message}", Toast.LENGTH_LONG).show() }
            }
        }
    }
}

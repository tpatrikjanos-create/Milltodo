package hu.milltodo

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.service.quicksettings.TileService
import android.speech.RecognizerIntent
import android.util.Base64
import android.webkit.JavascriptInterface
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.webkit.WebViewAssetLoader
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream

class MainActivity : ComponentActivity() {

    private lateinit var web: WebView
    private var pendingFileChooser: ValueCallback<Array<Uri>>? = null
    private var pendingAction: String? = null   // indításkor érkezett művelet (widget, értesítés, megosztás)
    private var pageReady = false

    private val pickImages = registerForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        pendingFileChooser?.onReceiveValue(if (uris.isNullOrEmpty()) null else uris.toTypedArray())
        pendingFileChooser = null
    }
    private val speech = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val txt = r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull() ?: ""
        if (txt.isNotEmpty()) web.evaluateJavascript("window.mtVoice && window.mtVoice(${JSONObject.quote(txt)})", null)
    }
    private val notifPerm = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        Toast.makeText(this, if (ok) "Értesítések bekapcsolva" else "Az értesítés nincs engedélyezve", Toast.LENGTH_SHORT).show()
        exactAlarmCheck()
    }

    inner class Bridge {
        @JavascriptInterface
        fun setSession(json: String) {
            val p = Store.prefs(this@MainActivity).edit().putString("session", json)
            try { val j = JSONObject(json); if (j.optString("refresh").isNotEmpty()) p.putString("refresh", j.optString("refresh")).putLong("tokExp", 0) } catch (e: Exception) {}
            p.apply()
            Alarms.startSync(this@MainActivity)
        }

        // A riasztásokat és a widgeteket a telefon maga számolja: amíg az app nyitva van, minden változáskor
        // megkapja a friss adatot; zárt appnál a háttérfeladat 15 percenként frissít.
        @JavascriptInterface
        fun setAlarms(json: String) {}

        @JavascriptInterface
        fun setWidget(json: String) {}

        @JavascriptInterface
        fun setData(json: String) {
            try { Data.apply("", JSONObject(json), false) } catch (e: Exception) { return }
            Data.saveSoon(this@MainActivity)
            runOnUiThread { Ops.after(this@MainActivity) }
        }

        @JavascriptInterface
        fun voice() = runOnUiThread { startVoice() }

        @JavascriptInterface
        fun openNote(id: String) = runOnUiThread {
            val i = packageManager.getLaunchIntentForPackage("hu.millnotes")
            if (i == null) Toast.makeText(this@MainActivity, "A MillNotes nincs telepítve", Toast.LENGTH_SHORT).show()
            else startActivity(i.putExtra("openNote", id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }

        @JavascriptInterface
        fun perms() = runOnUiThread { askPerms(true) }

        @JavascriptInterface
        fun takeAction(): String {
            val s = pendingAction ?: ""
            pendingAction = null
            pageReady = true
            return s
        }
    }

    private fun startVoice() {
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "hu-HU")
            .putExtra(RecognizerIntent.EXTRA_PROMPT, "Mondd, mit írjak fel")
        try { speech.launch(i) } catch (e: ActivityNotFoundException) { Toast.makeText(this, "Nincs hangfelismerő a telefonon", Toast.LENGTH_SHORT).show() }
    }

    private fun askPerms(explicit: Boolean) {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) notifPerm.launch(Manifest.permission.POST_NOTIFICATIONS)
        else if (explicit) { exactAlarmCheck(); Toast.makeText(this, "Az értesítések engedélyezve vannak", Toast.LENGTH_SHORT).show() }
    }
    private fun exactAlarmCheck() {
        val am = getSystemService(AlarmManager::class.java)
        if (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms()) {
            try { startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:$packageName"))) } catch (e: Exception) {}
        }
    }

    private fun openExternal(url: String) {
        val uri = Uri.parse(url)
        if (uri.scheme != "http" && uri.scheme != "https") return
        try { startActivity(Intent(Intent.ACTION_VIEW, uri)) } catch (e: ActivityNotFoundException) {}
    }

    /** Megosztott kép: kicsinyítve, JPEG-ként, data URL-ben megy a webes részhez. */
    private fun imageData(uri: Uri): String? = try {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) }
        var s = 1; while (maxOf(o.outWidth, o.outHeight) / s > 2560) s *= 2
        val bmp = contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = s }) }
        if (bmp == null) null else {
            val k = minOf(1f, 1280f / maxOf(bmp.width, bmp.height))
            val sc = if (k < 1f) Bitmap.createScaledBitmap(bmp, (bmp.width * k).toInt(), (bmp.height * k).toInt(), true) else bmp
            val out = ByteArrayOutputStream(); sc.compress(Bitmap.CompressFormat.JPEG, 72, out)
            "data:image/jpeg;base64," + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
        }
    } catch (e: Exception) { null }

    private fun handleIntent(intent: Intent?) {
        intent ?: return
        var act: String? = intent.getStringExtra("mtAction")
        if (intent.action == Intent.ACTION_SEND) {
            val o = JSONObject().put("a", "share")
                .put("text", intent.getStringExtra(Intent.EXTRA_TEXT) ?: "")
                .put("subject", intent.getStringExtra(Intent.EXTRA_SUBJECT) ?: "")
            if (intent.type?.startsWith("image/") == true) {
                @Suppress("DEPRECATION")
                val uri = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java) else intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
                uri?.let { imageData(it) }?.let { o.put("img", it) }
            }
            act = o.toString()
        }
        intent.removeExtra("mtAction")
        if (act.isNullOrEmpty()) return
        if (pageReady) web.evaluateJavascript("window.mtAction && window.mtAction(${JSONObject.quote(act)})", null)
        else pendingAction = act
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Alarms.channels(this)

        val loader = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .build()

        web = WebView(this)
        web.setBackgroundColor(0xFF07110F.toInt())
        setContentView(web)
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.addJavascriptInterface(Bridge(), "MillAndroid")

        web.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                loader.shouldInterceptRequest(request.url)
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (request.url.host == "appassets.androidplatform.net") return false
                openExternal(request.url.toString()); return true
            }
        }
        web.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(view: WebView?, callback: ValueCallback<Array<Uri>>?, params: FileChooserParams?): Boolean {
                pendingFileChooser?.onReceiveValue(null)
                pendingFileChooser = callback
                pickImages.launch("image/*")
                return true
            }
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                web.evaluateJavascript("(window.appBack && window.appBack()) ? 'y' : 'n'") { r -> if (r != "\"y\"") moveTaskToBack(true) }
            }
        })

        handleIntent(intent)
        web.loadUrl("https://appassets.androidplatform.net/assets/index.html")
        askPerms(false)
        Data.load(this)
        Alarms.startSync(this)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    override fun onPause() {
        super.onPause()
        if (::web.isInitialized) web.evaluateJavascript("window.appPause && window.appPause()", null)
    }
}

/** Gyorsbeállítás-csempe: a lehúzható sávból egy koppintással felvétel a Gyűjtőbe. */
class QuickTile : TileService() {
    @Suppress("DEPRECATION")
    @SuppressLint("StartActivityAndCollapseDeprecated")
    override fun onClick() {
        val i = Intent(this, MainActivity::class.java).putExtra("mtAction", "{\"a\":\"capture\"}")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        if (Build.VERSION.SDK_INT >= 34) startActivityAndCollapse(PendingIntent.getActivity(this, 77, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
        else startActivityAndCollapse(i)
    }
}

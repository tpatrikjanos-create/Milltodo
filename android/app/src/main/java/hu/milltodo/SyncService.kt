package hu.milltodo

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

/**
 * Azonnali szinkron: élő kapcsolat (Firebase SSE) a feladatokkal. Bármelyik eszközön
 * vagy a MillNotes-ban történt változás pár másodpercen belül megjelenik a widgeteken
 * és az értesítésekben, és szól a Google Naptár hídnak is.
 */
class SyncService : Service() {
    @Volatile private var running = false
    private var th: Thread? = null
    private val main = Handler(Looper.getMainLooper())
    private var lastTaskSig = ""
    private val recompute = Runnable {
        Data.saveSoon(this)
        Widgets.refresh(this)
        Alarms.schedule(this, Data.alarms())
        pingCalendar()
    }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, flags: Int, startId: Int): Int {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("sync", "Azonnali szinkron", NotificationManager.IMPORTANCE_MIN).apply { setShowBadge(false) })
        val n = Notification.Builder(this, "sync").setSmallIcon(R.drawable.ic_notif).setContentTitle("MillToDo szinkron")
            .setContentText("A widgetek és az emlékeztetők naprakészek").setOngoing(true)
            .setContentIntent(Widgets.open(this, "{\"a\":\"today\"}", 90)).build()
        try {
            if (Build.VERSION.SDK_INT >= 34) startForeground(7, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) else startForeground(7, n)
        } catch (e: Exception) { stopSelf(); return START_NOT_STICKY }
        Data.load(this)
        if (!running) { running = true; th = Thread { loop() }.also { it.start() } }
        return START_STICKY
    }

    override fun onDestroy() { running = false; th?.interrupt(); super.onDestroy() }

    private fun loop() {
        var backoff = 2000L
        while (running) {
            if (Store.session(this) == null) { Thread.sleep(30000); continue }
            Store.flushOps(this)
            val u = Store.dbUrl(this, "todo")
            if (u == null) { Thread.sleep(backoff); backoff = minOf(backoff * 2, 60000); continue }
            val started = System.currentTimeMillis()
            var con: HttpURLConnection? = null
            try {
                con = URL(u).openConnection() as HttpURLConnection
                con.setRequestProperty("Accept", "text/event-stream")
                con.connectTimeout = 15000; con.readTimeout = 90000
                if (con.responseCode != 200) throw Exception("HTTP " + con.responseCode)
                val r = BufferedReader(InputStreamReader(con.inputStream, Charsets.UTF_8))
                var ev = ""
                backoff = 2000L
                while (running) {
                    val line = r.readLine() ?: break
                    if (line.startsWith("event:")) ev = line.substring(6).trim()
                    else if (line.startsWith("data:")) {
                        val d = line.substring(5).trim()
                        when (ev) {
                            "put", "patch" -> { val j = JSONObject(d); Data.apply(j.optString("path"), j.opt("data"), ev == "patch"); changed() }
                            "auth_revoked", "cancel" -> { Store.forceRefresh(this); break }
                        }
                    }
                    if (System.currentTimeMillis() - started > 50 * 60000L) { Store.forceRefresh(this); break }   // token frissítés
                }
            } catch (e: Exception) {
                try { Thread.sleep(backoff) } catch (x: InterruptedException) {}
                backoff = minOf(backoff * 2, 60000)
            } finally { try { con?.disconnect() } catch (e: Exception) {} }
        }
    }

    private fun changed() { main.removeCallbacks(recompute); main.postDelayed(recompute, 400) }

    /** Ha a feladatok naptárt érintő része változott, azonnal futtatja a Google Naptár hidat. */
    private fun pingCalendar() {
        val hook = Data.obj("meta").optString("gcalHook")
        if (hook.isEmpty()) return
        val sb = StringBuilder()
        for (t in Data.tasks().sortedBy { it.optString("id") }) sb.append(t.optString("id")).append(t.optString("title")).append(t.optString("due")).append(t.optString("time")).append(t.optBoolean("done")).append(t.optInt("prio")).append(t.optInt("dur")).append('|')
        sb.append(Data.obj("calEdits").toString())
        val sig = sb.toString().hashCode().toString()
        if (sig == lastTaskSig) return
        val first = lastTaskSig.isEmpty()
        lastTaskSig = sig
        if (first) return
        Thread { try { val c = URL(hook).openConnection() as HttpURLConnection; c.instanceFollowRedirects = true; c.connectTimeout = 15000; c.readTimeout = 60000; c.responseCode; c.disconnect() } catch (e: Exception) {} }.start()
    }

    companion object {
        fun start(c: Context) {
            if (Store.session(c) == null) return
            try { c.startForegroundService(Intent(c, SyncService::class.java)) } catch (e: Exception) {}
        }
    }
}

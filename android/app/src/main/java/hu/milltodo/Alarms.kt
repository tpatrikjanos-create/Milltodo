package hu.milltodo

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Build
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** Riasztások ütemezése az app által kiszámolt lista alapján. */
object Alarms {
    private const val MAX = 100

    fun schedule(c: Context, list: JSONArray) {
        val am = c.getSystemService(AlarmManager::class.java)
        val p = Store.prefs(c)
        // a korábban ütemezettek törlése (az ismétlődő makacs riasztásokat is)
        for (k in p.getStringSet("alarmKeys", emptySet())!!) am.cancel(pi(c, k, null))
        val keys = mutableSetOf<String>()
        val now = System.currentTimeMillis()
        var n = 0
        for (i in 0 until list.length()) {
            val a = list.getJSONObject(i)
            val at = a.optLong("at")
            if (at < now - 60000 || n >= MAX) continue
            val k = a.optString("k")
            setAt(c, am, at, pi(c, k, a))
            keys.add(k); n++
        }
        p.edit().putStringSet("alarmKeys", keys).apply()
    }

    fun repeatLater(c: Context, a: JSONObject, mins: Int) {
        val am = c.getSystemService(AlarmManager::class.java)
        val k = a.optString("k").substringBefore("#") + "#r"
        val b = JSONObject(a.toString()).put("k", k).put("repeat", true)
        setAt(c, am, System.currentTimeMillis() + mins * 60000L, pi(c, k, b))
        val keys = Store.prefs(c).getStringSet("alarmKeys", emptySet())!!.toMutableSet()
        keys.add(k); Store.prefs(c).edit().putStringSet("alarmKeys", keys).apply()
    }

    private fun setAt(c: Context, am: AlarmManager, at: Long, pi: PendingIntent) {
        val exact = Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()
        if (exact) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
    }

    private fun pi(c: Context, key: String, a: JSONObject?): PendingIntent {
        val i = Intent(c, AlarmReceiver::class.java).setAction("mt.alarm.$key")
        if (a != null) i.putExtra("a", a.toString())
        return PendingIntent.getBroadcast(c, key.hashCode(), i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    fun channels(c: Context) {
        val nm = c.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("tasks", "Feladat-emlékeztetők", NotificationManager.IMPORTANCE_HIGH).apply { enableLights(true); lightColor = Color.GREEN })
        nm.createNotificationChannel(NotificationChannel("sticky", "Makacs (fontos) feladatok", NotificationManager.IMPORTANCE_HIGH).apply { enableVibration(true) })
        nm.createNotificationChannel(NotificationChannel("daily", "Napi összefoglaló és napzárás", NotificationManager.IMPORTANCE_DEFAULT))
    }

    /** Háttérszinkron: 15 percenként lekéri a friss riasztásokat és widget-adatot. */
    fun startSync(c: Context, now: Boolean = false) {
        val wm = WorkManager.getInstance(c)
        wm.enqueueUniquePeriodicWork("mtSync", ExistingPeriodicWorkPolicy.KEEP, PeriodicWorkRequestBuilder<SyncWorker>(15, TimeUnit.MINUTES).build())
        if (now) wm.enqueue(OneTimeWorkRequestBuilder<SyncWorker>().build())
    }
}

class SyncWorker(c: Context, p: WorkerParameters) : Worker(c, p) {
    override fun doWork(): Result {
        val c = applicationContext
        if (Store.session(c) == null) return Result.success()
        Store.flushOps(c)
        val w = Store.get(c, "todo_out/widget")
        val a = Store.get(c, "todo_out/alarms")
        if (w != null && w != "null") {
            val old = Store.widget(c).optLong("at", 0)
            val nw = try { JSONObject(w).optLong("at", 0) } catch (e: Exception) { 0L }
            if (nw >= old) {
                Store.saveOut(c, w, if (a != null && a != "null") a else null, true)
                if (a != null && a != "null") Alarms.schedule(c, JSONArray(a))
            }
        }
        Widgets.refresh(c)
        return Result.success()
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        Alarms.channels(c)
        Alarms.schedule(c, Store.alarms(c))
        Alarms.startSync(c, true)
    }
}

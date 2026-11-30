package hu.milltodo

import android.app.Activity
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import org.json.JSONObject

object Notif {
    private const val ACCENT = 0xFF34D399.toInt()

    fun appIntent(c: Context, action: JSONObject, req: Int): PendingIntent {
        val i = Intent(c, MainActivity::class.java).putExtra("mtAction", action.toString())
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        return PendingIntent.getActivity(c, req, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }
    fun actIntent(c: Context, op: String, a: JSONObject, req: Int): PendingIntent {
        val i = Intent(c, ActionReceiver::class.java).setAction("mt.$op.$req").putExtra("op", op).putExtra("a", a.toString())
        return PendingIntent.getBroadcast(c, req, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }
    fun nid(a: JSONObject) = (a.optString("task").ifEmpty { a.optString("k") }).hashCode()

    fun show(c: Context, a: JSONObject) {
        val kind = a.optString("kind")
        val sticky = a.optBoolean("sticky")
        val id = nid(a)
        val ch = if (sticky) "sticky" else if (kind == "task" || kind == "wait") "tasks" else "daily"
        val b = Notification.Builder(c, ch)
            .setSmallIcon(R.drawable.ic_notif)
            .setColor(ACCENT)
            .setContentTitle(a.optString("title"))
            .setContentText(a.optString("body"))
            .setStyle(Notification.BigTextStyle().bigText(a.optString("body")))
            .setAutoCancel(!sticky)
            .setOngoing(sticky)
            .setCategory(if (kind == "task") Notification.CATEGORY_REMINDER else Notification.CATEGORY_STATUS)
            .setShowWhen(true)
        val task = a.optString("task")
        when (kind) {
            "task", "wait" -> {
                b.setContentIntent(appIntent(c, JSONObject().put("a", "task").put("id", task), id))
                b.addAction(Notification.Action.Builder(null, "✓ Kész", actIntent(c, "done", a, id)).build())
                b.addAction(Notification.Action.Builder(null, "+1 óra", actIntent(c, "snooze", a, id + 1)).build())
                b.addAction(Notification.Action.Builder(null, "Holnap", actIntent(c, "tomorrow", a, id + 2)).build())
                if (sticky) b.setDeleteIntent(actIntent(c, "repost", a, id + 3))
            }
            "morning" -> {
                b.setContentIntent(appIntent(c, JSONObject().put("a", "today"), id))
                b.addAction(Notification.Action.Builder(null, "Átválogatás", appIntent(c, JSONObject().put("a", "triage"), id + 1)).build())
            }
            "evening" -> {
                b.setContentIntent(appIntent(c, JSONObject().put("a", "today"), id))
                b.addAction(Notification.Action.Builder(null, "Mind holnapra", actIntent(c, "roll", a, id + 1)).build())
            }
            "review" -> b.setContentIntent(appIntent(c, JSONObject().put("a", "review"), id))
            "inbox" -> b.setContentIntent(appIntent(c, JSONObject().put("a", "inbox"), id))
            else -> b.setContentIntent(appIntent(c, JSONObject().put("a", "today"), id))
        }
        val n = b.build()
        if (sticky) n.flags = n.flags or Notification.FLAG_NO_CLEAR or Notification.FLAG_ONGOING_EVENT
        try { c.getSystemService(NotificationManager::class.java).notify(id, n) } catch (e: SecurityException) {}
    }
    fun cancel(c: Context, a: JSONObject) = c.getSystemService(NotificationManager::class.java).cancel(nid(a))
}

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val a = try { JSONObject(i.getStringExtra("a") ?: return) } catch (e: Exception) { return }
        Alarms.channels(c)
        val task = a.optString("task")
        if (task.isNotEmpty()) {
            if (Store.isHandled(c, task, a.optString("d"))) return
            // ha közben (bárhol) kész lett vagy átkerült, már nem jelez
            Data.load(c)
            val t = Data.task(task)
            if (t == null || t.optBoolean("done") || (a.optString("d").isNotEmpty() && Data.due(t) != a.optString("d"))) return
        }
        Notif.show(c, a)
        if (a.optBoolean("sticky")) Alarms.repeatLater(c, a, 10)
    }
}

class ActionReceiver : BroadcastReceiver() {
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    override fun onReceive(c: Context, i: Intent) {
        val op = i.getStringExtra("op") ?: return
        val a = try { JSONObject(i.getStringExtra("a") ?: "{}") } catch (e: Exception) { JSONObject() }
        val task = a.optString("task")
        val pr = goAsync()
        Thread {
            try {
                when (op) {
                    "repost" -> {   // a makacs értesítést lesöpörték: visszajön
                        Thread.sleep(2500)
                        if (task.isEmpty() || !Store.isHandled(c, task, a.optString("d"))) Notif.show(c, a)
                    }
                    "done", "snooze", "tomorrow" -> {
                        Notif.cancel(c, a)
                        Store.markHandled(c, task, a.optString("d"))
                        Data.load(c)
                        main.post {
                            when (op) { "done" -> Ops.complete(c, task); "snooze" -> Ops.snooze(c, task, 60); else -> Ops.moveTo(c, task, Data.addD(Data.today(), 1)) }
                        }
                    }
                    "roll" -> { Notif.cancel(c, a); Data.load(c); main.post { Ops.rollTomorrow(c) } }
                }
            } finally { pr.finish() }
        }.start()
    }
}


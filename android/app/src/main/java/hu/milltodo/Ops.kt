package hu.milltodo

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDateTime

/** Feladatműveletek közvetlenül a telefonról (widget, értesítés): azonnal a helyi másolatba, majd a Firebase-be. */
object Ops {
    private val main = Handler(Looper.getMainLooper())
    private fun rid() = (1..9).map { "abcdefghijkmnopqrstuvwxyz23456789".random() }.joinToString("")

    private fun write(c: Context, path: String, v: JSONObject?) {
        Data.apply(path, v ?: JSONObject.NULL, false)
        Data.saveSoon(c)
        Thread { if (v == null) Store.delete(c, "todo/$path") else Store.put(c, "todo/$path", v.toString()) }.start()
        if (path.startsWith("tasks/")) { main.removeCallbacks(ping); main.postDelayed(ping, 2500) }
    }
    /** a Google Naptár hidat azonnal futtatja (ha be van állítva) */
    private val ping = Runnable {
        val hook = Data.obj("meta").optString("gcalHook")
        if (hook.isNotEmpty()) Thread { try { val con = java.net.URL(hook).openConnection() as java.net.HttpURLConnection; con.connectTimeout = 15000; con.readTimeout = 60000; con.responseCode; con.disconnect() } catch (e: Exception) {} }.start()
    }
    private fun saveTask(c: Context, t: JSONObject) { t.put("modified", System.currentTimeMillis()); write(c, "tasks/" + t.optString("id"), t) }
    private fun copy(id: String): JSONObject? = Data.task(id)?.let { JSONObject(it.toString()) }
    fun after(c: Context) { Widgets.refresh(c); Alarms.schedule(c, Data.alarms()) }

    /** ha a helyi másolat még üres (hidegindítás), az app dolgozza fel a műveletet */
    private fun fallback(c: Context, o: JSONObject): Nothing? { Store.op(c, o); return null }

    fun complete(c: Context, id: String) {
        val t = copy(id) ?: fallback(c, JSONObject().put("op", "done").put("id", id)) ?: return
        val prev = JSONObject(t.toString())
        val T = Data.today()
        var logKey: String? = null
        val due = Data.due(t)
        val rec = t.optString("rec").takeIf { it.isNotEmpty() && it != "null" }
        if (rec != null && due != null) {
            var n = Data.advRec(rec, due)
            if (due < T) while (n <= T) n = Data.advRec(rec, n)
            logKey = "l" + rid()
            write(c, "log/$logKey", JSONObject().put("t", t.optString("title")).put("p", t.optString("projectId").ifEmpty { JSONObject.NULL }).put("at", System.currentTimeMillis()).put("task", id))
            t.put("due", n).put("postponed", 0); t.remove("wait")
            saveTask(c, t)
        } else {
            t.put("done", true).put("doneAt", System.currentTimeMillis())
            saveTask(c, t)
            for (s in Data.tasks().filter { it.optString("parentId") == id && !it.optBoolean("done") }) { val x = JSONObject(s.toString()); x.put("done", true).put("doneAt", System.currentTimeMillis()); saveTask(c, x) }
            reflectNote(c, t)
        }
        Data.recent[id] = Triple(prev, System.currentTimeMillis(), logKey)
        main.postDelayed({ Data.recent.entries.removeAll { System.currentTimeMillis() - it.value.second > 5500 }; Widgets.refresh(c) }, 6000)
        Store.markHandled(c, id, due ?: "")
        after(c)
    }

    fun undo(c: Context, id: String) {
        val r = Data.recent.remove(id) ?: return
        saveTask(c, JSONObject(r.first.toString()))
        r.third?.let { write(c, "log/$it", null) }
        reflectNote(c, r.first)
        after(c)
    }

    fun moveTo(c: Context, id: String, due: String?) {
        val t = copy(id) ?: (if (due == Data.addD(Data.today(), 1)) fallback(c, JSONObject().put("op", "tomorrow").put("id", id)) else null) ?: return
        val old = Data.due(t)
        if (due == null) { t.remove("due"); t.remove("time") } else t.put("due", due)
        if (old != null && old <= Data.today() && (due == null || due > old)) t.put("postponed", t.optInt("postponed") + 1)
        saveTask(c, t)
        setOrder(c, id, 0, false)
        after(c)
    }

    /** Halasztás: ismétlődőnél a következő alkalom, egyébként +1 óra. */
    fun skip(c: Context, id: String) {
        val t = copy(id) ?: return
        val rec = t.optString("rec").takeIf { it.isNotEmpty() && it != "null" }
        val due = Data.due(t)
        if (rec != null && due != null) {
            var n = Data.advRec(rec, due)
            while (n <= Data.today()) n = Data.advRec(rec, n)
            t.put("due", n)
        } else {
            val x = LocalDateTime.now().plusHours(1)
            t.put("due", x.toLocalDate().toString()).put("time", "%02d:%02d".format(x.hour, x.minute))
        }
        t.put("postponed", t.optInt("postponed") + 1)
        saveTask(c, t)
        after(c)
    }

    fun setPrio(c: Context, id: String, p: Int) {
        val t = copy(id) ?: return
        t.put("prio", p)
        if (p == 1 && Data.set().optBoolean("p1sticky")) t.put("sticky", true)
        saveTask(c, t); after(c)
    }

    /** Sorszám a mai tervben (0 = sorszám törlése). */
    fun setOrder(c: Context, id: String, n: Int, refresh: Boolean = true) {
        val cur = Data.plan(); val list = ArrayList<String>()
        for (i in 0 until cur.length()) if (cur.optString(i) != id) list.add(cur.optString(i))
        if (n <= 0 && list.size == cur.length()) return
        if (n > 0) list.add(minOf(n - 1, list.size), id)
        write(c, "meta/plan", JSONObject().put("date", Data.today()).put("order", JSONArray(list)))
        if (refresh) after(c)
    }

    fun delete(c: Context, id: String) {
        for (s in Data.tasks().filter { it.optString("parentId") == id }) write(c, "tasks/" + s.optString("id"), null)
        write(c, "tasks/$id", null)
        setOrder(c, id, 0, false)
        after(c)
    }

    fun snooze(c: Context, id: String, mins: Int) {
        val t = copy(id) ?: fallback(c, JSONObject().put("op", "snooze").put("id", id).put("mins", mins)) ?: return
        val x = LocalDateTime.now().plusMinutes(mins.toLong())
        t.put("due", x.toLocalDate().toString()).put("time", "%02d:%02d".format(x.hour, x.minute)).put("postponed", t.optInt("postponed") + 1)
        saveTask(c, t); after(c)
    }

    fun rollTomorrow(c: Context) {
        val tm = Data.addD(Data.today(), 1)
        for (t in Data.open().filter { Data.isToday(it) }) { val x = JSONObject(t.toString()); x.put("due", tm).put("postponed", x.optInt("postponed") + 1); saveTask(c, x) }
        after(c)
    }

    /** Ha a feladat MillNotes-jegyzetből jött, a sor áthúzása vagy visszaállítása. */
    private val LINE = Regex("""^(\s*!!\s+)(.*?)(\s*‹t:([a-z0-9]+)›)\s*$""")
    fun reflectNote(c: Context, t: JSONObject) {
        val nid = t.optJSONObject("src")?.optString("note").orEmpty()
        if (nid.isEmpty()) return
        val id = t.optString("id"); val done = t.optBoolean("done")
        Thread {
            val s = Store.get(c, "items/$nid") ?: return@Thread
            val n = try { JSONObject(s) } catch (e: Exception) { return@Thread }
            val lines = n.optString("content").split("\n").toMutableList(); var ch = false
            for (i in lines.indices) {
                val m = LINE.find(lines[i]) ?: continue
                if (m.groupValues[4] != id) continue
                val body = m.groupValues[2]; val isDone = body.startsWith("~~") && body.endsWith("~~") && body.length >= 4
                if (isDone == done) continue
                val txt = if (isDone) body.substring(2, body.length - 2) else body
                lines[i] = m.groupValues[1] + (if (done) "~~$txt~~" else txt) + " ‹t:$id›"; ch = true
            }
            if (ch) { n.put("content", lines.joinToString("\n")).put("modified", System.currentTimeMillis()); Store.put(c, "items/$nid", n.toString()) }
        }.start()
    }
}

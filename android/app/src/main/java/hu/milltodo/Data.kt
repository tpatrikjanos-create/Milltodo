package hu.milltodo

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

/**
 * A users/<uid>/todo ág helyi másolata a telefonon. Az előtérszolgáltatás élőben frissíti,
 * ebből számolódnak a widgetek és az értesítések, és ide írnak azonnal a widget-műveletek.
 */
object Data {
    @Volatile var root: JSONObject = JSONObject()
    private var loaded = false
    private val main = Handler(Looper.getMainLooper())
    /** nemrég kipipált feladatok: id → (előző állapot, idő, napló-kulcs) a visszavonáshoz */
    val recent = LinkedHashMap<String, Triple<JSONObject, Long, String?>>()

    fun load(c: Context) {
        if (loaded) return
        loaded = true
        try { val f = File(c.filesDir, "todo.json"); if (f.exists()) root = JSONObject(f.readText()) } catch (e: Exception) {}
    }
    private val saveRun = Runnable { }
    fun saveSoon(c: Context) {
        main.removeCallbacksAndMessages("save")
        main.postAtTime({ try { File(c.filesDir, "todo.json").writeText(root.toString()) } catch (e: Exception) {} }, "save", android.os.SystemClock.uptimeMillis() + 1500)
    }

    /* ===== Élő frissítés (SSE put/patch) ===== */
    @Synchronized
    fun apply(path: String, data: Any?, patch: Boolean) {
        val parts = path.split("/").filter { it.isNotEmpty() }
        if (parts.isEmpty() && !patch) { root = (data as? JSONObject) ?: JSONObject(); return }
        if (patch && data is JSONObject) {
            for (k in data.keys()) setPath(parts + k.split("/").filter { it.isNotEmpty() }, data.opt(k))
        } else setPath(parts, data)
    }
    private fun setPath(parts: List<String>, v: Any?) {
        if (parts.isEmpty()) { root = (v as? JSONObject) ?: JSONObject(); return }
        var o = root
        for (i in 0 until parts.size - 1) {
            val n = o.optJSONObject(parts[i]) ?: JSONObject().also { o.put(parts[i], it) }
            o = n
        }
        if (v == null || v == JSONObject.NULL) o.remove(parts.last()) else o.put(parts.last(), v)
    }

    /* ===== Segédek ===== */
    fun obj(k: String): JSONObject = root.optJSONObject(k) ?: JSONObject()
    fun today(): String = LocalDate.now().toString()
    fun addD(s: String, n: Long): String = LocalDate.parse(s).plusDays(n).toString()
    fun dow(s: String): Int = LocalDate.parse(s).dayOfWeek.value - 1
    fun set(): JSONObject {
        val d = JSONObject("""{"cap":7,"morning":"07:30","evening":"21:00","reviewDay":6,"reviewTime":"19:00","inboxMax":10,"p1sticky":true,"defRem":0}""")
        val s = obj("meta").optJSONObject("set") ?: return d
        for (k in s.keys()) d.put(k, s.get(k))
        return d
    }
    fun tasks(): List<JSONObject> {
        val t = obj("tasks"); val out = ArrayList<JSONObject>()
        for (k in t.keys()) t.optJSONObject(k)?.let { if (it.optString("id").isNotEmpty() && !it.has("trashedAt")) out.add(it) }
        return out
    }
    fun open() = tasks().filter { !it.optBoolean("done") }
    fun task(id: String): JSONObject? = obj("tasks").optJSONObject(id)
    fun project(id: String?): JSONObject? = if (id.isNullOrEmpty()) null else obj("projects").optJSONObject(id)
    fun projName(id: String?) = project(id)?.optString("name") ?: ""
    fun projRoot(id: String?): String? { var c = id; var n = 0; while (c != null && project(c)?.optString("parentId").orEmpty().isNotEmpty() && project(project(c)!!.optString("parentId")) != null && n++ < 50) c = project(c)!!.optString("parentId"); return c }
    fun projDesc(id: String): Set<String> { val o = mutableSetOf(id); var grow = true; val ps = obj("projects"); while (grow) { grow = false; for (k in ps.keys()) { val p = ps.optJSONObject(k) ?: continue; if (p.optString("parentId") in o && o.add(k)) grow = true } }; return o }
    fun projKids(pid: String?): List<JSONObject> {
        val ps = obj("projects"); val out = ArrayList<JSONObject>()
        for (k in ps.keys()) { val p = ps.optJSONObject(k) ?: continue; if (p.optBoolean("archived")) continue; val par = p.optString("parentId").takeIf { it.isNotEmpty() && it != "null" }; if (par == pid) out.add(p) }
        return out.sortedWith(compareBy({ it.optLong("order") }, { it.optString("name") }))
    }
    fun plan(): JSONArray { val p = obj("meta").optJSONObject("plan"); return if (p != null && p.optString("date") == today()) p.optJSONArray("order") ?: JSONArray() else JSONArray() }
    fun orderN(t: JSONObject): Int { val o = plan(); for (i in 0 until o.length()) if (o.optString(i) == t.optString("id")) return i + 1; return 0 }
    fun due(t: JSONObject) = t.optString("due").takeIf { it.isNotEmpty() && it != "null" }
    fun time(t: JSONObject) = t.optString("time").takeIf { it.isNotEmpty() && it != "null" }
    fun isToday(t: JSONObject) = due(t)?.let { it <= today() } ?: false
    val cmp: Comparator<JSONObject> = Comparator { a, b ->
        val na = orderN(a); val nb = orderN(b)
        if (na > 0 || nb > 0) return@Comparator (if (na > 0) na else 999) - (if (nb > 0) nb else 999)
        val pa = a.optInt("prio", 4); val pb = b.optInt("prio", 4)
        if (pa != pb) return@Comparator pa - pb
        val ta = time(a) ?: "99"; val tb = time(b) ?: "99"
        if (ta != tb) return@Comparator ta.compareTo(tb)
        a.optLong("order").compareTo(b.optLong("order"))
    }
    fun isQuick(t: JSONObject) = t.optString("size") == "s" || (t.optInt("dur") in 1..5)
    fun capCount() = obj("capture").length()

    /* ===== Ismétlés (ugyanaz a szabály, mint az appban) ===== */
    fun advRec(r: String, s: String): String {
        val d = LocalDate.parse(s)
        if (r == "d") return d.plusDays(1).toString()
        if (r == "wd") { var x = d.plusDays(1); while (x.dayOfWeek.value > 5) x = x.plusDays(1); return x.toString() }
        val k = r.substringBefore(":"); val v = r.substringAfter(":")
        return when (k) {
            "w" -> { val set = v.split(",").mapNotNull { it.toIntOrNull() }; var x = d.plusDays(1); var i = 0; while (i++ < 8 && (x.dayOfWeek.value - 1) !in set) x = x.plusDays(1); x.toString() }
            "m" -> { val day = v.toIntOrNull() ?: d.dayOfMonth; val n = d.withDayOfMonth(1).plusMonths(1); n.withDayOfMonth(minOf(day, n.lengthOfMonth())).toString() }
            "y" -> { val p = v.split("-"); LocalDate.of(d.year + 1, p[0].toInt(), p[1].toInt()).toString() }
            "e" -> { val n = v.dropLast(1).toLongOrNull() ?: 1; when (v.last()) { 'd' -> d.plusDays(n); 'w' -> d.plusWeeks(n); else -> d.plusMonths(n) }.toString() }
            else -> d.plusDays(1).toString()
        }
    }

    /* ===== Értesítések kiszámolása (az app computeAlarms-ának megfelelője) ===== */
    fun alarms(): JSONArray {
        val s = set(); val now = System.currentTimeMillis(); val t0 = today(); val hz = now + 8 * 864e5.toLong()
        val zone = ZoneId.systemDefault()
        fun at(d: String, hm: String): Long { val p = hm.split(":"); return LocalDate.parse(d).atTime(p[0].toInt(), p[1].toInt()).atZone(zone).toInstant().toEpochMilli() }
        val out = ArrayList<JSONObject>()
        val op = open()
        for (t in op) {
            val d = due(t) ?: continue
            val tm = time(t)
            val base = at(d, tm ?: s.optString("morning"))
            val rems = ArrayList<Int>()
            if (t.has("rem") && !t.isNull("rem")) rems.add(t.optInt("rem")) else if (tm != null) rems.add(s.optInt("defRem"))
            val sticky = t.optBoolean("sticky")
            if (sticky && rems.isEmpty()) rems.add(0)
            val title = (if (t.optInt("prio", 4) == 1) "‼ " else "") + t.optString("title")
            val pn = projName(t.optString("projectId")).ifEmpty { "Gyűjtő" }
            for (r in rems) {
                val w = base - r * 60000L
                if (w > now - 60000 && w < hz) out.add(JSONObject().put("k", t.optString("id") + ":" + r).put("at", maxOf(w, now + 5000)).put("title", title).put("body", (if (tm != null) "$tm · " else "") + pn).put("task", t.optString("id")).put("d", d).put("sticky", sticky).put("kind", "task"))
            }
            if (sticky && d <= t0 && base < now) out.add(JSONObject().put("k", t.optString("id") + ":st").put("at", now + 5000).put("title", "‼ " + t.optString("title")).put("body", "Még nincs kész · $pn").put("task", t.optString("id")).put("d", d).put("sticky", true).put("kind", "task"))
            val wt = t.optJSONObject("wait")
            if (wt != null && wt.optString("nudge").isNotEmpty()) { val w = at(wt.optString("nudge"), "09:00"); if (w in (now + 1) until hz) out.add(JSONObject().put("k", t.optString("id") + ":w").put("at", w).put("title", "Rákérdezni: " + t.optString("title")).put("body", if (wt.optString("who").isNotEmpty()) "Várakozás erre: " + wt.optString("who") else "Várakozás").put("task", t.optString("id")).put("kind", "wait")) }
        }
        for (i in 0L until 7L) {
            val d = addD(t0, i)
            val mor = at(d, s.optString("morning")); val eve = at(d, s.optString("evening"))
            val dueN = op.count { (due(it) ?: "9") <= d }; val overN = op.count { (due(it) ?: "9") < d }
            val todayN = op.count { (due(it) ?: "9") <= t0 }
            if (mor > now) out.add(JSONObject().put("k", "morning:$d").put("at", mor).put("title", "Jó reggelt! Mai terv").put("body", if (i == 0L) "Ma $dueN feladat" + (if (overN > 0) ", ebből $overN lejárt" else "") + ". Számozd be a sorrendet!" else "Nézd meg a mai feladatokat, és számozd be a sorrendet.").put("kind", "morning"))
            if (eve > now) out.add(JSONObject().put("k", "evening:$d").put("at", eve).put("title", "Napzárás").put("body", if (i == 0L) (if (todayN > 0) "$todayN feladat maradt mára. Holnapra teszed?" else "Ma nulla! Szép munka.") else "Ami ma maradt, egy gombbal holnapra tehető.").put("kind", "evening"))
            if (dow(d) == s.optInt("reviewDay")) { val w = at(d, s.optString("reviewTime")); if (w > now) out.add(JSONObject().put("k", "review:$d").put("at", w).put("title", "Heti áttekintés").put("body", "5 perc: Gyűjtő, lejártak, várakozók, jövő hét.").put("kind", "review")) }
        }
        val cn = capCount()
        if (cn > s.optInt("inboxMax")) { val w = at(t0, "18:00"); out.add(JSONObject().put("k", "inbox:$t0").put("at", if (w > now) w else at(addD(t0, 1), "18:00")).put("title", "$cn elem vár a Gyűjtőben").put("body", "2 perc válogatás, és tiszta a fejed.").put("kind", "inbox")) }
        out.sortBy { it.optLong("at") }
        return JSONArray(out.take(120))
    }

    /* ===== Naptár ===== */
    fun events(from: String, toIncl: String): List<JSONObject> {
        val zone = ZoneId.systemDefault()
        val a = LocalDate.parse(from).atStartOfDay(zone).toInstant().toEpochMilli()
        val b = LocalDate.parse(toIncl).plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val out = ArrayList<JSONObject>()
        val cal = obj("cal"); val ed = obj("calEdits")
        for (k in cal.keys()) {
            var e = cal.optJSONObject(k) ?: continue
            ed.optJSONObject(k)?.let { x -> e = JSONObject(e.toString()); for (kk in x.keys()) e.put(kk, x.get(kk)) }
            if (e.optBoolean("del")) continue
            if (e.optLong("s") < b && maxOf(e.optLong("e"), e.optLong("s")) > a) out.add(e)
        }
        for (k in ed.keys()) { val x = ed.optJSONObject(k) ?: continue; if (x.optBoolean("new") && !x.optBoolean("del") && x.optLong("s") < b && x.optLong("e") > a) out.add(x) }
        return out
    }
}

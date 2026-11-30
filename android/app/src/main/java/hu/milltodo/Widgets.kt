package hu.milltodo

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import android.view.View
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.time.ZoneId
import java.util.Date
import java.util.Locale

object Widgets {
    val HU_D = arrayOf("hétfő", "kedd", "szerda", "csütörtök", "péntek", "szombat", "vasárnap")
    val HU_M = arrayOf("jan.", "febr.", "márc.", "ápr.", "máj.", "jún.", "júl.", "aug.", "szept.", "okt.", "nov.", "dec.")
    fun dayLabel(d: LocalDate): String = HU_D[d.dayOfWeek.value - 1].replaceFirstChar { it.uppercase() } + ", " + HU_M[d.monthValue - 1] + " " + d.dayOfMonth + "."
    fun shortDay(s: String): String {
        val d = LocalDate.parse(s); val t = LocalDate.now()
        return when (d) { t -> "Ma"; t.plusDays(1) -> "Holnap"; else -> if (d > t && d < t.plusDays(7)) HU_D[d.dayOfWeek.value - 1].replaceFirstChar { it.uppercase() } else HU_M[d.monthValue - 1] + " " + d.dayOfMonth + "." }
    }

    /* widgetenkénti beállítás */
    fun view(c: Context, id: Int) = Store.prefs(c).getString("w_view_$id", "today") ?: "today"
    fun alpha(c: Context, id: Int) = Store.prefs(c).getInt("w_alpha_$id", 92)
    fun shadow(c: Context, id: Int) = alpha(c, id) < 45

    fun refresh(c: Context) {
        Data.load(c)
        val m = AppWidgetManager.getInstance(c)
        for (id in m.getAppWidgetIds(ComponentName(c, TodoWidget::class.java))) { TodoWidget.draw(c, m, id); m.notifyAppWidgetViewDataChanged(intArrayOf(id), R.id.list) }
        for (id in m.getAppWidgetIds(ComponentName(c, CalWidget::class.java))) { CalWidget.draw(c, m, id); m.notifyAppWidgetViewDataChanged(intArrayOf(id), R.id.list) }
    }

    fun open(c: Context, action: String, req: Int): PendingIntent {
        val i = Intent(c, MainActivity::class.java).putExtra("mtAction", action)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        return PendingIntent.getActivity(c, req, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }
    fun act(c: Context, extras: Intent, req: Int): PendingIntent {
        val i = Intent(c, WidgetActivity::class.java).putExtras(extras).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return PendingIntent.getActivity(c, req, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }
    fun template(c: Context, req: Int): PendingIntent =
        PendingIntent.getActivity(c, req, Intent(c, WidgetActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)

    /* ===== Nézetek ===== */
    data class Row(val head: String? = null, val bad: Boolean = false, val t: JSONObject? = null, val cap: JSONObject? = null, val undo: JSONObject? = null, val dateMeta: Boolean = true)

    val BUILTIN = linkedMapOf("p1" to "🔴 Prioritás 1", "nodate" to "🗂 Dátum nélkül", "avoided" to "↻ Kerülgetett", "week" to "📅 Ezen a héten", "long" to "⏳ Hosszú")

    fun title(v: String): String = when {
        v == "today" -> "Ma"; v == "inbox" -> "Gyűjtő"; v == "next" -> "Következő"; v == "quick" -> "⚡ Gyorsak"; v == "wait" -> "Várakozás"
        v.startsWith("p:") -> Data.projName(v.substring(2)).ifEmpty { "Projekt" }
        v.startsWith("b:") -> BUILTIN[v.substring(2)] ?: "Szűrő"
        v.startsWith("f:") -> Data.obj("filters").optJSONObject(v.substring(2))?.optString("name") ?: "Szűrő"
        else -> "Ma"
    }
    private val byDue: Comparator<JSONObject> = Comparator { a, b -> val x = (Data.due(a) ?: "9999").compareTo(Data.due(b) ?: "9999"); if (x != 0) x else Data.cmp.compare(a, b) }

    fun matchFilter(v: String, t: JSONObject): Boolean {
        val T = Data.today()
        return when {
            v == "b:p1" -> t.optInt("prio", 4) == 1
            v == "b:nodate" -> Data.due(t) == null
            v == "b:avoided" -> t.optInt("postponed") >= 3
            v == "b:week" -> Data.due(t)?.let { it <= Data.addD(T, (6 - Data.dow(T)).toLong()) } ?: false
            v == "b:long" -> t.optString("size") == "l" || t.optInt("dur") > 45
            v.startsWith("f:") -> {
                val f = Data.obj("filters").optJSONObject(v.substring(2)) ?: return false
                val pr = f.optString("proj").takeIf { it.isNotEmpty() }?.let { Data.projDesc(it) }
                val d = Data.due(t)
                val lab = f.optString("label")
                (pr == null || t.optString("projectId") in pr) &&
                    (lab.isEmpty() || (t.optJSONArray("labels")?.toString()?.contains("\"$lab\"") ?: false)) &&
                    (f.optString("prio").isEmpty() || t.optInt("prio", 4) <= (f.optString("prio").toIntOrNull() ?: 4)) &&
                    (f.optString("size").isEmpty() || t.optString("size") == f.optString("size")) &&
                    when (f.optString("when")) { "today" -> d != null && d <= T; "week" -> d != null && d <= Data.addD(T, 7); "over" -> d != null && d < T; "none" -> d == null; else -> true }
            }
            else -> false
        }
    }

    fun rows(v: String): List<Row> {
        val r = ArrayList<Row>()
        for (x in Data.recent.values.toList()) if (System.currentTimeMillis() - x.second < 5500) r.add(Row(undo = x.first))
        val T = Data.today(); val T1 = Data.addD(T, 1)
        val open = Data.open()
        when {
            v == "today" -> {
                val over = open.filter { (Data.due(it) ?: "9") < T && Data.orderN(it) == 0 }.sortedWith(byDue)
                val td = open.filter { Data.isToday(it) && !((Data.due(it) ?: "9") < T && Data.orderN(it) == 0) }.sortedWith(Data.cmp)
                val tm = open.filter { Data.due(it) == T1 }.sortedWith(Data.cmp)
                if (over.isNotEmpty()) { r.add(Row("Lejárt", true)); over.forEach { r.add(Row(t = it)) } }
                if (td.isNotEmpty()) { if (over.isNotEmpty()) r.add(Row("Ma")); td.forEach { r.add(Row(t = it, dateMeta = false)) } }
                if (tm.isNotEmpty()) { r.add(Row("Holnap")); tm.forEach { r.add(Row(t = it, dateMeta = false)) } }
            }
            v == "next" -> {
                val over = open.filter { (Data.due(it) ?: "9") < T }.sortedWith(byDue)
                if (over.isNotEmpty()) { r.add(Row("Lejárt", true)); over.forEach { r.add(Row(t = it)) } }
                for (i in 0L until 7L) {
                    val d = Data.addD(T, i); val l = open.filter { Data.due(it) == d }.sortedWith(Data.cmp)
                    if (l.isEmpty()) continue
                    r.add(Row(if (i < 2) shortDay(d) else dayLabel(LocalDate.parse(d)))); l.forEach { r.add(Row(t = it, dateMeta = false)) }
                }
            }
            v == "inbox" -> {
                val cp = Data.obj("capture"); val l = ArrayList<JSONObject>()
                for (k in cp.keys()) cp.optJSONObject(k)?.let { l.add(it) }
                l.sortedBy { it.optLong("created") }.forEach { r.add(Row(cap = it)) }
            }
            v == "quick" -> open.filter { Data.isQuick(it) }.sortedWith(byDue).forEach { r.add(Row(t = it)) }
            v == "wait" -> open.filter { it.optJSONObject("wait") != null }.sortedWith(byDue).forEach { r.add(Row(t = it)) }
            v.startsWith("p:") -> {
                val pid = v.substring(2); val ids = Data.projDesc(pid)
                val l = open.filter { it.optString("projectId") in ids && it.optString("parentId").let { p -> p.isEmpty() || p == "null" } }
                val secs = Data.project(pid)?.optJSONObject("sections")
                l.filter { it.optString("projectId") != pid || secs?.has(it.optString("sectionId")) != true }.sortedWith(byDue).forEach { r.add(Row(t = it)) }
                if (secs != null) for (k in secs.keys().asSequence().toList().sortedBy { secs.optJSONObject(it)?.optLong("order") ?: 0L }) {
                    val sl = l.filter { it.optString("projectId") == pid && it.optString("sectionId") == k }.sortedWith(byDue)
                    if (sl.isEmpty()) continue
                    r.add(Row(secs.optJSONObject(k)?.optString("name") ?: "")); sl.forEach { r.add(Row(t = it)) }
                }
            }
            else -> open.filter { matchFilter(v, it) }.sortedWith(byDue).forEach { r.add(Row(t = it)) }
        }
        return r
    }
    fun count(v: String): Int = when (v) { "inbox" -> Data.capCount(); "today" -> Data.open().count { Data.isToday(it) }; else -> 0 }
}

/* ===== ToDo widget ===== */
class TodoWidget : AppWidgetProvider() {
    override fun onUpdate(c: Context, m: AppWidgetManager, ids: IntArray) { ids.forEach { draw(c, m, it) }; Alarms.startSync(c) }
    override fun onDeleted(c: Context, ids: IntArray) { val e = Store.prefs(c).edit(); ids.forEach { e.remove("w_view_$it").remove("w_alpha_$it") }; e.apply() }
    companion object {
        fun draw(c: Context, m: AppWidgetManager, id: Int) {
            Data.load(c)
            val v = Widgets.view(c, id)
            val rv = RemoteViews(c.packageName, if (Widgets.shadow(c, id)) R.layout.widget_todo_s else R.layout.widget_todo)
            rv.setInt(R.id.bg, "setImageAlpha", Widgets.alpha(c, id) * 255 / 100)
            val n = Widgets.count(v)
            rv.setTextViewText(R.id.title, Widgets.title(v) + (if (n > 0) " · $n" else "") + "  ▾")
            val over = if (v == "today") Data.open().count { (Data.due(it) ?: "9") < Data.today() } else 0
            rv.setTextViewText(R.id.sub, if (over > 0) "$over lejárt" else "")
            rv.setViewVisibility(R.id.sub, if (over > 0) View.VISIBLE else View.GONE)
            rv.setViewVisibility(R.id.resched, if (over > 0) View.VISIBLE else View.GONE)
            rv.setOnClickPendingIntent(R.id.resched, Widgets.open(c, "{\"a\":\"triage\"}", 11))
            val appView = when { v == "inbox" -> "{\"a\":\"inbox\"}"; v == "next" -> "{\"a\":\"next\"}"; v.startsWith("p:") -> JSONObject().put("a", "project").put("id", v.substring(2)).toString(); else -> "{\"a\":\"today\"}" }
            rv.setOnClickPendingIntent(R.id.logo, Widgets.open(c, appView, 1000 + id))
            rv.setOnClickPendingIntent(R.id.title, Widgets.act(c, Intent().putExtra("op", "pick").putExtra("wid", id), 2000 + id))
            rv.setOnClickPendingIntent(R.id.add, Widgets.open(c, "{\"a\":\"capture\"}", 13))
            rv.setOnClickPendingIntent(R.id.mic, Widgets.open(c, "{\"a\":\"voice\"}", 14))
            val svc = Intent(c, TodoWidgetService::class.java).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
            svc.data = Uri.parse(svc.toUri(Intent.URI_INTENT_SCHEME))
            rv.setRemoteAdapter(R.id.list, svc)
            rv.setEmptyView(R.id.list, R.id.empty)
            rv.setTextViewText(R.id.empty, if (v == "today") "Ma nulla! 🎉" else if (v == "inbox") "Üres a Gyűjtő" else "Nincs feladat")
            rv.setPendingIntentTemplate(R.id.list, Widgets.template(c, 20))
            m.updateAppWidget(id, rv)
        }
    }
}

class TodoWidgetService : RemoteViewsService() {
    override fun onGetViewFactory(i: Intent): RemoteViewsFactory = TodoFactory(applicationContext, i.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, 0))
}

class TodoFactory(private val c: Context, private val wid: Int) : RemoteViewsService.RemoteViewsFactory {
    private var rows = listOf<Widgets.Row>()
    private var sh = false
    override fun onCreate() {}
    override fun onDestroy() {}
    override fun getCount() = rows.size
    override fun getLoadingView(): RemoteViews? = null
    override fun getViewTypeCount() = 4
    override fun getItemId(p: Int) = p.toLong()
    override fun hasStableIds() = false
    override fun onDataSetChanged() { Data.load(c); sh = Widgets.shadow(c, wid); rows = Widgets.rows(Widgets.view(c, wid)) }
    override fun getViewAt(p: Int): RemoteViews {
        val row = rows.getOrNull(p) ?: return RemoteViews(c.packageName, R.layout.widget_head)
        if (row.head != null) {
            val v = RemoteViews(c.packageName, if (sh) R.layout.widget_head_s else R.layout.widget_head)
            v.setTextViewText(R.id.head, row.head)
            v.setTextColor(R.id.head, if (row.bad) Color.parseColor("#FB7185") else Color.parseColor("#9FD8C6"))
            return v
        }
        val v = RemoteViews(c.packageName, if (sh) R.layout.widget_task_s else R.layout.widget_task)
        v.setViewVisibility(R.id.num, View.GONE)
        if (row.undo != null) {   // kipipálva: pár másodpercig visszavonható
            val o = row.undo
            v.setTextViewText(R.id.tt, "✓ " + o.optString("title"))
            v.setTextColor(R.id.tt, Color.parseColor("#9DB8AF"))
            v.setTextViewText(R.id.meta, "Visszavonás")
            v.setViewVisibility(R.id.meta, View.VISIBLE)
            v.setTextColor(R.id.meta, Color.parseColor("#34D399"))
            v.setImageViewResource(R.id.ck, R.drawable.ck_done)
            val f = Intent().putExtra("op", "undo").putExtra("id", o.optString("id"))
            v.setOnClickFillInIntent(R.id.ck, f); v.setOnClickFillInIntent(R.id.body, f)
            return v
        }
        v.setTextColor(R.id.tt, Color.parseColor("#F0FAF6"))
        if (row.cap != null) {
            v.setTextViewText(R.id.tt, row.cap.optString("text").ifEmpty { "(kép)" })
            v.setTextViewText(R.id.meta, "Gyűjtő")
            v.setViewVisibility(R.id.meta, View.VISIBLE)
            v.setTextColor(R.id.meta, Color.parseColor("#9DB8AF"))
            v.setImageViewResource(R.id.ck, R.drawable.ck_inbox)
            val f = Intent().putExtra("mtAction", "{\"a\":\"inbox\"}")
            v.setOnClickFillInIntent(R.id.ck, f); v.setOnClickFillInIntent(R.id.body, f)
            return v
        }
        val o = row.t!!
        v.setTextViewText(R.id.tt, o.optString("title"))
        val meta = mutableListOf<String>()
        val d = Data.due(o)
        if (d != null && (row.dateMeta || d < Data.today())) meta.add(Widgets.shortDay(d))
        Data.time(o)?.let { meta.add(it) }
        if (o.optString("rec").let { it.isNotEmpty() && it != "null" }) meta.add("↻")
        if (Data.isQuick(o)) meta.add("⚡")
        o.optJSONObject("wait")?.optString("who")?.takeIf { it.isNotEmpty() }?.let { meta.add("⏳ $it") }
        Data.projName(o.optString("projectId")).takeIf { it.isNotEmpty() }?.let { meta.add("● $it") }
        v.setTextViewText(R.id.meta, meta.joinToString("  "))
        v.setViewVisibility(R.id.meta, if (meta.isEmpty()) View.GONE else View.VISIBLE)
        v.setTextColor(R.id.meta, if (d != null && d < Data.today()) Color.parseColor("#FB7185") else Color.parseColor("#9DB8AF"))
        v.setImageViewResource(R.id.ck, when (o.optInt("prio", 4)) { 1 -> R.drawable.ck_p1; 2 -> R.drawable.ck_p2; 3 -> R.drawable.ck_p3; else -> R.drawable.ck_p4 })
        val n = Data.orderN(o)
        if (n > 0 && d != null && d <= Data.today()) { v.setViewVisibility(R.id.num, View.VISIBLE); v.setTextViewText(R.id.num, n.toString()) }
        v.setOnClickFillInIntent(R.id.ck, Intent().putExtra("op", "done").putExtra("id", o.optString("id")))
        v.setOnClickFillInIntent(R.id.body, Intent().putExtra("op", "menu").putExtra("id", o.optString("id")))
        return v
    }
}

/* ===== Naptár widget: ma és holnap, események és időpontos feladatok ===== */
class CalWidget : AppWidgetProvider() {
    override fun onUpdate(c: Context, m: AppWidgetManager, ids: IntArray) { ids.forEach { draw(c, m, it) }; Alarms.startSync(c) }
    override fun onDeleted(c: Context, ids: IntArray) { val e = Store.prefs(c).edit(); ids.forEach { e.remove("w_alpha_$it") }; e.apply() }
    companion object {
        fun draw(c: Context, m: AppWidgetManager, id: Int) {
            val v = RemoteViews(c.packageName, if (Widgets.shadow(c, id)) R.layout.widget_cal_s else R.layout.widget_cal)
            v.setInt(R.id.bg, "setImageAlpha", Widgets.alpha(c, id) * 255 / 100)
            v.setTextViewText(R.id.title, "Ma · " + Widgets.dayLabel(LocalDate.now()))
            v.setOnClickPendingIntent(R.id.logo, Widgets.open(c, "{\"a\":\"today\"}", 31))
            v.setOnClickPendingIntent(R.id.title, Widgets.open(c, "{\"a\":\"next\"}", 33))
            v.setOnClickPendingIntent(R.id.add, Widgets.open(c, "{\"a\":\"capture\"}", 32))
            val svc = Intent(c, CalWidgetService::class.java).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
            svc.data = Uri.parse(svc.toUri(Intent.URI_INTENT_SCHEME))
            v.setRemoteAdapter(R.id.list, svc)
            v.setEmptyView(R.id.list, R.id.empty)
            v.setPendingIntentTemplate(R.id.list, Widgets.template(c, 40))
            m.updateAppWidget(id, v)
        }
    }
}

class CalWidgetService : RemoteViewsService() {
    override fun onGetViewFactory(i: Intent): RemoteViewsFactory = CalFactory(applicationContext, i.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, 0))
}

class CalFactory(private val c: Context, private val wid: Int) : RemoteViewsService.RemoteViewsFactory {
    private data class Row(val head: String? = null, val t: String = "", val s: Long = 0, val all: Boolean = false, val task: String? = null)
    private var rows = listOf<Row>()
    private var sh = false
    private val hm = SimpleDateFormat("HH:mm", Locale("hu"))
    override fun onCreate() {}
    override fun onDestroy() {}
    override fun getCount() = rows.size
    override fun getLoadingView(): RemoteViews? = null
    override fun getViewTypeCount() = 4
    override fun getItemId(p: Int) = p.toLong()
    override fun hasStableIds() = false
    override fun onDataSetChanged() {
        Data.load(c); sh = Widgets.shadow(c, wid)
        val r = ArrayList<Row>(); val now = System.currentTimeMillis()
        val zone = ZoneId.systemDefault()
        for (k in 0L..1L) {
            val day = Data.addD(Data.today(), k)
            val dS = LocalDate.parse(day).atStartOfDay(zone).toInstant().toEpochMilli(); val dE = dS + 86400000L
            val l = ArrayList<Row>()
            for (e in Data.events(day, day)) {
                val all = e.optBoolean("a")
                if (!all && k == 0L && maxOf(e.optLong("e"), e.optLong("s")) < now) continue
                if (!all && (e.optLong("s") < dS || e.optLong("s") >= dE)) continue
                l.add(Row(t = e.optString("t"), s = e.optLong("s"), all = all))
            }
            for (t in Data.open().filter { Data.due(it) == day && Data.time(it) != null }) {
                val p = Data.time(t)!!.split(":")
                val s = LocalDate.parse(day).atTime(p[0].toInt(), p[1].toInt()).atZone(zone).toInstant().toEpochMilli()
                if (k == 0L && s + 30 * 60000 < now) continue
                l.add(Row(t = "☐ " + t.optString("title"), s = s, task = t.optString("id")))
            }
            if (k == 1L && l.isNotEmpty()) r.add(Row(head = Widgets.dayLabel(LocalDate.parse(day))))
            l.sortWith(compareBy({ if (it.all) 0 else 1 }, { it.s }))
            r.addAll(l)
        }
        rows = r
    }
    override fun getViewAt(p: Int): RemoteViews {
        val row = rows.getOrNull(p) ?: return RemoteViews(c.packageName, R.layout.widget_head)
        if (row.head != null) {
            val v = RemoteViews(c.packageName, if (sh) R.layout.widget_head_s else R.layout.widget_head)
            v.setTextViewText(R.id.head, row.head); v.setTextColor(R.id.head, Color.WHITE)
            return v
        }
        val v = RemoteViews(c.packageName, if (sh) R.layout.widget_ev_s else R.layout.widget_ev)
        v.setTextViewText(R.id.et, row.t)
        v.setTextViewText(R.id.time, if (row.all) "" else hm.format(Date(row.s)))
        v.setViewVisibility(R.id.time, if (row.all) View.GONE else View.VISIBLE)
        v.setInt(R.id.bar, "setBackgroundColor", Color.parseColor(if (row.task != null) "#34D399" else if (row.all) "#FBBF24" else "#22D3EE"))
        val f = if (row.task != null) Intent().putExtra("op", "menu").putExtra("id", row.task) else Intent().putExtra("mtAction", "{\"a\":\"today\"}")
        v.setOnClickFillInIntent(R.id.row, f)
        return v
    }
}

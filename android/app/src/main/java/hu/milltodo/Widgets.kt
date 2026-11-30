package hu.milltodo

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.view.View
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.util.Date
import java.util.Locale

object Widgets {
    val HU_D = arrayOf("hétfő", "kedd", "szerda", "csütörtök", "péntek", "szombat", "vasárnap")
    val HU_M = arrayOf("jan.", "febr.", "márc.", "ápr.", "máj.", "jún.", "júl.", "aug.", "szept.", "okt.", "nov.", "dec.")
    fun today(): String = LocalDate.now().toString()
    fun tomorrow(): String = LocalDate.now().plusDays(1).toString()
    fun dayLabel(d: LocalDate): String = HU_D[d.dayOfWeek.value - 1].replaceFirstChar { it.uppercase() } + ", " + HU_M[d.monthValue - 1] + " " + d.dayOfMonth + "."

    fun refresh(c: Context) {
        val m = AppWidgetManager.getInstance(c)
        for (cls in listOf(TodoWidget::class.java, CalWidget::class.java)) {
            val ids = m.getAppWidgetIds(ComponentName(c, cls))
            if (ids.isEmpty()) continue
            if (cls == TodoWidget::class.java) ids.forEach { TodoWidget.draw(c, m, it) } else ids.forEach { CalWidget.draw(c, m, it) }
            m.notifyAppWidgetViewDataChanged(ids, R.id.list)
        }
    }

    fun open(c: Context, action: String, req: Int): PendingIntent {
        val i = Intent(c, MainActivity::class.java).putExtra("mtAction", action)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        return PendingIntent.getActivity(c, req, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }
    fun template(c: Context, req: Int): PendingIntent =
        PendingIntent.getActivity(c, req, Intent(c, WidgetActivity::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
}

/* ===== ToDo widget: lejárt, ma (sorrend szerint), holnap ===== */
class TodoWidget : AppWidgetProvider() {
    override fun onUpdate(c: Context, m: AppWidgetManager, ids: IntArray) { ids.forEach { draw(c, m, it) }; Alarms.startSync(c) }
    companion object {
        fun draw(c: Context, m: AppWidgetManager, id: Int) {
            val w = Store.widget(c)
            val tasks = w.optJSONArray("tasks")
            val t = Widgets.today()
            var n = 0; var over = 0
            if (tasks != null) for (i in 0 until tasks.length()) { val d = tasks.getJSONObject(i).optString("d"); if (d <= t) n++; if (d < t) over++ }
            val v = RemoteViews(c.packageName, R.layout.widget_todo)
            v.setTextViewText(R.id.title, if (n > 0) "Ma · $n" else "Ma")
            v.setTextViewText(R.id.sub, if (over > 0) "$over lejárt" else if (w.optInt("inbox") > 0) "Gyűjtő: ${w.optInt("inbox")}" else "")
            v.setViewVisibility(R.id.resched, if (over > 0) View.VISIBLE else View.GONE)
            v.setOnClickPendingIntent(R.id.resched, Widgets.open(c, "{\"a\":\"triage\"}", 11))
            v.setOnClickPendingIntent(R.id.title, Widgets.open(c, "{\"a\":\"today\"}", 12))
            v.setOnClickPendingIntent(R.id.add, Widgets.open(c, "{\"a\":\"capture\"}", 13))
            v.setOnClickPendingIntent(R.id.mic, Widgets.open(c, "{\"a\":\"voice\"}", 14))
            val svc = Intent(c, TodoWidgetService::class.java).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
            svc.data = Uri.parse(svc.toUri(Intent.URI_INTENT_SCHEME))
            v.setRemoteAdapter(R.id.list, svc)
            v.setEmptyView(R.id.list, R.id.empty)
            v.setPendingIntentTemplate(R.id.list, Widgets.template(c, 20))
            m.updateAppWidget(id, v)
        }
    }
}

class TodoWidgetService : RemoteViewsService() {
    override fun onGetViewFactory(i: Intent): RemoteViewsFactory = TodoFactory(applicationContext)
}

class TodoFactory(private val c: Context) : RemoteViewsService.RemoteViewsFactory {
    private data class Row(val head: String? = null, val bad: Boolean = false, val t: JSONObject? = null)
    private var rows = listOf<Row>()
    override fun onCreate() {}
    override fun onDestroy() {}
    override fun getCount() = rows.size
    override fun getLoadingView(): RemoteViews? = null
    override fun getViewTypeCount() = 2
    override fun getItemId(p: Int) = p.toLong()
    override fun hasStableIds() = false
    override fun onDataSetChanged() {
        val arr = Store.widget(c).optJSONArray("tasks")
        val t = Widgets.today(); val t1 = Widgets.tomorrow()
        val over = mutableListOf<JSONObject>(); val td = mutableListOf<JSONObject>(); val tm = mutableListOf<JSONObject>()
        if (arr != null) for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i); val d = o.optString("d")
            if (d < t && o.optInt("n") == 0) over.add(o) else if (d <= t) td.add(o) else if (d == t1) tm.add(o)
        }
        td.sortWith(compareBy({ if (it.optInt("n") > 0) it.optInt("n") else 999 }, { it.optInt("p", 4) }, { it.optString("tm").ifEmpty { "99" } }))
        val r = mutableListOf<Row>()
        if (over.isNotEmpty()) { r.add(Row("Lejárt", true)); over.forEach { r.add(Row(t = it)) } }
        if (td.isNotEmpty()) { if (over.isNotEmpty()) r.add(Row("Ma")); td.forEach { r.add(Row(t = it)) } }
        if (tm.isNotEmpty()) { r.add(Row("Holnap")); tm.forEach { r.add(Row(t = it)) } }
        rows = r
    }
    override fun getViewAt(p: Int): RemoteViews {
        val row = rows.getOrNull(p) ?: return RemoteViews(c.packageName, R.layout.widget_head)
        if (row.head != null) {
            val v = RemoteViews(c.packageName, R.layout.widget_head)
            v.setTextViewText(R.id.head, row.head)
            v.setTextColor(R.id.head, if (row.bad) Color.parseColor("#FB7185") else Color.parseColor("#9FD8C6"))
            return v
        }
        val o = row.t!!
        val v = RemoteViews(c.packageName, R.layout.widget_task)
        v.setTextViewText(R.id.tt, o.optString("t"))
        val meta = mutableListOf<String>()
        val d = o.optString("d")
        if (d < Widgets.today()) meta.add(try { val ld = LocalDate.parse(d); Widgets.HU_M[ld.monthValue - 1] + " " + ld.dayOfMonth + "." } catch (e: Exception) { d })
        if (o.optString("tm").isNotEmpty()) meta.add(o.optString("tm"))
        if (o.optInt("r") == 1) meta.add("↻")
        if (o.optString("pn").isNotEmpty()) meta.add("● " + o.optString("pn"))
        v.setTextViewText(R.id.meta, meta.joinToString("  "))
        v.setViewVisibility(R.id.meta, if (meta.isEmpty()) View.GONE else View.VISIBLE)
        v.setTextColor(R.id.meta, if (d < Widgets.today()) Color.parseColor("#FB7185") else Color.parseColor("#9DB8AF"))
        val ck = when (o.optInt("p", 4)) { 1 -> R.drawable.ck_p1; 2 -> R.drawable.ck_p2; 3 -> R.drawable.ck_p3; else -> R.drawable.ck_p4 }
        v.setImageViewResource(R.id.ck, ck)
        val n = o.optInt("n")
        v.setViewVisibility(R.id.num, if (n > 0) View.VISIBLE else View.GONE)
        v.setTextViewText(R.id.num, n.toString())
        v.setOnClickFillInIntent(R.id.ck, Intent().putExtra("op", "done").putExtra("id", o.optString("id")).putExtra("d", d))
        v.setOnClickFillInIntent(R.id.body, Intent().putExtra("mtAction", JSONObject().put("a", "task").put("id", o.optString("id")).toString()))
        return v
    }
}

/* ===== Naptár widget: ma és holnap, események és időpontos feladatok ===== */
class CalWidget : AppWidgetProvider() {
    override fun onUpdate(c: Context, m: AppWidgetManager, ids: IntArray) { ids.forEach { draw(c, m, it) }; Alarms.startSync(c) }
    companion object {
        fun draw(c: Context, m: AppWidgetManager, id: Int) {
            val v = RemoteViews(c.packageName, R.layout.widget_cal)
            v.setTextViewText(R.id.title, "Ma · " + Widgets.dayLabel(LocalDate.now()))
            v.setOnClickPendingIntent(R.id.title, Widgets.open(c, "{\"a\":\"today\"}", 31))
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
    override fun onGetViewFactory(i: Intent): RemoteViewsFactory = CalFactory(applicationContext)
}

class CalFactory(private val c: Context) : RemoteViewsService.RemoteViewsFactory {
    private data class Row(val head: String? = null, val e: JSONObject? = null)
    private var rows = listOf<Row>()
    private val hm = SimpleDateFormat("HH:mm", Locale("hu"))
    override fun onCreate() {}
    override fun onDestroy() {}
    override fun getCount() = rows.size
    override fun getLoadingView(): RemoteViews? = null
    override fun getViewTypeCount() = 2
    override fun getItemId(p: Int) = p.toLong()
    override fun hasStableIds() = false
    override fun onDataSetChanged() {
        val arr = Store.widget(c).optJSONArray("evs")
        val r = mutableListOf<Row>()
        val now = System.currentTimeMillis()
        for ((k, day) in listOf(Widgets.today(), Widgets.tomorrow()).withIndex()) {
            val list = mutableListOf<JSONObject>()
            if (arr != null) for (i in 0 until arr.length()) {
                val e = arr.getJSONObject(i)
                val on = if (e.optInt("a") == 1) e.optString("d") == day || (e.optLong("s") <= dayStart(day) && e.optLong("e") > dayStart(day)) else e.optString("d") == day
                if (on && (e.optInt("a") == 1 || e.optLong("e") > now || k > 0)) list.add(e)
            }
            if (k == 1) r.add(Row(Widgets.dayLabel(LocalDate.now().plusDays(1))))
            list.sortWith(compareBy({ -it.optInt("a") }, { it.optLong("s") }))
            list.forEach { r.add(Row(e = it)) }
        }
        rows = r
    }
    private fun dayStart(d: String): Long = LocalDate.parse(d).atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
    override fun getViewAt(p: Int): RemoteViews {
        val row = rows.getOrNull(p) ?: return RemoteViews(c.packageName, R.layout.widget_head)
        if (row.head != null) {
            val v = RemoteViews(c.packageName, R.layout.widget_head)
            v.setTextViewText(R.id.head, row.head)
            v.setTextColor(R.id.head, Color.WHITE)
            return v
        }
        val e = row.e!!
        val v = RemoteViews(c.packageName, R.layout.widget_ev)
        val all = e.optInt("a") == 1
        val isTask = e.optString("task").isNotEmpty()
        v.setTextViewText(R.id.et, e.optString("t"))
        v.setTextViewText(R.id.time, if (all) "" else hm.format(Date(e.optLong("s"))))
        v.setViewVisibility(R.id.time, if (all) View.GONE else View.VISIBLE)
        v.setInt(R.id.bar, "setBackgroundColor", Color.parseColor(if (isTask) "#34D399" else if (all) "#FBBF24" else "#22D3EE"))
        val act = if (isTask) JSONObject().put("a", "task").put("id", e.optString("task")) else JSONObject().put("a", "today")
        v.setOnClickFillInIntent(R.id.row, Intent().putExtra("mtAction", act.toString()))
        return v
    }
}

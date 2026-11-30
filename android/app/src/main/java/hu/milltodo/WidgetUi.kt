package hu.milltodo

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import org.json.JSONObject

/** Közös, MillToDo-stílusú alsó lap a widgetek kis párbeszédeihez. */
abstract class SheetActivity : Activity() {
    protected lateinit var body: LinearLayout
    protected fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()
    protected fun round(color: Int, r: Int, stroke: Int = 0) = GradientDrawable().apply { setColor(color); cornerRadius = dp(r).toFloat(); if (stroke != 0) setStroke(dp(1), stroke) }

    protected fun setupSheet(title: String, outside: () -> Unit = { finish() }) {
        val root = FrameLayout(this).apply { setBackgroundColor(0x99000000.toInt()); setOnClickListener { outside() } }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(0xF2102521.toInt(), 0xF2081412.toInt())).apply { cornerRadii = floatArrayOf(dp(26).toFloat(), dp(26).toFloat(), dp(26).toFloat(), dp(26).toFloat(), 0f, 0f, 0f, 0f); setStroke(dp(1), 0x3334D399) }
            setPadding(dp(18), dp(10), dp(18), dp(22))
            isClickable = true
        }
        card.addView(View(this).apply { background = round(0x44FFFFFF, 3) }, LinearLayout.LayoutParams(dp(40), dp(4)).apply { gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = dp(10) })
        card.addView(TextView(this).apply { text = title; setTextColor(Color.WHITE); textSize = 18f; typeface = Typeface.DEFAULT_BOLD; maxLines = 2; setPadding(dp(4), 0, dp(4), dp(8)) })
        body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val sc = ScrollView(this).apply { addView(body) }
        card.addView(sc, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(card, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
        setContentView(root)
        card.post { val max = (resources.displayMetrics.heightPixels * 0.82).toInt(); if (card.height > max) card.layoutParams = (card.layoutParams as FrameLayout.LayoutParams).apply { height = max } }
    }

    protected fun item(label: String, sub: String? = null, color: Int = Color.WHITE, indent: Int = 0, on: Boolean = false, click: () -> Unit): TextView {
        val t = TextView(this).apply {
            text = if (sub != null) "$label   ·   $sub" else label
            setTextColor(color); textSize = 16f
            setPadding(dp(14 + indent * 16), dp(13), dp(14), dp(13))
            background = round(if (on) 0x2634D399 else 0x00000000, 12)
            setOnClickListener { click() }
        }
        body.addView(t, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        return t
    }
    protected fun label(s: String) = body.addView(TextView(this).apply { text = s; setTextColor(0xFF9DB8AF.toInt()); textSize = 12.5f; typeface = Typeface.DEFAULT_BOLD; setPadding(dp(14), dp(14), dp(14), dp(4)) })
    protected fun chips(labels: List<String>, colors: List<Int>? = null, selected: Int = -1, click: (Int) -> Unit) {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(8), dp(4), dp(8), dp(6)) }
        labels.forEachIndexed { i, s ->
            row.addView(TextView(this).apply {
                text = s; gravity = Gravity.CENTER; textSize = 15f; typeface = Typeface.DEFAULT_BOLD
                setTextColor(colors?.getOrNull(i) ?: Color.WHITE)
                background = round(if (i == selected) 0x3334D399 else 0x14FFFFFF, 12, 0x22FFFFFF)
                setPadding(0, dp(11), 0, dp(11))
                setOnClickListener { click(i) }
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) })
        }
        body.addView(row)
    }
}

/** Widget-kattintások: kipipálás, visszavonás, feladatmenü, nézetváltó, továbbnyitás. */
class WidgetActivity : SheetActivity() {
    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        Data.load(this)
        val op = intent.getStringExtra("op")
        val id = intent.getStringExtra("id") ?: ""
        when (op) {
            "done" -> { Ops.complete(this, id); finishQuiet() }
            "undo" -> { Ops.undo(this, id); finishQuiet() }
            "menu" -> taskMenu(id)
            "pick" -> pick(intent.getIntExtra("wid", 0))
            else -> {
                val act = intent.getStringExtra("mtAction") ?: "{\"a\":\"today\"}"
                startActivity(Intent(this, MainActivity::class.java).putExtra("mtAction", act).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP))
                finishQuiet()
            }
        }
    }
    private fun finishQuiet() { finish(); @Suppress("DEPRECATION") overridePendingTransition(0, 0) }

    /* ===== Feladatmenü ===== */
    private fun taskMenu(id: String) {
        val t = Data.task(id) ?: run { finishQuiet(); return }
        setupSheet(t.optString("title"))
        val rec = t.optString("rec").takeIf { it.isNotEmpty() && it != "null" }
        val due = Data.due(t)
        val T = Data.today()
        item("🌤  Holnap") { Ops.moveTo(this, id, Data.addD(T, 1)); finish() }
        item("📅  Jövő hét") { val d = Data.dow(T); Ops.moveTo(this, id, Data.addD(T, (7 - d).toLong())); finish() }
        if (rec != null && due != null) {
            var n = Data.advRec(rec, due); while (n <= T) n = Data.advRec(rec, n)
            item("⏭  Halasztás", "következő: " + Widgets.shortDay(n)) { Ops.skip(this, id); finish() }
        } else item("⏰  Halasztás", "+1 óra") { Ops.skip(this, id); finish() }
        label("SORSZÁM MÁRA")
        val cur = Data.orderN(t)
        val nums = (1..6).map { it.toString() } + "–"
        chips(nums, null, if (cur in 1..6) cur - 1 else -1) { i ->
            if (i == 6) Ops.setOrder(this, id, 0) else { if (due == null || due > T) Ops.moveTo(this, id, T); Ops.setOrder(this, id, i + 1) }
            finish()
        }
        label("PRIORITÁS")
        chips(listOf("P1", "P2", "P3", "P4"), listOf(0xFFFB7185.toInt(), 0xFFFBBF24.toInt(), 0xFF60A5FA.toInt(), 0xFFCFE9E0.toInt()), t.optInt("prio", 4) - 1) { i -> Ops.setPrio(this, id, i + 1); finish() }
        label(" ")
        item("↗  Megnyitás az appban", color = 0xFF6EE7B7.toInt()) {
            startActivity(Intent(this, MainActivity::class.java).putExtra("mtAction", JSONObject().put("a", "task").put("id", id).toString()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)); finish()
        }
        var armed = false
        lateinit var del: TextView
        del = item("🗑  Törlés", color = 0xFFFB7185.toInt()) {
            if (!armed) { armed = true; del.text = "🗑  Biztosan törlöd? Koppints újra"; del.background = round(0x33FB7185, 12) }
            else { Ops.delete(this, id); finish() }
        }
    }

    /* ===== Nézetváltó ===== */
    private fun pick(wid: Int) {
        setupSheet("Mit mutasson a widget?")
        val cur = Widgets.view(this, wid)
        val choose = { v: String -> Store.prefs(this).edit().putString("w_view_$wid", v).apply(); Widgets.refresh(this); finish() }
        for ((v, n) in listOf("today" to "☀️  Ma", "inbox" to "📥  Gyűjtő", "next" to "📅  Következő", "quick" to "⚡  Gyorsak", "wait" to "⏳  Várakozás")) item(n, on = v == cur) { choose(v) }
        label("PROJEKTEK")
        fun walk(pid: String?, depth: Int) { for (p in Data.projKids(pid)) { val v = "p:" + p.optString("id"); item("●  " + p.optString("name"), color = try { Color.parseColor(p.optString("color")) } catch (e: Exception) { Color.WHITE }, indent = depth, on = v == cur) { choose(v) }; walk(p.optString("id"), depth + 1) } }
        walk(null, 0)
        label("SZŰRŐK")
        for ((k, n) in Widgets.BUILTIN) item(n, on = "b:$k" == cur) { choose("b:$k") }
        val fs = Data.obj("filters"); for (k in fs.keys()) { val f = fs.optJSONObject(k) ?: continue; item("★  " + f.optString("name"), on = "f:$k" == cur) { choose("f:$k") } }
        label("MEGJELENÉS")
        item("🎚  Átlátszóság és beállítások") { startActivity(Intent(this, WidgetConfigActivity::class.java).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, wid)); finish() }
    }
}

/** Widget-beállítások: háttér átlátszósága (és a ToDo widgetnél a nézet). Lerakáskor és a widget hosszú nyomásával is elérhető. */
class WidgetConfigActivity : SheetActivity() {
    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        Data.load(this)
        val wid = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        setResult(RESULT_CANCELED, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, wid))
        if (wid == AppWidgetManager.INVALID_APPWIDGET_ID) { finish(); return }
        setupSheet("Widget beállításai") { done(wid) }
        val p = Store.prefs(this)
        label("HÁTTÉR")
        val pct = TextView(this).apply { setTextColor(Color.WHITE); textSize = 15f; setPadding(dp(14), dp(4), dp(14), 0) }
        fun pctText(v: Int) = when (v) { 0 -> "Teljesen átlátszó"; 100 -> "Teljes háttér"; else -> "Háttér: $v%" } + if (v < 45) "  (a szöveg árnyékot kap)" else ""
        val cur = Widgets.alpha(this, wid)
        pct.text = pctText(cur)
        body.addView(pct)
        val sb = SeekBar(this).apply { max = 100; progress = cur; setPadding(dp(18), dp(12), dp(18), dp(12)) }
        sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(b: SeekBar?, v: Int, u: Boolean) { pct.text = pctText(v); p.edit().putInt("w_alpha_$wid", v).apply(); Widgets.refresh(this@WidgetConfigActivity) }
            override fun onStartTrackingTouch(b: SeekBar?) {}
            override fun onStopTrackingTouch(b: SeekBar?) {}
        })
        body.addView(sb)
        chips(listOf("0%", "25%", "50%", "75%", "100%")) { i -> sb.progress = i * 25 }
        val isTodo = AppWidgetManager.getInstance(this).getAppWidgetInfo(wid)?.provider?.className?.endsWith("TodoWidget") == true
        if (isTodo) {
            label("NÉZET")
            item("Váltás: " + Widgets.title(Widgets.view(this, wid))) { startActivity(Intent(this, WidgetActivity::class.java).putExtra("op", "pick").putExtra("wid", wid)) ; done(wid) }
        }
        label(" ")
        item("✓  Kész", color = 0xFF6EE7B7.toInt()) { done(wid) }
    }
    private fun done(wid: Int) {
        Widgets.refresh(this)
        setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, wid))
        finish()
    }
    override fun onBackPressed() { done(intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, 0)) }
}

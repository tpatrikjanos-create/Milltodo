package hu.milltodo

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Helyi tár (SharedPreferences) és a Firebase REST elérése a háttérrészeknek (widget, értesítés). */
object Store {
    fun prefs(c: Context): SharedPreferences = c.getSharedPreferences("mt", Context.MODE_PRIVATE)

    fun session(c: Context): JSONObject? {
        val s = prefs(c).getString("session", null) ?: return null
        return try {
            val j = JSONObject(s)
            if (j.optString("uid").isEmpty()) null else j
        } catch (e: Exception) { null }
    }

    fun widget(c: Context): JSONObject = try { JSONObject(prefs(c).getString("widget", "{}") ?: "{}") } catch (e: Exception) { JSONObject() }
    fun alarms(c: Context): JSONArray = try { JSONArray(prefs(c).getString("alarms", "[]") ?: "[]") } catch (e: Exception) { JSONArray() }

    /** Csak akkor írja felül, ha az adat frissebb (több eszköz is számolhatja). */
    fun saveOut(c: Context, widget: String?, alarms: String?, force: Boolean = false) {
        val p = prefs(c)
        val old = widget(c).optLong("at", 0)
        val nw = widget?.let { try { JSONObject(it).optLong("at", 0) } catch (e: Exception) { 0L } } ?: 0L
        if (!force && widget != null && nw < old) return
        p.edit().apply {
            if (widget != null) putString("widget", widget)
            if (alarms != null) putString("alarms", alarms)
        }.apply()
    }

    private fun http(url: String, method: String, body: String?, form: Boolean = false): String? {
        val con = URL(url).openConnection() as HttpURLConnection
        return try {
            con.requestMethod = method
            con.connectTimeout = 15000; con.readTimeout = 20000
            if (body != null) {
                con.doOutput = true
                con.setRequestProperty("Content-Type", if (form) "application/x-www-form-urlencoded" else "application/json")
                con.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            if (con.responseCode in 200..299) con.inputStream.bufferedReader().readText() else null
        } catch (e: Exception) { null } finally { con.disconnect() }
    }

    @Synchronized
    fun token(c: Context): String? {
        val s = session(c) ?: return null
        val p = prefs(c)
        val exp = p.getLong("tokExp", 0)
        if (exp - System.currentTimeMillis() > 120000) return p.getString("tok", null)
        val refresh = p.getString("refresh", null) ?: s.optString("refresh")
        val r = http("https://securetoken.googleapis.com/v1/token?key=" + s.optString("key"), "POST",
            "grant_type=refresh_token&refresh_token=" + URLEncoder.encode(refresh, "UTF-8"), true) ?: return null
        val j = JSONObject(r)
        p.edit().putString("tok", j.optString("id_token"))
            .putLong("tokExp", System.currentTimeMillis() + j.optLong("expires_in", 3600) * 1000)
            .putString("refresh", j.optString("refresh_token", refresh)).apply()
        return j.optString("id_token")
    }

    private fun url(c: Context, path: String): String? {
        val s = session(c) ?: return null
        val t = token(c) ?: return null
        return s.optString("db").trimEnd('/') + "/users/" + s.optString("uid") + "/" + path + ".json?auth=" + URLEncoder.encode(t, "UTF-8")
    }
    fun get(c: Context, path: String): String? = url(c, path)?.let { http(it, "GET", null) }
    fun put(c: Context, path: String, body: String): Boolean = url(c, path)?.let { http(it, "PUT", body) != null } ?: false
    fun delete(c: Context, path: String): Boolean = url(c, path)?.let { http(it, "DELETE", null) != null } ?: false
    fun dbUrl(c: Context, path: String): String? = url(c, path)
    fun forceRefresh(c: Context) = prefs(c).edit().putLong("tokExp", 0).apply()

    /** Művelet az appnak (kész, halasztás, felvétel). Ha nincs net, sorba kerül, a háttérszinkron küldi el. */
    fun op(c: Context, o: JSONObject) {
        val id = "o" + System.currentTimeMillis().toString(36) + (100..999).random()
        o.put("at", System.currentTimeMillis())
        val q = try { JSONObject(prefs(c).getString("opq", "{}") ?: "{}") } catch (e: Exception) { JSONObject() }
        q.put(id, o)
        prefs(c).edit().putString("opq", q.toString()).apply()
        Thread { flushOps(c) }.start()
    }

    @Synchronized
    fun flushOps(c: Context) {
        val q = try { JSONObject(prefs(c).getString("opq", "{}") ?: "{}") } catch (e: Exception) { return }
        val done = mutableListOf<String>()
        for (k in q.keys()) if (put(c, "todo/ops/$k", q.getJSONObject(k).toString())) done.add(k) else break
        if (done.isEmpty()) return
        val q2 = try { JSONObject(prefs(c).getString("opq", "{}") ?: "{}") } catch (e: Exception) { JSONObject() }
        done.forEach { q2.remove(it) }
        prefs(c).edit().putString("opq", q2.toString()).apply()
    }

    /** A widget helyi másolatából azonnal kiveszi a kipipált feladatot. */
    fun dropTask(c: Context, id: String) {
        val w = widget(c)
        val arr = w.optJSONArray("tasks") ?: return
        val out = JSONArray()
        var due = ""
        for (i in 0 until arr.length()) { val o = arr.getJSONObject(i); if (o.optString("id") != id) out.put(o) else due = o.optString("d") }
        w.put("tasks", out)
        prefs(c).edit().putString("widget", w.toString()).apply()
        markHandled(c, id, due)
    }
    fun markHandled(c: Context, id: String, d: String) {
        val h = prefs(c).getStringSet("handled", emptySet())!!.toMutableList()
        h.add("$id:$d"); prefs(c).edit().putStringSet("handled", h.takeLast(200).toSet()).apply()
    }
    fun isHandled(c: Context, id: String, d: String) = prefs(c).getStringSet("handled", emptySet())!!.contains("$id:$d")
}

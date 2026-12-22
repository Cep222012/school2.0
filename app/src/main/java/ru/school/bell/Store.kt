package ru.school.bell

import android.content.Context
import org.json.*
import java.time.*

/** Каждый профиль — отдельный JSON: свои звонки, предметы и ДЗ. */
class Store(context: Context) {
    val prefs = context.getSharedPreferences("data", Context.MODE_PRIVATE)
    private val bells = "09:00-09:45\n09:55-10:40\n11:00-11:45\n12:05-12:50\n13:00-13:45\n13:55-14:40\n14:50-15:35\n15:45-16:30\n16:40-17:25\n17:35-18:20\n18:30-19:15\n19:25-20:15"

    fun all(): JSONArray = JSONArray(prefs.getString("profiles", null) ?: JSONArray().put(blank("Обычная школа")).toString())
    fun blank(name: String) = JSONObject().put("name", name).put("bells", bells).put("days", JSONObject()).put("hw", JSONArray())
    val index get() = prefs.getInt("active", 0).coerceIn(0, all().length() - 1)
    fun active(): JSONObject = all().getJSONObject(index)
    fun update(change: (JSONObject) -> Unit) {
        val list = all()
        change(list.getJSONObject(index))
        prefs.edit().putString("profiles", list.toString()).apply()
    }
    fun add(profile: JSONObject) {
        val list = all().put(profile)
        prefs.edit().putString("profiles", list.toString()).putInt("active", list.length() - 1).apply()
    }
    fun import(text: String) {
        val p = JSONObject(text)
        p.getString("name"); p.getString("bells"); p.getJSONObject("days"); p.getJSONArray("hw")
        add(p)
    }

    fun status(now: LocalDateTime = LocalDateTime.now()): String {
        val p = active()
        val subjects = p.getJSONObject("days").optString(now.dayOfWeek.value.toString()).lines()
        val time = now.toLocalTime().withSecond(0).withNano(0)
        p.getString("bells").lines().forEachIndexed { i, line ->
            val subject = subjects.getOrNull(i)?.takeIf { it.isNotBlank() } ?: return@forEachIndexed
            val times = runCatching { line.split("-").map { LocalTime.parse(it.trim()) } }.getOrNull()
            if (times == null || times.size != 2 || time >= times[1]) return@forEachIndexed
            val current = time >= times[0]
            val minutes = Duration.between(time, if (current) times[1] else times[0]).toMinutes()
            return "${i + 1}. $subject\n" + (if (current) "До конца: " else "Начнётся через: ") + "$minutes мин"
        }
        return "Сегодня уроков больше нет"
    }
}

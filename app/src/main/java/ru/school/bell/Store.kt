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

    data class Lesson(val name: String, val room: String, val start: LocalTime, val end: LocalTime, val ahead: Int)

    /** Незакончившиеся уроки ближайшего учебного дня. */
    fun upcoming(now: LocalDateTime = LocalDateTime.now()): List<Lesson> {
        val p = active()
        val bellRows = p.getString("bells").lines()
        for (ahead in 0..7) {
            val day = now.plusDays(ahead.toLong()).dayOfWeek.value
            val subjects = p.getJSONObject("days").optString("$day").lines()
            val found = bellRows.mapIndexedNotNull { i, row ->
                val name = subjects.getOrNull(i)?.takeIf { it.isNotBlank() } ?: return@mapIndexedNotNull null
                val t = runCatching { row.split("-").map { LocalTime.parse(it.trim()) } }.getOrNull()
                if (t == null || t.size != 2 || (ahead == 0 && now.toLocalTime() >= t[1])) null
                else Lesson(name, p.optJSONObject("rooms")?.optString("$day-$i").orEmpty(), t[0], t[1], ahead)
            }
            if (found.isNotEmpty()) return found
        }
        return emptyList()
    }
}

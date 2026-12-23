package ru.school.bell

import android.app.*
import android.appwidget.*
import android.content.*
import android.widget.RemoteViews
import androidx.work.*
import java.util.concurrent.TimeUnit

class BellWidget : AppWidgetProvider() {
    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        refresh(context)
    }
    companion object {
        private fun room(r: String) = if (r.isBlank()) "" else "каб. $r"

        private fun fill(c: Context, v: RemoteViews) {
            val store = Store(c)
            val today = java.time.LocalDate.now().dayOfWeek
            val missing = today.value <= 5 && store.active().getJSONObject("days").optString("${today.value}").isBlank()
            val list = if (missing) emptyList() else store.upcoming()
            val now = java.time.LocalTime.now().withSecond(0).withNano(0)
            val first = list.firstOrNull()
            val current = first != null && first.ahead == 0 && now >= first.start
            v.setTextViewText(R.id.label, if (current) "СЕЙЧАС" else "СЛЕДУЮЩИЙ УРОК")
            v.setTextViewText(R.id.name, first?.name ?: if (missing) "Не заполнено" else "Уроков нет")
            v.setTextViewText(R.id.room, room(first?.room.orEmpty()))
            v.setTextViewText(R.id.time, first?.let { "${it.start} – ${it.end}" } ?: "")
            v.setTextViewText(R.id.day, when {
                first == null -> "Добавьте уроки: " + today.getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale("ru"))
                first.ahead == 0 -> {
                    val minutes = java.time.Duration.between(now, if (current) first.end else first.start).toMinutes()
                    (if (current) "До конца: " else "Через ") + "$minutes мин"
                }
                first.ahead == 1 -> "Завтра"
                else -> java.time.LocalDate.now().plusDays(first.ahead.toLong()).dayOfWeek
                    .getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale("ru"))
            })
            listOf(R.id.n1 to R.id.i1, R.id.n2 to R.id.i2, R.id.n3 to R.id.i3).forEachIndexed { i, ids ->
                val l = list.getOrNull(i + 1)
                v.setTextViewText(ids.first, l?.name ?: if (i == 0) "Больше нет" else "")
                v.setTextViewText(ids.second, l?.let { listOf(it.start.toString(), room(it.room)).filter { s -> s.isNotEmpty() }.joinToString(" · ") } ?: "")
            }
        }

        fun refresh(c: Context) {
            val manager = AppWidgetManager.getInstance(c)
            val ids = manager.getAppWidgetIds(ComponentName(c, BellWidget::class.java))
            if (ids.isEmpty()) return
            val views = RemoteViews(c.packageName, R.layout.widget)
            fill(c, views)
            views.setOnClickPendingIntent(R.id.root, PendingIntent.getActivity(c, 0, Intent(c, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
            manager.updateAppWidget(ids, views)

            val alarm = c.getSystemService(AlarmManager::class.java)
            val tick = PendingIntent.getBroadcast(c, 1, Intent(c, BellWidget::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val next = (System.currentTimeMillis() / 60000 + 1) * 60000
            if (android.os.Build.VERSION.SDK_INT < 31 || alarm.canScheduleExactAlarms())
                alarm.setExactAndAllowWhileIdle(AlarmManager.RTC, next, tick)
            else alarm.setAndAllowWhileIdle(AlarmManager.RTC, next, tick)

            WorkManager.getInstance(c).enqueueUniquePeriodicWork("widget", ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<RefreshWorker>(15, TimeUnit.MINUTES).build())
        }
    }
}

class RefreshWorker(c: Context, p: WorkerParameters) : Worker(c, p) {
    override fun doWork(): Result { BellWidget.refresh(applicationContext); return Result.success() }
}

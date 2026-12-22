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
        fun refresh(c: Context) {
            val manager = AppWidgetManager.getInstance(c)
            val ids = manager.getAppWidgetIds(ComponentName(c, BellWidget::class.java))
            if (ids.isEmpty()) return
            val views = RemoteViews(c.packageName, R.layout.widget)
            views.setTextViewText(R.id.text, Store(c).status())
            views.setOnClickPendingIntent(R.id.text, PendingIntent.getActivity(c, 0, Intent(c, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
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

package com.meenbeese.chronos.alarm

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.meenbeese.chronos.activities.MainActivity
import com.meenbeese.chronos.receivers.AlarmReceiver

internal object AlarmScheduler {
    fun schedule(context: Context, alarmId: Int, atMillis: Long) {
        val manager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val show = PendingIntent.getActivity(
            context, alarmId, Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        manager.setAlarmClock(
            AlarmManager.AlarmClockInfo(atMillis, show),
            alarmIntent(context, alarmId, atMillis)
        )
    }

    fun cancel(context: Context, alarmId: Int) {
        val manager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        manager.cancel(alarmIntent(context, alarmId, 0L))
    }

    private fun alarmIntent(context: Context, alarmId: Int, atMillis: Long): PendingIntent = PendingIntent.getBroadcast(
        context,
        alarmId,
        Intent(context, AlarmReceiver::class.java)
            .putExtra(AlarmReceiver.EXTRA_ALARM_ID, alarmId)
            .putExtra(AlarmReceiver.EXTRA_TRIGGER_AT, atMillis),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )
}

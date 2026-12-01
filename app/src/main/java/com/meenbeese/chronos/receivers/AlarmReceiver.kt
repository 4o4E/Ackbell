package com.meenbeese.chronos.receivers

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.meenbeese.chronos.alarm.AlarmCoordinator
import com.meenbeese.chronos.services.AlarmRingingService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val alarmId = intent.getIntExtra(EXTRA_ALARM_ID, -1)
        if (alarmId < 0) {
            Log.w("AlarmReceiver", "Alarm broadcast has no valid alarm id")
            return
        }
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val coordinator = AlarmCoordinator.get(context)
                val alarm = coordinator.alarmForTrigger(
                    alarmId,
                    intent.getLongExtra(EXTRA_TRIGGER_AT, -1L)
                )
                if (alarm == null) {
                    coordinator.refresh()
                    return@launch
                }
                AlarmRingingService.start(context, alarm)
                coordinator.onAlarmTriggered(alarmId)
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        const val EXTRA_ALARM_ID = "meenbeese.chronos.EXTRA_ALARM_ID"
        const val EXTRA_TRIGGER_AT = "meenbeese.chronos.EXTRA_TRIGGER_AT"
    }
}

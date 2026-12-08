package com.meenbeese.chronos.receivers

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.meenbeese.chronos.alarm.AlarmCoordinator
import com.meenbeese.chronos.reminders.AndroidReminders
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class RestoreOnBootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                AlarmCoordinator.get(context).refresh()
                AndroidReminders.enqueueSync(context)
            } finally {
                pendingResult.finish()
            }
        }
    }
}

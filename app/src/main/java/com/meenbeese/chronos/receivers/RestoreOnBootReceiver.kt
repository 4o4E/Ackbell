package com.meenbeese.chronos.receivers

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.meenbeese.chronos.alarm.AlarmCoordinator
import com.meenbeese.chronos.sync.AlarmSync
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class RestoreOnBootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val pendingResult = goAsync()
        val lockedBoot = intent.action == Intent.ACTION_LOCKED_BOOT_COMPLETED
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val coordinator = AlarmCoordinator.get(context)
                coordinator.refresh()
                if (intent.action == Intent.ACTION_TIME_CHANGED ||
                    intent.action == Intent.ACTION_TIMEZONE_CHANGED
                ) {
                    coordinator.refreshSyncSnapshots(force = true)
                    if (context.getSystemService(android.os.UserManager::class.java).isUserUnlocked) {
                        AlarmSync.enqueue(context)
                    }
                }
                if (!lockedBoot && intent.action in setOf(
                        Intent.ACTION_BOOT_COMPLETED,
                        Intent.ACTION_USER_UNLOCKED
                    )
                ) {
                    AlarmSync.enqueue(context)
                }
            } finally {
                pendingResult.finish()
            }
        }
    }
}

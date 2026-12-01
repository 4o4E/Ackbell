package com.meenbeese.chronos

import android.app.Application
import android.os.UserManager
import androidx.work.Configuration
import com.meenbeese.chronos.sync.AlarmSync

class AckbellApplication : Application(), Configuration.Provider {
    override val workManagerConfiguration get() = Configuration.Builder().build()
    override fun onCreate() {
        super.onCreate()
        // Direct Boot can deliver an alarm before credential-protected storage is accessible.
        if (getSystemService(UserManager::class.java).isUserUnlocked) AlarmSync.enqueue(this)
    }
}

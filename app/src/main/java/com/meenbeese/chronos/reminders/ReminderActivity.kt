package com.meenbeese.chronos.reminders

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import chronos.reminders.ui.AckbellTheme
import androidx.compose.runtime.LaunchedEffect
import chronos.reminders.ui.ReminderScreen
import com.meenbeese.chronos.debug.DebugSandbox

class ReminderActivity:ComponentActivity() {
    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState)
        val sandbox = DebugSandbox.active
        val live = AndroidReminders.client(this)
        val control = sandbox?.reminders ?: live
        val p=intent.data?.pathSegments
        val open=if(p!=null && p.size==3) p[0] to p[1].toLong() else null
        setContent { AckbellTheme {
            if (sandbox == null) LaunchedEffect(Unit) { live.load(); if(live.view.value.connected) AndroidReminders.resumeSync(this@ReminderActivity) }
            ReminderScreen(control,onBack={finish()},openItem=open)
        } }
    }
}

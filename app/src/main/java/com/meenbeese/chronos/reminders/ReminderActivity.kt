package com.meenbeese.chronos.reminders

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.LaunchedEffect
import chronos.reminders.ui.ReminderScreen

class ReminderActivity:ComponentActivity() {
    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState)
        val control=AndroidReminders.client(this)
        val p=intent.data?.pathSegments
        val open=if(p!=null && p.size==3) p[0] to p[1].toLong() else null
        setContent { MaterialTheme {
            LaunchedEffect(Unit) { control.load(); if(control.view.value.connected) AndroidReminders.resumeSync(this@ReminderActivity) }
            ReminderScreen(control,onBack={finish()},openItem=open)
        } }
    }
}

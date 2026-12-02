package com.meenbeese.chronos.activities

import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import chronos.reminders.ui.AckbellTheme
import com.meenbeese.chronos.services.AlarmRingingService

class AlarmActivity : ComponentActivity() {
    private val label = mutableStateOf("")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        @Suppress("DEPRECATION")
        window.addFlags(WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        label.value = intent.getStringExtra(EXTRA_LABEL).orEmpty()
        setContent { AckbellTheme { Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                Text(label.value.ifBlank { "闹钟" }, style = MaterialTheme.typography.displaySmall)
                Spacer(Modifier.height(24.dp))
                Button(onClick = { stopService(Intent(this@AlarmActivity, AlarmRingingService::class.java)); finish() }) { Text("停止响铃") }
            }
        } } }
    }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); setIntent(intent); label.value = intent.getStringExtra(EXTRA_LABEL).orEmpty() }
    companion object { const val EXTRA_LABEL = "alarm-label" }
}

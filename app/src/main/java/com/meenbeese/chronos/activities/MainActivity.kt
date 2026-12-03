package com.meenbeese.chronos.activities

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.AlarmClock
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import chronos.reminders.ui.AckbellTheme
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.meenbeese.chronos.BuildConfig
import com.meenbeese.chronos.debug.DebugSandbox
import com.meenbeese.chronos.debug.DebugPanel
import com.meenbeese.chronos.debug.rememberDebugPanel
import com.meenbeese.chronos.alarm.AlarmCoordinator
import com.meenbeese.chronos.db.AlarmSerdes
import com.meenbeese.chronos.reminders.AndroidReminders
import com.meenbeese.chronos.reminders.ReminderActivity
import com.meenbeese.chronos.sync.*
import com.meenbeese.chronos.ui.screens.AlarmHubScreen
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private var request by mutableStateOf<Intent?>(null)
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); setIntent(intent); request = intent }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState); request = intent
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        setContent { AckbellTheme { Schedule(request) } }
    }
    @Composable private fun Schedule(incoming: Intent?) {
        val sandbox = DebugSandbox.active
        val alarms = sandbox?.alarms ?: remember { AlarmCoordinator.get(this) }
        val plans by remember(alarms) { alarms.observePlans() }.collectAsState(emptyList())
        val liveClient = remember { AndroidReminders.client(this) }
        val client = sandbox?.reminders ?: liveClient
        val reminders by client.view.collectAsState()
        val debugPanel = rememberDebugPanel()
        var error by remember { mutableStateOf<String?>(null) }; val scope = rememberCoroutineScope()
        fun action(block: suspend () -> Unit) { scope.launch { try { block() } catch (e: CancellationException) { throw e } catch (e: Exception) { error = e.localizedMessage ?: e.javaClass.simpleName } } }
        var settings by remember { mutableStateOf(false) }; var ha by remember { mutableStateOf<HaSettings?>(null) }; var scripts by remember { mutableStateOf(emptyList<HaScript>()) }; var haError by remember { mutableStateOf<String?>(null) }
        suspend fun refreshScripts() {
            if (sandbox != null) return
            try { scripts = if (ha != null) HaConnection.scripts(this) else emptyList(); haError = null }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { scripts = emptyList(); haError = e.localizedMessage ?: "家居服务无法连接" }
        }
        LaunchedEffect(sandbox) {
            if (sandbox == null) {
                action { alarms.refresh() }
                action { ha = HaConnection.load(this@MainActivity) }
                action { liveClient.load(); if (liveClient.view.value.connected) AndroidReminders.resumeSync(this@MainActivity) }
            } else { ha = null; scripts = emptyList(); haError = null }
        }
        LaunchedEffect(ha, sandbox) { refreshScripts() }
        BackHandler(settings) { settings = false }
        if (settings) {
            val backup = remember { AlarmSerdes() }
            val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri -> if (uri != null) action {
                val (json, _) = backup.exportAlarmDataAsJson(this).fold({ throw it }, { it }); withContext(Dispatchers.IO) { requireNotNull(contentResolver.openOutputStream(uri,"wt")).bufferedWriter().use { it.write(json) } }
            } }
            val restore = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) action {
                val json = withContext(Dispatchers.IO) { requireNotNull(contentResolver.openInputStream(uri)).bufferedReader().use { it.readText() } }; backup.importAlarmDataFromJson(this,json).fold({ throw it }, {})
            } }
            Surface(Modifier.fillMaxSize()) { Column(Modifier.systemBarsPadding().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("设置",style=MaterialTheme.typography.headlineMedium)
                ListItem(headlineContent = { Text("提醒与后端连接") },
                    supportingContent = { Text(if (reminders.connected) "已连接 · ${reminders.device.name}" else "填写服务地址和访问令牌") },
                    modifier = Modifier.clickable { startActivity(Intent(this@MainActivity, ReminderActivity::class.java)) })
                Button({ export.launch("ackbell-alarms.json") }, enabled = sandbox == null) { Text("导出闹钟") }
                OutlinedButton({ restore.launch(arrayOf("application/json","text/plain")) }, enabled = sandbox == null) { Text("从备份替换闹钟") }
                OutlinedButton({ startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,packageName)) }) { Text("通知权限") }
                if (Build.VERSION.SDK_INT >= 31 && !getSystemService(AlarmManager::class.java).canScheduleExactAlarms()) OutlinedButton({ startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,Uri.parse("package:$packageName"))) }) { Text("允许精确闹钟") }
                if (Build.VERSION.SDK_INT >= 34 && !getSystemService(NotificationManager::class.java).canUseFullScreenIntent()) OutlinedButton({ startActivity(Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT,Uri.parse("package:$packageName"))) }) { Text("允许锁屏响铃界面") }
                HorizontalDivider()
                val version = "版本 ${BuildConfig.VERSION_NAME}" + if (BuildConfig.BUILD_TYPE == "debug") " · Debug" else ""
                ListItem(headlineContent = { Text(version) },
                    modifier = if (BuildConfig.BUILD_TYPE == "debug") Modifier.clickable { debugPanel.tapVersion() } else Modifier)
                TextButton({ settings = false }) { Text("返回安排") }; error?.let { Text(it,color=MaterialTheme.colorScheme.error) }
            } }
        } else key(incoming, sandbox) {
            AlarmHubScreen(plans=plans, reminderView=reminders, onToggleReminder={ rule, enabled -> action { client.saveRules(reminders.version,reminders.rules.map { if(it.id==rule.id) it.copy(enabled=enabled) else it }) } },
                onSaveReminder = { snapshot, id, updated ->
                    client.saveRules(snapshot.version, snapshot.rules.mapNotNull { if (it.id == id) updated else it })
                },
                scripts=if (sandbox == null) scripts else emptyList(), haConfigured=sandbox == null && ha!=null, haSettings=ha.takeIf { sandbox == null }, haError=haError.takeIf { sandbox == null },
                startWithEditor=incoming?.action==AlarmClock.ACTION_SET_ALARM,
                initialHour=incoming?.getIntExtra(AlarmClock.EXTRA_HOUR,-1)?.takeIf { it in 0..23 }, initialMinute=incoming?.getIntExtra(AlarmClock.EXTRA_MINUTES,-1)?.takeIf { it in 0..59 }, operationError=error,onDismissError={error=null},
                onCreateAlarm={ alarms.saveAlarm(it) },onUpdateAlarm={ alarms.saveAlarm(it) },onDeleteAlarm={ action { alarms.deleteAlarm(it) } },onEnabled={ id,v -> action { alarms.setEnabled(id,v) } },
                onSaveAdjustment={ alarms.saveAdjustment(it) },onPreviewAdjustment=alarms::previewAdjustment,onDeleteAdjustment={ action { alarms.deleteAdjustment(it) } },onSaveLink={ alarms.saveLink(it) },onDeleteLink={ action { alarms.deleteLink(it) } },
                onSaveHa={ check(sandbox == null) { "测试模式不连接 Home Assistant" }; HaConnection.save(this,it); ha=it; AlarmSync.enqueue(this) },onClearHa={ if (sandbox == null) action { HaConnection.clear(this@MainActivity); ha=null } },
                onRefreshScripts={ action { refreshScripts() } },onRefreshHolidays={ action { check(sandbox == null) { "测试模式不联网更新日历" }; alarms.refreshHolidays() } },
                onSync={ if (sandbox == null) action { AlarmSync.syncNow(this@MainActivity); alarms.refresh() } },onOpenSettings={settings=true})
        }
        if (BuildConfig.BUILD_TYPE == "debug") DebugPanel(debugPanel, onReturnToSchedule = { error = null; settings = false })
    }
}

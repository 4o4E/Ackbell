package com.meenbeese.chronos.activities

import android.Manifest
import android.app.Activity
import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.AlarmClock
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.core.content.IntentCompat
import chronos.reminders.AlarmSound
import chronos.reminders.ReleasePlatform
import chronos.reminders.ui.AckbellTheme
import chronos.reminders.ui.RuleWorkspace
import chronos.reminders.ui.SettingDivider
import chronos.reminders.ui.SettingGroup
import chronos.reminders.ui.SettingRow
import chronos.reminders.ui.WorkspaceRequest
import chronos.reminders.ui.rememberAppUpdate
import com.meenbeese.chronos.BuildConfig
import com.meenbeese.chronos.alarm.AlarmCoordinator
import com.meenbeese.chronos.db.AlarmSerdes
import com.meenbeese.chronos.debug.DebugActions
import com.meenbeese.chronos.debug.DebugEntryGesture
import com.meenbeese.chronos.debug.DebugSandbox
import com.meenbeese.chronos.reminders.AndroidReminders
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private var request by mutableStateOf<WorkspaceRequest?>(null)
    private var sequence = 0L

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); setIntent(intent); accept(intent) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        accept(intent)
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        setContent { AckbellTheme { Schedule() } }
    }

    private fun accept(intent: Intent) {
        val p = intent.data?.takeIf { it.scheme == "chronos-reminder" && it.authority == "record" }?.pathSegments
        val at = p?.getOrNull(1)?.toLongOrNull()
        if (p?.size == 3 && at != null && intent.action == "detail") {
            request = WorkspaceRequest(++sequence, reminder = p[0] to at)
        } else if (intent.action == AlarmClock.ACTION_SET_ALARM) {
            val hour = intent.getIntExtra(AlarmClock.EXTRA_HOUR, -1)
            val minute = intent.getIntExtra(AlarmClock.EXTRA_MINUTES, -1)
            request = WorkspaceRequest(++sequence, alarmMinute = (hour * 60 + minute).takeIf { hour in 0..23 && minute in 0..59 }, createAlarm = true)
        }
    }

    @Composable private fun Schedule() {
        val sandbox = DebugSandbox.active
        val client = remember { AndroidReminders.client(this) }
        val live = remember { AndroidReminders.alarms(this) }
        val debugGesture = remember { DebugEntryGesture() }
        val debugBuild = BuildConfig.BUILD_TYPE == "debug"
        val updates = rememberAppUpdate(BuildConfig.VERSION_NAME, ReleasePlatform.Android)
        val installUpdate = rememberAndroidInstaller(this)
        val snackbar = remember { SnackbarHostState() }
        val scope = rememberCoroutineScope()
        var error by remember { mutableStateOf<String?>(null) }
        var refresh by remember { mutableLongStateOf(0) }
        fun operation(block: suspend () -> Unit) {
            scope.launch {
                try { error = null; block() } catch (failure: CancellationException) { throw failure }
                catch (failure: Exception) { error = failure.message ?: "操作未完成" }
            }
        }
        LaunchedEffect(Unit) { client.load(); live.load(); if (client.view.value.connected) AndroidReminders.resumeSync(this@MainActivity) }
        val backup = remember { AlarmSerdes() }
        val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri -> if (uri != null) operation {
            val (json, _) = backup.exportAlarmDataAsJson(this).fold({ throw it }, { it })
            withContext(Dispatchers.IO) { requireNotNull(contentResolver.openOutputStream(uri, "wt")).bufferedWriter().use { it.write(json) } }
        } }
        val restore = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) operation {
            val json = withContext(Dispatchers.IO) { requireNotNull(contentResolver.openInputStream(uri)).bufferedReader().use { it.readText() } }
            backup.importAlarmDataFromJson(this, json).fold({ throw it }, {}); live.reloadLocalBackup()
        } }
        var ringResult by remember { mutableStateOf<((AlarmSound?) -> Unit)?>(null) }
        val ringIntent = remember {
            Intent(RingtoneManager.ACTION_RINGTONE_PICKER)
                .putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_ALARM)
                .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
                .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, true)
                .putExtra(RingtoneManager.EXTRA_RINGTONE_DEFAULT_URI, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM))
        }
        val hasRingPicker = remember(ringIntent) { ringIntent.resolveActivity(packageManager) != null }
        val ringPicker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val select = ringResult
            ringResult = null
            if (result.resultCode == Activity.RESULT_OK && result.data != null && select != null) {
                val uri = IntentCompat.getParcelableExtra(requireNotNull(result.data), RingtoneManager.EXTRA_RINGTONE_PICKED_URI, Uri::class.java)
                scope.launch {
                    try { select(uri?.let { live.pickerSound(it) }) }
                    catch (failure: CancellationException) { throw failure }
                    catch (failure: Exception) { snackbar.showSnackbar(failure.message ?: "无法读取所选铃声") }
                }
            }
        }
        val connection by client.view.collectAsState()
        RuleWorkspace(
            sandbox?.reminders ?: client, sandbox?.alarms ?: live, request.takeIf { sandbox == null }, refresh,
            snackbarHostState = snackbar,
            pickLocalSound = if (sandbox == null && hasRingPicker) {
                { selected, accept ->
                    scope.launch {
                        if (ringResult != null) return@launch
                        ringResult = accept
                        try {
                            val uri = selected?.let { live.pickerUri(it) }
                            ringPicker.launch(Intent(ringIntent).putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, uri))
                        } catch (failure: CancellationException) { throw failure }
                        catch (failure: Exception) {
                            ringResult = null
                            snackbar.showSnackbar(failure.message ?: "无法打开系统铃声选择")
                        }
                    }
                }
            } else null,
            globalFloatingAction = sandbox?.let { testing ->
                {
                    DebugActions(
                        onFill = { operation { testing.fill(); refresh++ } },
                        onClear = { operation { testing.clear(); refresh++ } },
                        onExit = {
                            DebugSandbox.exit()
                            snackbar.currentSnackbarData?.dismiss()
                            scope.launch { snackbar.showSnackbar("已退出测试模式") }
                        }
                    )
                }
            }
        ) {
            SettingGroup("闹钟") {
                SettingRow("更新工作日日历", enabled = sandbox == null,
                    onClick = { operation { AlarmCoordinator.get(this@MainActivity).refreshHolidays(); live.load() } })
                if (Build.VERSION.SDK_INT >= 31 && !getSystemService(AlarmManager::class.java).canScheduleExactAlarms()) {
                    SettingDivider()
                    SettingRow("允许精确闹钟", onClick = { startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:$packageName"))) })
                }
                if (Build.VERSION.SDK_INT >= 34 && !getSystemService(NotificationManager::class.java).canUseFullScreenIntent()) {
                    SettingDivider()
                    SettingRow("允许锁屏响铃界面", onClick = { startActivity(Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:$packageName"))) })
                }
            }
            SettingGroup("通知") {
                SettingRow("通知权限", onClick = { startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)) })
            }
            SettingGroup("备份") {
                SettingRow("导出本机闹钟", enabled = sandbox == null, onClick = { export.launch("ackbell-alarms.json") })
                SettingDivider()
                SettingRow("从备份替换本机闹钟", enabled = sandbox == null && !connection.connected,
                    onClick = { restore.launch(arrayOf("application/json", "text/plain")) })
            }
            SettingGroup("版本与更新") {
                SettingRow("版本号", description = BuildConfig.VERSION_NAME + if (debugBuild) " · Debug" else "",
                    onClick = if (debugBuild && sandbox == null) {
                        {
                            if (debugGesture.tap()) {
                                request = null
                                DebugSandbox.enter()
                                scope.launch { snackbar.showSnackbar("已进入测试模式，正式数据不受影响") }
                            }
                        }
                    } else null)
                if (BuildConfig.BUILD_TYPE == "release") updates.Rows(installUpdate)
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
    }
}

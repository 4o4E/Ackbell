package com.meenbeese.chronos.ui.screens
import android.media.RingtoneManager
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.ui.draw.rotate
import chronos.reminders.ClientView
import chronos.reminders.Rule
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimeInput
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.semantics.contentDescription
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.meenbeese.chronos.alarm.AlarmLink
import com.meenbeese.chronos.alarm.AlarmPlan
import com.meenbeese.chronos.alarm.AlarmRule
import com.meenbeese.chronos.alarm.AdjustmentMode
import com.meenbeese.chronos.alarm.DateAdjustment
import com.meenbeese.chronos.data.AlarmData
import com.meenbeese.chronos.data.SoundData
import com.meenbeese.chronos.sync.HaScript
import com.meenbeese.chronos.sync.HaSettings
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Calendar

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DatePickerEntry(value: String, label: String, onDateSelected: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    OutlinedButton(onClick = { open = true }) { Text("选择$label") }
    if (open) {
        val initialMillis = runCatching { LocalDate.parse(value).toEpochMillis() }.getOrNull()
        val state = rememberDatePickerState(initialSelectedDateMillis = initialMillis)
        DatePickerDialog(
            onDismissRequest = { open = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { onDateSelected(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate().toString()) }
                    open = false
                }, enabled = state.selectedDateMillis != null) { Text("确定") }
            },
            dismissButton = { TextButton(onClick = { open = false }) { Text("取消") } }
        ) { DatePicker(state = state) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DateRangePickerEntry(start: String, end: String, onRangeSelected: (String, String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    OutlinedButton(onClick = { open = true }) { Text("选择日期范围") }
    if (open) {
        val startMillis = runCatching { LocalDate.parse(start).toEpochMillis() }.getOrNull()
        val endMillis = runCatching { LocalDate.parse(end).toEpochMillis() }.getOrNull()
        val state = rememberDateRangePickerState(
            initialSelectedStartDateMillis = startMillis,
            initialSelectedEndDateMillis = endMillis
        )
        DatePickerDialog(
            onDismissRequest = { open = false },
            confirmButton = {
                TextButton(onClick = {
                    val first = state.selectedStartDateMillis
                    val last = state.selectedEndDateMillis
                    if (first != null && last != null) {
                        onRangeSelected(
                            Instant.ofEpochMilli(first).atZone(ZoneOffset.UTC).toLocalDate().toString(),
                            Instant.ofEpochMilli(last).atZone(ZoneOffset.UTC).toLocalDate().toString()
                        )
                    }
                    open = false
                }, enabled = state.selectedStartDateMillis != null && state.selectedEndDateMillis != null) { Text("确定") }
            },
            dismissButton = { TextButton(onClick = { open = false }) { Text("取消") } }
        ) {
            DateRangePicker(state = state, modifier = Modifier.heightIn(max = 480.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TimePickerEntry(value: String, label: String, onTimeSelected: (Int, Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    if (open) {
        val initialHour = value.take(2).toIntOrNull()?.coerceIn(0, 23) ?: 0
        val initialMinute = value.drop(2).take(2).toIntOrNull()?.coerceIn(0, 59) ?: 0
        val state = rememberTimePickerState(initialHour, initialMinute, is24Hour = true)
        var useDial by remember { mutableStateOf(true) }
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text("选择$label") },
            text = {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    if (useDial) TimePicker(state = state) else TimeInput(state = state)
                    TextButton(onClick = { useDial = !useDial }) {
                        Text(if (useDial) "切换为键盘输入" else "切换为表盘选择")
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    onTimeSelected(state.hour, state.minute)
                    open = false
                }) { Text("确定") }
            },
            dismissButton = { TextButton(onClick = { open = false }) { Text("取消") } }
        )
    } else {
        OutlinedButton(onClick = { open = true }) { Text("选择$label") }
    }
}

private fun LocalDate.toEpochMillis(): Long = atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
private val weekdays = listOf("日", "一", "二", "三", "四", "五", "六")
private val dateTimeFormat = DateTimeFormatter.ofPattern("yyyy年M月d日 EEEE HH:mm", java.util.Locale.CHINA)
private val dateFormat = DateTimeFormatter.ofPattern("yyyy年M月d日 EEEE", java.util.Locale.CHINA)
private val clockFormat = DateTimeFormatter.ofPattern("HH:mm")

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun AlarmHubScreen(
    plans: List<AlarmPlan>,
    reminderView: ClientView,
    onToggleReminder: (Rule, Boolean) -> Unit,
    scripts: List<HaScript>,
    haConfigured: Boolean,
    haSettings: HaSettings?,
    haError: String?,
    startWithEditor: Boolean = false,
    initialHour: Int? = null,
    initialMinute: Int? = null,
    operationError: String?,
    onDismissError: () -> Unit,
    onCreateAlarm: suspend (AlarmData) -> Unit,
    onUpdateAlarm: suspend (AlarmData) -> Unit,
    onDeleteAlarm: (Int) -> Unit,
    onEnabled: (Int, Boolean) -> Unit,
    onSaveAdjustment: suspend (DateAdjustment) -> Unit,
    onPreviewAdjustment: suspend (DateAdjustment) -> AlarmPlan,
    onDeleteAdjustment: (Long) -> Unit,
    onSaveLink: suspend (AlarmLink) -> Unit,
    onDeleteLink: (Long) -> Unit,
    onSaveHa: suspend (HaSettings) -> Unit,
    onClearHa: () -> Unit,
    onRefreshScripts: () -> Unit,
    onRefreshHolidays: () -> Unit,
    onSync: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    var createAlarm by remember { mutableStateOf(startWithEditor) }
    var editingPlan by remember { mutableStateOf<AlarmPlan?>(null) }
    val saveScope = rememberCoroutineScope()
    var saving by remember { mutableStateOf(false) }
    var saveError by remember { mutableStateOf<String?>(null) }

    fun saveForm(action: suspend () -> Unit, onSuccess: () -> Unit) {
        if (saving) return
        saveScope.launch {
            saving = true
            saveError = null
            try {
                action()
                onSuccess()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                saveError = error.message?.takeIf(String::isNotBlank) ?: "保存失败，请检查输入后重试。"
            } finally {
                saving = false
            }
        }
    }
    var adjustmentForm by remember { mutableStateOf<Pair<AlarmPlan, DateAdjustment?>?>(null) }
    var linkForm by remember { mutableStateOf<Pair<AlarmPlan, AlarmLink?>?>(null) }
    var haDialog by remember { mutableStateOf(false) }
    var showHaControls by remember { mutableStateOf(false) }
    LaunchedEffect(startWithEditor, initialHour, initialMinute) {
        if (startWithEditor) createAlarm = true
    }

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text("我的安排", fontWeight = FontWeight.SemiBold) },
                actions = {
                    val context = androidx.compose.ui.platform.LocalContext.current
                    TextButton(onClick = { context.startActivity(android.content.Intent(context, com.meenbeese.chronos.reminders.ReminderActivity::class.java)) }) { Text("提醒") }
                    TextButton(onClick = onOpenSettings) { Text("设置") }
                }
            )
        },
        floatingActionButton = {
            Button(onClick = { createAlarm = true }) { Text("新建闹钟") }
        }
    ) { insets ->
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 420.dp),
            modifier = Modifier.fillMaxSize().padding(insets),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                    Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                if (haConfigured) "家居同步已配置" else "家居联动未配置",
                                Modifier.weight(1f), style = MaterialTheme.typography.titleMedium
                            )
                            if (haConfigured) {
                                TextButton(onClick = { showHaControls = !showHaControls }) {
                                    Text(if (showHaControls) "收起" else "管理")
                                }
                            }
                        }
                        haError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                        if (!haConfigured || showHaControls) {
                            Text(if (haConfigured) "本地闹钟独立运行；同步状态以每条安排的确认结果为准。" else "配置 Home Assistant 后，可为闹钟关联允许列表中的脚本。", style = MaterialTheme.typography.bodyMedium)
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(onClick = { saveError = null; haDialog = true }) { Text(if (haConfigured) "连接设置" else "配置 HA") }
                                if (haConfigured) OutlinedButton(onClick = onRefreshScripts) { Text("刷新脚本") }
                                OutlinedButton(onClick = onRefreshHolidays) { Text("更新节假日") }
                                if (haConfigured) OutlinedButton(onClick = onSync) { Text("立即同步") }
                            }
                        }
                    }
                }
            }
            if (plans.isEmpty() && reminderView.rules.isEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("还没有安排", style = MaterialTheme.typography.titleLarge)
                            Text("新建闹钟，或打开提醒添加通知规则。")
                        }
                    }
                }
            }
            items(plans.size, span = { GridItemSpan(1) }, key = { plans[it].alarm.id }) { index ->
                val plan = plans[index]
                AlarmPlanCard(
                    haConfigured = haConfigured,
                    plan = plan,
                    onEnabled = { onEnabled(plan.alarm.id, it) },
                    onEdit = { editingPlan = plan },
                    onAdjust = { adjustmentForm = plan to null },
                    onLinks = { linkForm = plan to null },
                    onEditAdjustment = { adjustmentForm = plan to it },
                    onEditLink = { linkForm = plan to it },
                    onDelete = { onDeleteAlarm(plan.alarm.id) },
                    onDeleteAdjustment = onDeleteAdjustment,
                    onDeleteLink = onDeleteLink
                )
            }
            items(reminderView.rules.size, key = { "notice/${reminderView.rules[it].id}" }) { index ->
                val rule = reminderView.rules[index]
                var expanded by remember(rule.id) { mutableStateOf(false) }
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Row(Modifier.weight(1f).clickable { expanded = !expanded }, verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text("提醒 · ${rule.title}", style = MaterialTheme.typography.titleMedium)
                                    Text(Instant.ofEpochMilli(rule.at).atZone(ZoneId.systemDefault()).format(clockFormat), style = MaterialTheme.typography.displaySmall)
                                }
                                Icon(Icons.Default.ExpandMore, if (expanded) "收起" else "展开", Modifier.rotate(if (expanded) 180f else 0f))
                            }
                            Switch(rule.enabled, { onToggleReminder(rule, it) }, Modifier.semantics { contentDescription = "${rule.title} 启用" })
                        }
                        if (expanded) {
                            Text(rule.body)
                            Text("接收设备：" + reminderView.devices.filter { it.id in rule.targets }.joinToString("、") { it.name })
                        }
                    }
                }
            }
        }
    }

    if (createAlarm) AlarmEditorDialog(
        initial = null,
        initialHour = initialHour,
        initialMinute = initialMinute,
        errorMessage = saveError,
        isSaving = saving,
        onDismiss = { if (!saving) createAlarm = false },
        onSave = { alarm -> saveForm({ onCreateAlarm(alarm) }) { createAlarm = false } }
    )
    editingPlan?.let { plan -> AlarmEditorDialog(
        initial = plan.alarm,
        errorMessage = saveError,
        isSaving = saving,
        onDismiss = { if (!saving) editingPlan = null },
        onSave = { alarm -> saveForm({ onUpdateAlarm(alarm) }) { editingPlan = null } }
    ) }
    adjustmentForm?.let { (plan, initial) -> AdjustmentDialog(
        plan = plan,
        initial = initial,
        errorMessage = saveError,
        isSaving = saving,
        onPreview = onPreviewAdjustment,
        onDismiss = { if (!saving) adjustmentForm = null },
        onSave = { adjustment -> saveForm({ onSaveAdjustment(adjustment) }) { adjustmentForm = null } }
    ) }
    linkForm?.let { (plan, initial) -> LinkDialog(
        plan = plan,
        scripts = scripts,
        initial = initial,
        errorMessage = saveError,
        isSaving = saving,
        onDismiss = { if (!saving) linkForm = null },
        onSave = { link -> saveForm({ onSaveLink(link) }) { linkForm = null } }
    ) }
    if (haDialog) HaSettingsDialog(
        initial = haSettings,
        errorMessage = saveError,
        isSaving = saving,
        onDismiss = { if (!saving) haDialog = false },
        onSave = { settings -> saveForm({ onSaveHa(settings) }) { haDialog = false } },
        onClear = { onClearHa(); haDialog = false }
    )
    operationError?.let { message ->
        AlertDialog(
            onDismissRequest = onDismissError,
            title = { Text("操作未完成") },
            text = { Text(message) },
            confirmButton = { TextButton(onClick = onDismissError) { Text("知道了") } }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AlarmPlanCard(
    plan: AlarmPlan,
    onEnabled: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onAdjust: () -> Unit,
    onLinks: () -> Unit,
    onEditAdjustment: (DateAdjustment) -> Unit,
    onEditLink: (AlarmLink) -> Unit,
    onDelete: () -> Unit,
    onDeleteAdjustment: (Long) -> Unit,
    onDeleteLink: (Long) -> Unit,
    haConfigured: Boolean
) {
    val alarm = plan.alarm
    val next = plan.nextAt?.let { Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()) }
    var expanded by remember(alarm.id) { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).clickable { expanded = !expanded }) {
                    Text(alarm.name?.takeIf(String::isNotBlank) ?: "闹钟", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    if (next == null) {
                        Text("暂无下一次响铃", style = MaterialTheme.typography.headlineSmall)
                    } else {
                        Text(next.format(clockFormat), style = MaterialTheme.typography.displayMedium)
                        Text(next.format(dateFormat), style = MaterialTheme.typography.bodyMedium)
                    }
                    Text("平时响铃 ${"%02d:%02d".format(alarm.timeMinute / 60, alarm.timeMinute % 60)}", style = MaterialTheme.typography.bodyMedium)
                }
                androidx.compose.material3.IconButton({ expanded = !expanded }) { Icon(Icons.Default.ExpandMore, if (expanded) "收起" else "展开", Modifier.rotate(if (expanded) 180f else 0f)) }
                Switch(
                    checked = alarm.isEnabled,
                    onCheckedChange = onEnabled,
                    modifier = Modifier.semantics { contentDescription = "${alarm.name ?: "闹钟"} 启用" }
                )
            }
            Text(ruleSummary(alarm), style = MaterialTheme.typography.bodyMedium)
            if (!expanded) return@Column
            if (plan.problem != null) Text(plan.problem, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
            Text("同步：${if (haConfigured) syncSummary(plan.syncStatus) else "未配置 HA"}", style = MaterialTheme.typography.bodySmall)
            if (haConfigured && plan.syncStatus.uppercase() != "SYNCED") {
                Text(
                    "本机安排已保存；Home Assistant 可能仍按上次确认的时间执行。",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall
                )
            }
            if (plan.adjustments.isNotEmpty()) {
                HorizontalDivider()
                Text("日期调整", style = MaterialTheme.typography.titleSmall)
                plan.adjustments.forEach { adjustment ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("${adjustment.startDate} — ${adjustment.endDate} · ${adjustmentSummary(adjustment)}", style = MaterialTheme.typography.bodySmall)
                            if (adjustment.mode == AdjustmentMode.PAUSE) {
                                val resumeDate = runCatching { java.time.LocalDate.parse(adjustment.endDate).plusDays(1) }.getOrNull()
                                Text("基础规则在 ${resumeDate ?: adjustment.endDate} 起恢复", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        TextButton(onClick = { onEditAdjustment(adjustment) }) { Text("编辑") }
                        TextButton(onClick = { onDeleteAdjustment(adjustment.id) }) { Text("删除") }
                    }
                }
            }
            if (plan.links.isNotEmpty()) {
                HorizontalDivider()
                Text("关联任务与执行预览", style = MaterialTheme.typography.titleSmall)
                plan.links.forEach { link ->
                    val executeAt = plan.linkNextAt[link.entityId]
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(link.name, style = MaterialTheme.typography.bodyMedium)
                            Text(
                                "${signed(link.offsetMinutes)} 分钟 · " +
                                    (executeAt?.let { Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).format(dateTimeFormat) } ?: "当前没有待执行安排"),
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        TextButton(onClick = { onEditLink(link) }) { Text("编辑") }
                        TextButton(onClick = { onDeleteLink(link.id) }) { Text("删除") }
                    }
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = onEdit) { Text("编辑") }
                TextButton(onClick = onAdjust) { Text("日期调整") }
                TextButton(onClick = onLinks) { Text("关联任务") }
                TextButton(onClick = onDelete) { Text("删除") }
            }
        }
    }
}

private fun ruleSummary(alarm: AlarmData): String = when (alarm.rule) {
    AlarmRule.ONCE -> "一次性 · ${alarm.oneShotDate ?: "日期未设置"}"
    AlarmRule.WEEKLY -> "每周${weekdays.indices.filter { alarm.days[it] }.joinToString("、") { weekdays[it] }}"
    AlarmRule.CHINA_WORKDAY -> "工作日（含补班）"
}

private fun adjustmentSummary(adjustment: DateAdjustment): String = when (adjustment.mode) {
    AdjustmentMode.PAUSE -> "暂停"
    AdjustmentMode.SHIFT -> "偏移 ${signed(adjustment.value)} 分钟"
    AdjustmentMode.TIME -> "指定 ${"%02d:%02d".format(adjustment.value / 60, adjustment.value % 60)}"
}

private fun signed(value: Int) = if (value > 0) "+$value" else value.toString()
private fun syncSummary(status: String): String = when (status.uppercase()) {
    "SYNCED" -> "已确认"
    "FAILED" -> "同步失败"
    "PENDING" -> "等待同步"
    else -> status
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun AlarmEditorDialog(
    initial: AlarmData?,
    initialHour: Int? = null,
    initialMinute: Int? = null,
    errorMessage: String?,
    isSaving: Boolean,
    onDismiss: () -> Unit,
    onSave: (AlarmData) -> Unit
) {
    val defaultTime = remember(initialHour, initialMinute) {
        Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, initialHour ?: get(Calendar.HOUR_OF_DAY))
            set(Calendar.MINUTE, initialMinute ?: get(Calendar.MINUTE))
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            if (timeInMillis <= System.currentTimeMillis()) {
                if (initialHour == null || initialMinute == null) add(Calendar.MINUTE, 1)
                else add(Calendar.DAY_OF_YEAR, 1)
            }
        }
    }
    var title by remember { mutableStateOf(initial?.name.orEmpty()) }
    var hour by remember { mutableStateOf((initial?.time?.get(Calendar.HOUR_OF_DAY) ?: initialHour ?: defaultTime.get(Calendar.HOUR_OF_DAY)).toString().padStart(2, '0')) }
    var minute by remember { mutableStateOf((initial?.time?.get(Calendar.MINUTE) ?: initialMinute ?: defaultTime.get(Calendar.MINUTE)).toString().padStart(2, '0')) }
    val context = LocalContext.current
    val initialSound = remember(initial) {
        initial?.sound ?: if (initial == null) {
            RingtoneManager.getActualDefaultRingtoneUri(context, RingtoneManager.TYPE_ALARM)?.let {
                SoundData("系统闹钟铃声", "ringtone", it.toString())
            }
        } else null
    }
    var sound by remember(initial) { mutableStateOf(initialSound) }
    val soundPicker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) {
            @Suppress("DEPRECATION")
            val uri = result.data?.getParcelableExtra<Uri>(RingtoneManager.EXTRA_RINGTONE_PICKED_URI)
            sound = uri?.let { SoundData(RingtoneManager.getRingtone(context, it)?.getTitle(context) ?: "闹钟铃声", "ringtone", it.toString()) }
        }
    }
    var rule by remember { mutableStateOf(initial?.rule ?: AlarmRule.ONCE) }
    var date by remember(initial) {
        mutableStateOf(
            initial?.oneShotDate
                ?: defaultTime.toInstant().atZone(ZoneId.systemDefault()).toLocalDate().toString()
        )
    }
    val days = remember { mutableStateListOf<Boolean>().also { values -> repeat(7) { values.add(initial?.days?.getOrNull(it) ?: false) } } }
    var enabled by remember { mutableStateOf(initial?.isEnabled ?: true) }
    var vibrate by remember { mutableStateOf(initial?.isVibrate ?: true) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "新建闹钟" else "编辑闹钟") },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 560.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(title, { title = it }, label = { Text("名称") }, singleLine = true)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(hour, { hour = it.filter(Char::isDigit).take(2) }, label = { Text("小时（0–23）") }, modifier = Modifier.weight(1f), singleLine = true)
                    OutlinedTextField(minute, { minute = it.filter(Char::isDigit).take(2) }, label = { Text("分钟（0–59）") }, modifier = Modifier.weight(1f), singleLine = true)
                }
                TimePickerEntry(hour.padStart(2, '0') + minute.padStart(2, '0'), "闹钟时间") { selectedHour, selectedMinute ->
                    hour = selectedHour.toString().padStart(2, '0')
                    minute = selectedMinute.toString().padStart(2, '0')
                }
                Text("重复规则", style = MaterialTheme.typography.titleSmall)
                AlarmRule.entries.forEach { option ->
                    Row(
                        Modifier.fillMaxWidth().selectable(rule == option, role = Role.RadioButton, onClick = { rule = option }),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected = rule == option, onClick = null)
                        Text(when (option) { AlarmRule.ONCE -> "一次性"; AlarmRule.WEEKLY -> "每周"; AlarmRule.CHINA_WORKDAY -> "工作日" })
                    }
                }
                if (rule == AlarmRule.ONCE) {
                    OutlinedTextField(date, { date = it }, label = { Text("日期（YYYY-MM-DD）") }, supportingText = { Text("按设备本地日期解释") }, singleLine = true)
                    DatePickerEntry(date, "日期") { date = it }
                }
                if (rule == AlarmRule.WEEKLY) {
                    Text("重复星期", style = MaterialTheme.typography.titleSmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(0.dp), verticalArrangement = Arrangement.spacedBy(0.dp)) {
                        weekdays.forEachIndexed { index, label ->
                            val dayIndex = index
                            Column(
                                Modifier.toggleable(days[dayIndex], role = Role.Checkbox, onValueChange = { days[dayIndex] = it })
                                    .semantics { contentDescription = "星期$label" },
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Checkbox(
                                    checked = days[dayIndex],
                                    onCheckedChange = null
                                )
                                Text(label, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("铃声：${sound?.name ?: "静音"}", Modifier.weight(1f))
                    OutlinedButton(onClick = { soundPicker.launch(Intent(RingtoneManager.ACTION_RINGTONE_PICKER).putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_ALARM).putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, sound?.let { Uri.parse(it.url) })) }) { Text("选择铃声") }
                }
                Row(
                    Modifier.fillMaxWidth().toggleable(vibrate, role = Role.Checkbox, onValueChange = { vibrate = it }),
                    verticalAlignment = Alignment.CenterVertically
                ) { Checkbox(vibrate, null); Text("振动") }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                errorMessage?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(enabled = !isSaving, onClick = {
                val h = hour.toIntOrNull(); val m = minute.toIntOrNull()
                val parsedDate = runCatching { java.time.LocalDate.parse(date) }.getOrNull()
                if (h == null || h !in 0..23 || m == null || m !in 0..59) error = "请输入有效的本地时间。"
                else if (rule == AlarmRule.ONCE && parsedDate == null) error = "日期格式应为 YYYY-MM-DD。"
                else if (rule == AlarmRule.WEEKLY && days.none { it }) error = "每周规则至少选择一天。"
                else {
                    val time = (initial?.time?.clone() as? Calendar ?: Calendar.getInstance()).apply { set(Calendar.HOUR_OF_DAY, h); set(Calendar.MINUTE, m); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }
                    val alarm = AlarmData(initial?.id ?: 0, title.trim().ifBlank { "闹钟" }, time, enabled, days.toMutableList(), vibrate, sound)
                    alarm.rule = rule
                    alarm.oneShotDate = if (rule == AlarmRule.ONCE) parsedDate.toString() else null
                    onSave(alarm)
                }
            }) { Text(if (isSaving) "保存中…" else "保存") }
        },
        dismissButton = { TextButton(enabled = !isSaving, onClick = onDismiss) { Text("取消") } }
    )
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
private fun AdjustmentDialog(
    plan: AlarmPlan,
    initial: DateAdjustment?,
    errorMessage: String?,
    isSaving: Boolean,
    onPreview: suspend (DateAdjustment) -> AlarmPlan,
    onDismiss: () -> Unit,
    onSave: (DateAdjustment) -> Unit
) {
    val today = remember { java.time.LocalDate.now().toString() }
    var start by remember(initial) { mutableStateOf(initial?.startDate ?: plan.nextBaseDate ?: today) }
    var end by remember(initial) { mutableStateOf(initial?.endDate ?: plan.nextBaseDate ?: today) }
    var mode by remember(initial) { mutableStateOf(initial?.mode ?: AdjustmentMode.PAUSE) }
    var value by remember(initial) {
        mutableStateOf(
            when (initial?.mode) {
                AdjustmentMode.SHIFT -> initial.value.toString()
                AdjustmentMode.TIME -> "%02d%02d".format(initial.value / 60, initial.value % 60)
                else -> "30"
            }
        )
    }
    var error by remember { mutableStateOf<String?>(null) }
    var preview by remember { mutableStateOf<AlarmPlan?>(null) }
    LaunchedEffect(start, end, mode, value) {
        preview = null
        error = null
        val first = runCatching { LocalDate.parse(start) }.getOrNull()
        val last = runCatching { LocalDate.parse(end) }.getOrNull()
        val parsed = adjustmentValue(mode, value)
        if (first != null && last != null && !last.isBefore(first) && parsed != null) {
            try {
                preview = onPreview(DateAdjustment(initial?.id ?: 0L, plan.alarm.id, start, end, mode, parsed))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                error = failure.message ?: "无法计算调整后的安排"
            }
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "新增日期调整 · ${plan.alarm.name ?: "闹钟"}" else "编辑日期调整 · ${plan.alarm.name ?: "闹钟"}") },
        text = {
            Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { start = today; end = today }) { Text("今天单日") }
                    OutlinedButton(
                        enabled = plan.nextBaseDate != null,
                        onClick = { plan.nextBaseDate?.let { start = it; end = it } }
                    ) { Text("仅下一次") }
                }
                OutlinedTextField(start, { if (end == start) end = it; start = it }, label = { Text("开始日期 YYYY-MM-DD") }, singleLine = true)
                DateRangePickerEntry(start, end) { first, last -> start = first; end = last }
                OutlinedTextField(end, { end = it }, label = { Text("结束日期（含当天）") }, singleLine = true)
                Text("调整模式")
                AdjustmentMode.entries.forEach { option ->
                    Row(
                        Modifier.fillMaxWidth().selectable(mode == option, role = Role.RadioButton, onClick = { mode = option }),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(mode == option, null)
                        Text(when (option) { AdjustmentMode.PAUSE -> "暂停"; AdjustmentMode.SHIFT -> "偏移分钟"; AdjustmentMode.TIME -> "指定时间" })
                    }
                }
                if (mode != AdjustmentMode.PAUSE) {
                    OutlinedTextField(
                        value,
                        { input ->
                            value = if (mode == AdjustmentMode.SHIFT) {
                                (if (input.startsWith("-")) "-" else "") + input.filter(Char::isDigit).take(4)
                            } else input.filter(Char::isDigit).take(4)
                        },
                        label = { Text(if (mode == AdjustmentMode.SHIFT) "偏移分钟（可负数）" else "指定时分 HHmm") },
                        singleLine = true
                    )
                    if (mode == AdjustmentMode.TIME) {
                        TimePickerEntry(value.padStart(4, '0'), "调整时间") { hour, minute ->
                            value = "%02d%02d".format(hour, minute)
                        }
                    }
                }
                preview?.let { result ->
                    HorizontalDivider()
                    Text("保存后的安排", style = MaterialTheme.typography.titleSmall)
                    Text(result.nextAt?.let {
                        "响铃：${Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).format(dateTimeFormat)}"
                    } ?: "没有下一次响铃")
                    result.problem?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    result.links.forEach { link ->
                        val time = result.linkNextAt[link.entityId]?.let {
                            Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).format(dateTimeFormat)
                        } ?: "未来 30 天没有执行安排"
                        Text("${link.name}：$time", style = MaterialTheme.typography.bodySmall)
                    }
                    Text(
                        "${LocalDate.parse(end).plusDays(1)} 起按原规则：${ruleSummary(plan.alarm)}，" +
                            "%02d:%02d".format(plan.alarm.timeMinute / 60, plan.alarm.timeMinute % 60),
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                Text("同一闹钟的日期区间不可重叠；冲突时保存将被拒绝。", style = MaterialTheme.typography.bodySmall)
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                errorMessage?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = { TextButton(enabled = !isSaving, onClick = {
            val first = runCatching { java.time.LocalDate.parse(start) }.getOrNull()
            val last = runCatching { java.time.LocalDate.parse(end) }.getOrNull()
            val parsed = adjustmentValue(mode, value)
            if (first == null || last == null || last.isBefore(first)) error = "请检查日期范围。"
            else if (mode != AdjustmentMode.PAUSE && parsed == null) {
                error = when (mode) {
                    AdjustmentMode.TIME -> "指定时间请填写有效 HHmm，例如 0730。"
                    AdjustmentMode.SHIFT -> "偏移分钟必须在 -1439 至 1439 之间。"
                    AdjustmentMode.PAUSE -> null
                }
            }
            else onSave(DateAdjustment(initial?.id ?: 0L, plan.alarm.id, first.toString(), last.toString(), mode, parsed ?: 0))
        }) { Text(if (isSaving) "保存中…" else "保存") } },
        dismissButton = { TextButton(enabled = !isSaving, onClick = onDismiss) { Text("取消") } }
    )
}

private fun adjustmentValue(mode: AdjustmentMode, value: String): Int? {
    val raw = value.toIntOrNull()
    return when (mode) {
        AdjustmentMode.PAUSE -> 0
        AdjustmentMode.SHIFT -> raw?.takeIf { it in -1439..1439 }
        AdjustmentMode.TIME -> if (raw != null && value.length <= 4 &&
            raw / 100 in 0..23 && raw % 100 in 0..59) raw / 100 * 60 + raw % 100 else null
    }
}

@Composable
private fun LinkDialog(
    plan: AlarmPlan,
    scripts: List<HaScript>,
    initial: AlarmLink?,
    errorMessage: String?,
    isSaving: Boolean,
    onDismiss: () -> Unit,
    onSave: (AlarmLink) -> Unit
) {
    var selected by remember(scripts, initial) { mutableStateOf(scripts.firstOrNull { it.entityId == initial?.entityId } ?: scripts.firstOrNull()) }
    var offset by remember(initial) { mutableStateOf(initial?.offsetMinutes?.toString() ?: "0") }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "关联 Home Assistant 任务" else "编辑关联任务") },
        text = {
            Column(Modifier.height(360.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (scripts.isEmpty()) Text("尚未读取到允许列表脚本，请先配置 HA 并刷新脚本列表。")
                scripts.forEach { script ->
                    Row(
                        Modifier.fillMaxWidth().selectable(selected == script, role = Role.RadioButton, onClick = { selected = script }),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected == script, null)
                        Column { Text(script.name); Text(script.entityId, style = MaterialTheme.typography.bodySmall) }
                    }
                }
                OutlinedTextField(offset, { offset = it.filter { c -> c.isDigit() || c == '-' }.take(5) }, label = { Text("相对响铃时间偏移（分钟）") }, supportingText = { Text("负数提前执行，正数延后执行；可跨午夜") }, singleLine = true)
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                errorMessage?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = { TextButton(enabled = !isSaving, onClick = {
            val minutes = offset.toIntOrNull()
            if (selected == null) error = "请选择允许列表中的脚本。"
            else if (minutes == null || minutes !in -1439..1439) error = "请输入 -1439 到 1439 分钟。"
            else onSave(AlarmLink(initial?.id ?: 0L, plan.alarm.id, selected!!.entityId, selected!!.name, minutes))
        }) { Text(if (isSaving) "保存中…" else if (initial == null) "添加关联" else "保存修改") } },
        dismissButton = { TextButton(enabled = !isSaving, onClick = onDismiss) { Text("取消") } }
    )
}

@Composable
private fun HaSettingsDialog(
    initial: HaSettings?,
    errorMessage: String?,
    isSaving: Boolean,
    onDismiss: () -> Unit,
    onSave: (HaSettings) -> Unit,
    onClear: () -> Unit
) {
    var baseUrl by remember(initial) { mutableStateOf(initial?.baseUrl.orEmpty()) }
    var token by remember(initial) { mutableStateOf(initial?.token.orEmpty()) }
    var revealToken by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Home Assistant 连接") },
        text = {
            Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("使用本地地址和长期访问令牌。凭证由 Android 安全存储保护，不会写入闹钟数据库。")
                if (initial != null) {
                    Text("断开连接仅删除本机凭证，不会撤销 HA 已同步的安排。需要停止联动时，请先删除关联任务并完成同步。", style = MaterialTheme.typography.bodySmall)
                }
                OutlinedTextField(
                    baseUrl, { baseUrl = it }, label = { Text("HA 地址") },
                    placeholder = { Text("http://homeassistant.local:8123") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false)
                )
                if (baseUrl.trimStart().startsWith("http://", ignoreCase = true)) {
                    Text(
                        "HTTP 会明文传输访问令牌，请仅用于可信局域网，建议使用 HTTPS。",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
                OutlinedTextField(
                    value = token,
                    onValueChange = { token = it },
                    label = { Text("长期访问令牌") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                    visualTransformation = if (revealToken) androidx.compose.ui.text.input.VisualTransformation.None else androidx.compose.ui.text.input.PasswordVisualTransformation(),
                    trailingIcon = { TextButton(onClick = { revealToken = !revealToken }) { Text(if (revealToken) "隐藏" else "显示") } },
                    singleLine = true
                )
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                errorMessage?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(enabled = !isSaving, onClick = {
                val url = baseUrl.trim().trimEnd('/')
                if (!(url.startsWith("https://", ignoreCase = true) || url.startsWith("http://", ignoreCase = true))) error = "地址必须以 http:// 或 https:// 开始。"
                else if (token.isBlank()) error = "请输入 Home Assistant 长期访问令牌。"
                else onSave(HaSettings(url, token.trim()))
            }) { Text(if (isSaving) "保存中…" else "保存并连接") }
        },
        dismissButton = {
            Row {
                if (initial != null) TextButton(enabled = !isSaving, onClick = onClear) { Text("断开连接") }
                TextButton(enabled = !isSaving, onClick = onDismiss) { Text("取消") }
            }
        }
    )
}

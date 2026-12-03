package com.meenbeese.chronos.ui.screens
import android.media.RingtoneManager
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import chronos.reminders.ui.AgendaEntry
import chronos.reminders.ui.AgendaKind
import chronos.reminders.ui.EditorDrawer
import chronos.reminders.ui.EditorForm
import chronos.reminders.ui.ReminderRuleEditor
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
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePickerLayoutType
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.key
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
    OutlinedButton(onClick = { open = true }) { Text("$label：${LocalDate.parse(value).format(shortDateFormat)}") }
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
        ) { DatePicker(state = state, showModeToggle = false) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DateRangePickerEntry(start: String, end: String, onRangeSelected: (String, String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    OutlinedButton(onClick = { open = true }) {
        Text("${LocalDate.parse(start).format(shortDateFormat)} – ${LocalDate.parse(end).format(shortDateFormat)}")
    }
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
            DateRangePicker(state = state, modifier = Modifier.heightIn(max = 480.dp), showModeToggle = false)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TimePickerEntry(value: java.time.LocalTime, label: String, onTimeSelected: (java.time.LocalTime) -> Unit) {
    var open by remember { mutableStateOf(false) }
    if (open) {
        val state = rememberTimePickerState(value.hour, value.minute, is24Hour = true)
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text("选择$label") },
            text = {
                TimePicker(state = state, layoutType = TimePickerLayoutType.Vertical)
            },
            confirmButton = {
                TextButton(onClick = {
                    onTimeSelected(java.time.LocalTime.of(state.hour, state.minute))
                    open = false
                }) { Text("确定") }
            },
            dismissButton = { TextButton(onClick = { open = false }) { Text("取消") } }
        )
    } else {
        OutlinedButton(onClick = { open = true }) { Text("$label：${value.format(clockFormat)}") }
    }
}

private fun LocalDate.toEpochMillis(): Long = atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
private val weekdays = listOf("日", "一", "二", "三", "四", "五", "六")
private val shortDateFormat = DateTimeFormatter.ofPattern("yyyy年M月d日", java.util.Locale.CHINA)
private val dateTimeFormat = DateTimeFormatter.ofPattern("yyyy年M月d日 EEEE HH:mm", java.util.Locale.CHINA)
private val dateFormat = DateTimeFormatter.ofPattern("yyyy年M月d日 EEEE", java.util.Locale.CHINA)
private val clockFormat = DateTimeFormatter.ofPattern("HH:mm")

private sealed interface HubEditor {
    data class Alarm(val id: Int?, val initial: AlarmPlan? = null) : HubEditor
    data class Notification(val rule: Rule, val view: ClientView) : HubEditor
}

private sealed interface AlarmSection {
    data class Adjustment(val initial: DateAdjustment?) : AlarmSection
    data class Link(val initial: AlarmLink?) : AlarmSection
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun <T> EditChoices(values: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        values.forEachIndexed { index, value ->
            SegmentedButton(
                selected = selected == value,
                onClick = { onSelect(value) },
                shape = SegmentedButtonDefaults.itemShape(index, values.size),
                label = { Text(label(value)) }
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun AlarmHubScreen(
    plans: List<AlarmPlan>,
    reminderView: ClientView,
    onToggleReminder: (Rule, Boolean) -> Unit,
    onSaveReminder: suspend (ClientView, String, Rule?) -> Unit,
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
    var editor by remember { mutableStateOf<HubEditor?>(if (startWithEditor) HubEditor.Alarm(null) else null) }
    var drawerOpen by remember { mutableStateOf(startWithEditor) }
    var editorSession by remember { mutableStateOf(0) }
    var section by remember { mutableStateOf<AlarmSection?>(null) }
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
    fun openEditor(value: HubEditor) {
        if (saving) return
        if (!drawerOpen || editor != value) editorSession++
        saveError = null
        section = null
        editor = value
        drawerOpen = true
    }

    fun dismissDrawer() {
        if (!saving) drawerOpen = false
    }

    fun openSection(value: AlarmSection?) {
        if (saving) return
        saveError = null
        section = value
    }

    fun closeEditor() {
        if (section != null) openSection(null) else dismissDrawer()
    }
    var haDialog by remember { mutableStateOf(false) }
    var showHaControls by remember { mutableStateOf(false) }
    LaunchedEffect(startWithEditor, initialHour, initialMinute) {
        if (startWithEditor) openEditor(HubEditor.Alarm(null))
    }

    EditorDrawer(open = drawerOpen, canClose = !saving, onClose = ::dismissDrawer,
        onClosed = { if (!drawerOpen) { editor = null; section = null; saveError = null } }, editor = {
        when (val selection = editor) {
            is HubEditor.Alarm -> key(editorSession) {
                val plan = plans.firstOrNull { it.alarm.id == selection.id } ?: selection.initial
                if (selection.id == null || plan != null) {
                    val page = section
                    AlarmEditor(
                        initial = plan?.alarm,
                        initialHour = initialHour,
                        initialMinute = initialMinute,
                        errorMessage = saveError,
                        isSaving = saving,
                        onDismiss = ::closeEditor,
                        onSave = { alarm -> saveForm(
                            { if (selection.id == null) onCreateAlarm(alarm) else onUpdateAlarm(alarm) }
                        ) { drawerOpen = false } },
                        shortcuts = if (plan == null) null else ({
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = { openSection(AlarmSection.Adjustment(null)) }) { Text("日期调整") }
                                OutlinedButton(onClick = { openSection(AlarmSection.Link(null)) }) { Text("关联任务") }
                            }
                        }),
                        details = if (plan == null) null else ({
                            AlarmDetails(plan = plan, haConfigured = haConfigured,
                                onEditAdjustment = { openSection(AlarmSection.Adjustment(it)) },
                                onEditLink = { openSection(AlarmSection.Link(it)) },
                                onDelete = { dismissDrawer(); onDeleteAlarm(plan.alarm.id) },
                                onDeleteAdjustment = onDeleteAdjustment, onDeleteLink = onDeleteLink)
                        }),
                        subpage = if (page == null || plan == null) null else ({
                            key(page) {
                                when (page) {
                                    is AlarmSection.Adjustment -> AdjustmentEditor(plan, page.initial, saveError, saving,
                                        onPreviewAdjustment, ::closeEditor) { adjustment ->
                                        saveForm({ onSaveAdjustment(adjustment) }) { section = null }
                                    }
                                    is AlarmSection.Link -> LinkEditor(plan, scripts, page.initial, saveError, saving, ::closeEditor) { link ->
                                        saveForm({ onSaveLink(link) }) { section = null }
                                    }
                                }
                            }
                        })
                    )
                }
            }
            is HubEditor.Notification -> key(editorSession) {
                var confirmDelete by remember { mutableStateOf(false) }
                ReminderRuleEditor(
                    initial = selection.rule,
                    deviceId = selection.view.device.id,
                    devices = reminderView.devices,
                    busy = saving,
                    errorMessage = saveError,
                    onDismiss = ::closeEditor,
                    onSave = { rule -> saveForm({ onSaveReminder(selection.view, selection.rule.id, rule) }) { drawerOpen = false } },
                    onDelete = { confirmDelete = true }
                )
                if (confirmDelete) AlertDialog(
                    onDismissRequest = { confirmDelete = false },
                    title = { Text("删除提醒规则？") },
                    text = { Text(selection.rule.title) },
                    confirmButton = { TextButton(onClick = {
                        confirmDelete = false
                        saveForm({ onSaveReminder(selection.view, selection.rule.id, null) }) { drawerOpen = false }
                    }) { Text("删除") } },
                    dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("取消") } }
                )
            }
            null -> Unit
        }
    }) {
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
                Button(onClick = { openEditor(HubEditor.Alarm(null)) }, enabled = !saving) { Text("新建闹钟") }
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
                        plan = plan,
                        onEnabled = { onEnabled(plan.alarm.id, it) },
                        onEdit = { openEditor(HubEditor.Alarm(plan.alarm.id, plan)) },
                        interactive = !saving
                    )
                }
                items(reminderView.rules.size, key = { "notice/${reminderView.rules[it].id}" }) { index ->
                    val rule = reminderView.rules[index]
                    AgendaEntry(AgendaKind.Notification, rule.title,
                        Instant.ofEpochMilli(rule.at).atZone(ZoneId.systemDefault()).format(clockFormat),
                        "通知", rule.enabled, { openEditor(HubEditor.Notification(rule, reminderView)) },
                        { onToggleReminder(rule, it) }, interactive = !saving)
                }
            }
        }

    }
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

@Composable
private fun AlarmPlanCard(
    plan: AlarmPlan,
    onEnabled: (Boolean) -> Unit,
    onEdit: () -> Unit,
    interactive: Boolean
) {
    val alarm = plan.alarm
    val next = plan.nextAt?.let { Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()) }
    val baseTime = "%02d:%02d".format(alarm.timeMinute / 60, alarm.timeMinute % 60)
    val baseDate = plan.nextBaseDate
    val adjusted = baseDate != null && plan.adjustments.any { baseDate in it.startDate..it.endDate && it.mode != AdjustmentMode.PAUSE }
    val subtitle = when {
        next != null -> "${ruleSummary(alarm)} · ${next.format(dateFormat)}"
        !alarm.isEnabled -> "${ruleSummary(alarm)} · 已关闭"
        else -> "${ruleSummary(alarm)} · 暂无下一次响铃"
    }
    AgendaEntry(AgendaKind.Alarm, alarm.name?.takeIf(String::isNotBlank) ?: "闹钟",
        next?.format(clockFormat) ?: baseTime, subtitle, alarm.isEnabled, onEdit, onEnabled,
        originalTime = baseTime.takeIf { adjusted }, interactive = interactive)
}

@Composable
private fun AlarmDetails(
    plan: AlarmPlan,
    haConfigured: Boolean,
    onEditAdjustment: (DateAdjustment) -> Unit,
    onEditLink: (AlarmLink) -> Unit,
    onDelete: () -> Unit,
    onDeleteAdjustment: (Long) -> Unit,
    onDeleteLink: (Long) -> Unit
) {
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
    TextButton(onClick = onDelete) { Text("删除闹钟") }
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
private fun AlarmEditor(
    initial: AlarmData?,
    initialHour: Int? = null,
    initialMinute: Int? = null,
    errorMessage: String?,
    isSaving: Boolean,
    onDismiss: () -> Unit,
    onSave: (AlarmData) -> Unit,
    shortcuts: (@Composable () -> Unit)?,
    details: (@Composable () -> Unit)?,
    subpage: (@Composable () -> Unit)?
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
    val clock = rememberTimePickerState(
        initialHour = initial?.time?.get(Calendar.HOUR_OF_DAY) ?: defaultTime.get(Calendar.HOUR_OF_DAY),
        initialMinute = initial?.time?.get(Calendar.MINUTE) ?: defaultTime.get(Calendar.MINUTE),
        is24Hour = true
    )
    val context = LocalContext.current
    val initialSound = remember {
        initial?.sound ?: if (initial == null) {
            RingtoneManager.getActualDefaultRingtoneUri(context, RingtoneManager.TYPE_ALARM)?.let {
                SoundData("系统闹钟铃声", "ringtone", it.toString())
            }
        } else null
    }
    var sound by remember { mutableStateOf(initialSound) }
    val soundPicker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) {
            @Suppress("DEPRECATION")
            val uri = result.data?.getParcelableExtra<Uri>(RingtoneManager.EXTRA_RINGTONE_PICKED_URI)
            sound = uri?.let { SoundData(RingtoneManager.getRingtone(context, it)?.getTitle(context) ?: "闹钟铃声", "ringtone", it.toString()) }
        }
    }
    var rule by remember { mutableStateOf(initial?.rule ?: AlarmRule.ONCE) }
    var date by remember {
        mutableStateOf(
            initial?.oneShotDate
                ?: defaultTime.toInstant().atZone(ZoneId.systemDefault()).toLocalDate().toString()
        )
    }
    val days = remember { mutableStateListOf<Boolean>().also { values -> repeat(7) { values.add(initial?.days?.getOrNull(it) ?: false) } } }
    var vibrate by remember { mutableStateOf(initial?.isVibrate ?: true) }
    var error by remember { mutableStateOf<String?>(null) }
    if (subpage != null) {
        subpage()
        return
    }
    EditorForm(
        title = if (initial == null) "新建闹钟" else "编辑闹钟",
        busy = isSaving,
        error = error ?: errorMessage,
        onDismiss = onDismiss,
        onSave = {
            if (rule == AlarmRule.WEEKLY && days.none { it }) {
                error = "每周规则至少选择一天。"
            } else {
                error = null
                val time = Calendar.getInstance().apply {
                    set(Calendar.HOUR_OF_DAY, clock.hour)
                    set(Calendar.MINUTE, clock.minute)
                    set(Calendar.SECOND, 0)
                    set(Calendar.MILLISECOND, 0)
                }
                val alarm = AlarmData(initial?.id ?: 0, title.trim().ifBlank { "闹钟" }, time, initial?.isEnabled ?: true,
                    days.toMutableList(), vibrate, sound)
                alarm.rule = rule
                alarm.oneShotDate = date.takeIf { rule == AlarmRule.ONCE }
                onSave(alarm)
            }
        }
    ) {
        shortcuts?.invoke()
        OutlinedTextField(title, { title = it }, label = { Text("名称") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Text("闹钟时间", style = MaterialTheme.typography.titleSmall)
        TimePicker(clock, modifier = Modifier.align(Alignment.CenterHorizontally), layoutType = TimePickerLayoutType.Vertical)
        Text("重复规则", style = MaterialTheme.typography.titleSmall)
        EditChoices(AlarmRule.entries, rule, {
            when (it) { AlarmRule.ONCE -> "一次性"; AlarmRule.WEEKLY -> "每周"; AlarmRule.CHINA_WORKDAY -> "工作日" }
        }) { rule = it; error = null }
        if (rule == AlarmRule.ONCE) DatePickerEntry(date, "日期") { date = it }
        if (rule == AlarmRule.WEEKLY) {
            Text("重复星期", style = MaterialTheme.typography.titleSmall)
            FlowRow {
                weekdays.forEachIndexed { index, label ->
                    Column(
                        Modifier.toggleable(days[index], role = Role.Checkbox, onValueChange = { days[index] = it; error = null })
                            .semantics { contentDescription = "星期$label" },
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Checkbox(checked = days[index], onCheckedChange = null, modifier = Modifier.padding(horizontal = 8.dp))
                        Text(label, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
        OutlinedButton(modifier = Modifier.fillMaxWidth(), onClick = {
            soundPicker.launch(Intent(RingtoneManager.ACTION_RINGTONE_PICKER)
                .putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_ALARM)
                .putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, sound?.let { Uri.parse(it.url) }))
        }) { Text("铃声：${sound?.name ?: "无铃声"}", Modifier.weight(1f)); Text("修改") }
        if (sound != null) TextButton(onClick = { sound = null }) { Text("设为无铃声") }
        Row(
            Modifier.fillMaxWidth().toggleable(vibrate, role = Role.Checkbox, onValueChange = { vibrate = it }),
            verticalAlignment = Alignment.CenterVertically
        ) { Checkbox(vibrate, null); Text("振动") }
        details?.invoke()
    }
}

private enum class ShiftDirection(val label: String, val sign: Int) { Earlier("提前", -1), Later("推迟", 1) }

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun AdjustmentEditor(
    plan: AlarmPlan,
    initial: DateAdjustment?,
    errorMessage: String?,
    isSaving: Boolean,
    onPreview: suspend (DateAdjustment) -> AlarmPlan,
    onDismiss: () -> Unit,
    onSave: (DateAdjustment) -> Unit
) {
    val today = remember { LocalDate.now().toString() }
    val normalMinutes = plan.alarm.timeMinute
    val normal = java.time.LocalTime.of(normalMinutes / 60, normalMinutes % 60)
    var start by remember { mutableStateOf(initial?.startDate ?: plan.nextBaseDate ?: today) }
    var end by remember { mutableStateOf(initial?.endDate ?: plan.nextBaseDate ?: today) }
    var mode by remember { mutableStateOf(initial?.mode ?: AdjustmentMode.PAUSE) }
    val initialShift = initial?.takeIf { it.mode == AdjustmentMode.SHIFT }?.value ?: 10
    var direction by remember { mutableStateOf(if (initialShift < 0) ShiftDirection.Earlier else ShiftDirection.Later) }
    var amount by remember { mutableStateOf(kotlin.math.abs(initialShift).toString()) }
    var replacement by remember {
        val minutes = initial?.takeIf { it.mode == AdjustmentMode.TIME }?.value ?: normalMinutes
        mutableStateOf(java.time.LocalTime.of(minutes / 60, minutes % 60))
    }
    val value = when (mode) {
        AdjustmentMode.PAUSE -> 0
        AdjustmentMode.SHIFT -> amount.toIntOrNull()?.takeIf { it in 0..1439 }?.times(direction.sign)
        AdjustmentMode.TIME -> replacement.hour * 60 + replacement.minute
    }
    val draft = value?.let { DateAdjustment(initial?.id ?: 0L, plan.alarm.id, start, end, mode, it) }
    var error by remember { mutableStateOf<String?>(null) }
    var preview by remember { mutableStateOf<AlarmPlan?>(null) }
    LaunchedEffect(draft) {
        preview = null
        error = null
        if (draft != null) {
            try {
                preview = onPreview(draft)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                error = failure.message ?: "无法计算调整后的安排"
            }
        }
    }
    EditorForm(
        title = "日期调整 · ${plan.alarm.name ?: "闹钟"}",
        busy = isSaving, error = error ?: errorMessage, onDismiss = onDismiss, dismissLabel = "返回闹钟",
        onSave = { if (draft == null) error = "请输入 0–1439 分钟。" else onSave(draft) }
    ) {
        Text("生效日期（含首尾）", style = MaterialTheme.typography.titleSmall)
        DateRangePickerEntry(start, end) { first, last -> start = first; end = last }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = { start = today; end = today }) { Text("仅今天") }
            plan.nextBaseDate?.let { date ->
                TextButton(onClick = { start = date; end = date }) { Text("仅下一次") }
            }
        }
        EditChoices(AdjustmentMode.entries, mode, {
            when (it) { AdjustmentMode.PAUSE -> "暂停"; AdjustmentMode.SHIFT -> "提前／推迟"; AdjustmentMode.TIME -> "指定时间" }
        }) { mode = it }
        when (mode) {
            AdjustmentMode.PAUSE -> Unit
            AdjustmentMode.SHIFT -> {
                EditChoices(ShiftDirection.entries, direction, { it.label }) { direction = it }
                OutlinedTextField(amount, { amount = it.filter(Char::isDigit).take(4) }, label = { Text("分钟") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true)
            }
            AdjustmentMode.TIME -> TimePickerEntry(replacement, "调整时间") { replacement = it }
        }
        HorizontalDivider()
        Text("区间内原本会响的日子", style = MaterialTheme.typography.titleSmall)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                Text("平时", style = MaterialTheme.typography.labelMedium)
                Text(normal.format(clockFormat), style = MaterialTheme.typography.headlineSmall)
                Text(ruleSummary(plan.alarm), style = MaterialTheme.typography.bodySmall)
            }
            Column(Modifier.weight(1f)) {
                Text("调整后", style = MaterialTheme.typography.labelMedium)
                val changed = when (mode) {
                    AdjustmentMode.PAUSE -> "暂停响铃"
                    AdjustmentMode.TIME -> replacement.format(clockFormat)
                    AdjustmentMode.SHIFT -> value?.let { offset ->
                        val total = normalMinutes + offset
                        val adjacent = when { total < 0 -> "前一天 "; total >= 1440 -> "次日 "; else -> "" }
                        adjacent + normal.plusMinutes(offset.toLong()).format(clockFormat)
                    } ?: "—"
                }
                Text(changed, style = MaterialTheme.typography.headlineSmall)
            }
        }
        Text("${LocalDate.parse(end).plusDays(1).format(shortDateFormat)} 起恢复平时规则", style = MaterialTheme.typography.bodySmall)
        preview?.let { result ->
            Text("下一次响铃：" + (result.nextAt?.let { Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).format(dateTimeFormat) } ?: "没有安排"))
            result.problem?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            result.links.forEach { link ->
                val time = result.linkNextAt[link.entityId]?.let {
                    Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).format(dateTimeFormat)
                } ?: "未来 30 天没有执行安排"
                Text("${link.name}：$time", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun LinkEditor(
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
    EditorForm(
        title = if (initial == null) "关联 Home Assistant 任务" else "编辑关联任务",
        busy = isSaving, error = error ?: errorMessage, onDismiss = onDismiss, dismissLabel = "返回闹钟",
        saveLabel = if (initial == null) "添加关联" else "保存修改",
        onSave = {
            val script = selected
            val minutes = offset.toIntOrNull()
            if (script == null) error = "请选择允许列表中的脚本。"
            else if (minutes == null || minutes !in -1439..1439) error = "请输入 -1439 到 1439 分钟。"
            else {
                error = null
                onSave(AlarmLink(initial?.id ?: 0L, plan.alarm.id, script.entityId, script.name, minutes))
            }
        }
    ) {
        if (scripts.isEmpty()) Text("尚未读取到允许列表脚本，请先配置 HA 并刷新脚本列表。")
        scripts.forEach { script ->
            Row(
                Modifier.fillMaxWidth().selectable(selected == script, role = Role.RadioButton, onClick = { selected = script }),
                verticalAlignment = Alignment.CenterVertically
            ) {
                RadioButton(selected == script, null)
                Text(script.name, style = MaterialTheme.typography.bodyLarge)
            }
        }
        OutlinedTextField(offset, { offset = (if (it.startsWith("-")) "-" else "") + it.filter(Char::isDigit).take(4) },
            label = { Text("相对响铃时间偏移（分钟）") }, supportingText = { Text("负数提前执行，正数延后执行；可跨午夜") },
            singleLine = true)
    }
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

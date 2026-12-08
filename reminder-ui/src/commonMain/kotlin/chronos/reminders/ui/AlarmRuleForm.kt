package chronos.reminders.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import chronos.reminders.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlin.math.abs
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

@OptIn(ExperimentalMaterial3Api::class, ExperimentalTime::class)
@Composable
internal fun AlarmRuleForm(
    original: AlarmRuleData, new: Boolean, view: AlarmView, record: AlarmRecord?, localDraft: AlarmDraft?, busy: Boolean,
    error: String?, preview: suspend (AlarmRuleData) -> AlarmPreview,
    pickLocalSound: ((AlarmSound?, (AlarmSound?) -> Unit) -> Unit)?,
    onSubpage: ((() -> Unit)?) -> Unit,
    onSaveLatest: ((AlarmRuleData) -> Unit)?,
    onSave: (AlarmRuleData) -> Unit, onDismiss: () -> Unit, onDelete: (() -> Unit)?, onResolve: (Boolean) -> Unit
) {
    var value by remember { mutableStateOf(original) }
    var validation by remember { mutableStateOf<String?>(null) }
    var planned by remember { mutableStateOf<AlarmPreview?>(null) }
    var adjustmentIndex by remember { mutableStateOf<Int?>(null) }
    var actionIndex by remember { mutableStateOf<Int?>(null) }
    var chooser by remember { mutableStateOf<AlarmOption?>(null) }
    val zone = TimeZone.currentSystemDefault()
    val local = localMinute(Clock.System.now().toEpochMilliseconds(), zone)
    val today = local.date
    val needsNewDate = value.repeat == AlarmRepeat.ONCE && (value.date == null || value.minute != original.minute)
    fun prepared() = value.copy(
        date = if (needsNewDate) nextSingleAlarmDate(value.minute, Clock.System.now().toEpochMilliseconds(), zone) else value.date,
        adjustments = if (value.repeat == AlarmRepeat.WEEKLY) value.adjustments else value.adjustments.filterNot { it.mode.isCalendarException }
    )
    val draft = prepared()
    val executor = view.devices.firstOrNull { it.id == value.executor }
    val options = executor?.sounds.orEmpty()
    val subpage = adjustmentIndex != null || actionIndex != null
    DisposableEffect(subpage) {
        onSubpage(if (subpage) ({ adjustmentIndex = null; actionIndex = null }) else null)
        onDispose { onSubpage(null) }
    }
    LaunchedEffect(draft.minute, draft.repeat, draft.date, draft.days, draft.enabled, draft.adjustments) {
        while (true) {
            val prediction = try { preview(draft) } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { AlarmPreview(null, problem = failure.message) }
            planned = prediction
            val at = prediction.nextAt ?: break
            val remaining = at - Clock.System.now().toEpochMilliseconds()
            if (remaining <= 0) break
            delay(remaining)
        }
    }
    if (localDraft?.conflict == true) {
        EditorForm("处理编辑冲突", busy, onDismiss, { onResolve(true) }, "保留本机已应用版", error = error) {
            Text("本机与后端各有一份改动。处理前本机继续按已经应用的安排响铃。")
            Text("本机：${alarmTime(localDraft.rule.minute)}")
            record?.let { Text("后端：${alarmTime(it.rule.minute)} · ${it.rule.title}") }
            OutlinedButton(onClick = { onResolve(false) }, enabled = !busy) { Text("使用后端版本") }
        }
        return
    }
    adjustmentIndex?.let { index ->
        key(index) {
            AdjustmentForm(value.adjustments.getOrNull(index), draft, planned?.baseDate?.let(LocalDate::parse) ?: today,
                onBack = { adjustmentIndex = null }, onSave = { change ->
                    val changed = value.adjustments.toMutableList().apply { if (index < size) set(index, change) else add(change) }
                    value = value.copy(adjustments = changed); adjustmentIndex = null
                }, onDelete = if (index < value.adjustments.size) ({ value = value.copy(adjustments = value.adjustments.filterIndexed { ix, _ -> ix != index }); adjustmentIndex = null }) else null)
        }
        return
    }
    actionIndex?.let { index ->
        key(index) {
            HomeLinkForm(value.actions.getOrNull(index), view.actions, value.actions.filterIndexed { ix, _ -> ix != index }.map { it.action.id }.toSet(),
                onBack = { actionIndex = null }, onSave = { link ->
                    value = value.copy(actions = value.actions.toMutableList().apply { if (index < size) set(index, link) else add(link) }); actionIndex = null
                }, onDelete = if (index < value.actions.size) ({ value = value.copy(actions = value.actions.filterIndexed { ix, _ -> ix != index }); actionIndex = null }) else null)
        }
        return
    }
    fun saveWith(save: (AlarmRuleData) -> Unit) {
        val invalid = when {
            value.title.isBlank() -> "请输入名称"
            executor == null -> "请选择唯一执行设备"
            value.repeat == AlarmRepeat.WEEKLY && value.days.isEmpty() -> "每周至少选择一天"
            value.sound != null && options.none { it.id == value.sound?.id } -> "请为执行设备选择可用铃声"
            draft.adjustments.size > 366 -> "日期调整超过 366 项，请移除不用的例外"
            else -> null
        }
        validation = invalid
        if (invalid == null) save(prepared().copy(title = value.title.trim()))
    }
    EditorForm(if (new) "新建闹钟" else "编辑闹钟", busy, onDismiss, { saveWith(onSave) }, error = validation ?: error) {
        FormSchedulePreview("闹钟", next = { planned?.nextAt }, problem = planned?.problem)
        if (record != null || localDraft != null) {
            Text(alarmStatus(record, localDraft, view.localDevice == null || view.records.isNotEmpty()), style = MaterialTheme.typography.titleSmall)
            record?.nextAt?.let { Text("最后确认：${localDateTime(it)}") }
            if (value.actions.isNotEmpty()) Text(when {
                record?.houseError != null -> requireNotNull(record.houseError)
                !view.homeEnabled -> "家居后端未启用"
                record?.houseVersion == record?.revision && record != null -> "家居安排已更新"
                else -> "等待设备应用后更新家居安排"
            })
        }
        if (error != null && onSaveLatest != null) TextButton(enabled = !busy, onClick = { saveWith(onSaveLatest) }) {
            Text("明确保存为新版本")
        }
        FormSection("响铃时间") {
            CompactTimeRow(value.minute, { value = value.copy(minute = it) }, !busy)
            HorizontalDivider()
            Text("重复规则", style = MaterialTheme.typography.titleSmall)
            AlarmRepeatButtons(value.repeat, !busy) { repeat ->
                if (repeat != value.repeat) value = value.copy(repeat = repeat, date = null)
            }
        }
        if (value.repeat == AlarmRepeat.WEEKLY) {
            AlarmRepeatCalendar(value.days, value.adjustments, today, value.minute, local.hour * 60 + local.minute, !busy,
                onDays = { value = value.copy(days = it) },
                onAdjustments = { value = value.copy(adjustments = it) })
        }
        FormSection("基本信息") {
            OutlinedTextField(value.title, { value = value.copy(title = it) }, label = { Text("名称") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            HorizontalDivider()
            FormChoiceRow("执行设备", executor?.name ?: "请选择", !busy && view.devices.isNotEmpty()) { chooser = AlarmOption.Device }
        }
        FormSection("铃声和振动") {
            FormChoiceRow("铃声", value.sound?.name ?: "无铃声", !busy && executor != null) {
                if (pickLocalSound != null && executor?.id == view.localDevice?.id) {
                    pickLocalSound(value.sound) { value = value.copy(sound = it) }
                } else chooser = AlarmOption.Sound
            }
            HorizontalDivider()
            FormChoiceRow("振动", if (value.vibrate) "开启" else "关闭", !busy) { chooser = AlarmOption.Vibration }
        }
        if (!new) {
            FormSection("闹钟状态") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(value.enabled, { enabled ->
                        value = value.copy(enabled = enabled, date = if (enabled && value.repeat == AlarmRepeat.ONCE) null else value.date)
                    }, enabled = !busy)
                    Text("启用闹钟")
                }
            }
            FormSection("日期调整") {
                value.adjustments.forEachIndexed { index, item ->
                    if (item.mode.isCalendarException) return@forEachIndexed
                    FormChoiceRow("${item.start} 至 ${item.end}", adjustmentLabel(item), !busy) { adjustmentIndex = index }
                    HorizontalDivider()
                }
                OutlinedButton(onClick = { adjustmentIndex = value.adjustments.size }, enabled = !busy) { Text("添加日期调整") }
            }
        }
        FormSection("关联任务") {
            value.actions.forEachIndexed { index, item ->
                FormChoiceRow(item.action.name, offsetLabel(item.offset), !busy) { actionIndex = index }
                HorizontalDivider()
            }
            OutlinedButton(onClick = { actionIndex = value.actions.size }, enabled = !busy && view.actions.isNotEmpty()) { Text("添加关联任务") }
        }
        if (onDelete != null) TextButton(onClick = onDelete, enabled = !busy) { Text("删除闹钟") }
    }
    when (chooser) {
        AlarmOption.Device -> FormChoiceDialog("选择执行设备", view.devices, executor, { it?.name.orEmpty() }, { chooser = null }) { target ->
            if (target != null && target.id != value.executor) {
                val sound = value.sound?.let { selected -> target.sounds.firstOrNull { it.id == selected.id } ?: selected }
                value = value.copy(executor = target.id, sound = sound)
            }
            chooser = null
        }
        AlarmOption.Sound -> FormChoiceDialog("选择铃声", listOf(null) + options, value.sound, { it?.name ?: "无铃声" }, { chooser = null }) {
            value = value.copy(sound = it); chooser = null
        }
        AlarmOption.Vibration -> FormChoiceDialog("振动", listOf(true, false), value.vibrate, { if (it) "开启振动" else "关闭振动" }, { chooser = null }) {
            value = value.copy(vibrate = it); chooser = null
        }
        null -> Unit
    }
}

private enum class AlarmOption { Device, Sound, Vibration }
private val alarmRepeats = listOf(AlarmRepeat.ONCE to "响一次", AlarmRepeat.CHINA_WORKDAY to "工作日", AlarmRepeat.WEEKLY to "自定义")
private val weekdays = listOf("日", "一", "二", "三", "四", "五", "六")

@Composable private fun AlarmRepeatButtons(repeat: AlarmRepeat, enabled: Boolean, select: (AlarmRepeat) -> Unit) {
    Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for ((option, label) in alarmRepeats) {
            val checked = option == repeat
            val modifier = Modifier.weight(1f).semantics { selected = checked }
            val padding = PaddingValues(horizontal = 4.dp, vertical = 6.dp)
            if (checked) Button({ select(option) }, modifier, enabled = enabled, contentPadding = padding) {
                Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
            } else OutlinedButton({ select(option) }, modifier, enabled = enabled, contentPadding = padding) {
                Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable internal fun WeekdayButtons(days: Set<Int>, enabled: Boolean, select: (Set<Int>) -> Unit) {
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Row(Modifier.padding(3.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            weekdays.forEachIndexed { day, label ->
                val checked = day in days
                val colors = MaterialTheme.colorScheme
                Surface(Modifier.weight(1f), shape = CircleShape,
                    color = if (checked) colors.primaryContainer else colors.surfaceContainerHigh) {
                    Box(Modifier.heightIn(min = 40.dp).selectable(checked, enabled = enabled, role = Role.Checkbox,
                        onClick = { select(if (checked) days - day else days + day) })
                        .semantics { contentDescription = "周$label" }, contentAlignment = Alignment.Center) {
                        Text(label, color = if (checked) colors.onPrimaryContainer else colors.onSurfaceVariant, maxLines = 1)
                    }
                }
            }
        }
    }
}

@Composable private fun <T> Choice(label: String, choices: List<T>, text: (T) -> String, select: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(enabled = choices.isNotEmpty(), onClick = { open = true }) { Text(label) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            choices.forEach { item -> DropdownMenuItem(text = { Text(text(item)) }, onClick = { open = false; select(item) }) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable private fun <T> Segments(options: List<T>, selected: T, text: (T) -> String, select: (T) -> Unit) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        options.forEachIndexed { index, value -> SegmentedButton(selected == value, { select(value) },
            SegmentedButtonDefaults.itemShape(index, options.size), label = { Text(text(value)) }) }
    }
}

private enum class ShiftDirection(val title: String, val sign: Int) { Earlier("提前", -1), Later("推迟", 1) }

@OptIn(ExperimentalMaterial3Api::class)
@Composable private fun AdjustmentForm(initial: AlarmAdjustment?, alarm: AlarmRuleData, today: LocalDate,
    onBack: () -> Unit, onSave: (AlarmAdjustment) -> Unit, onDelete: (() -> Unit)?) {
    var start by remember { mutableStateOf(initial?.start?.let(LocalDate::parse) ?: today) }
    var end by remember { mutableStateOf(initial?.end?.let(LocalDate::parse) ?: today) }
    var mode by remember { mutableStateOf(initial?.let { item -> RangeChange.entries.first { it.change == item.mode } } ?: RangeChange.Pause) }
    val shift = initial?.value?.takeIf { initial.mode == AlarmChange.SHIFT } ?: 10
    var direction by remember { mutableStateOf(if (shift < 0) ShiftDirection.Earlier else ShiftDirection.Later) }
    var amount by remember { mutableStateOf(abs(shift).toString()) }
    val chosen = initial?.value?.takeIf { initial.mode == AlarmChange.TIME } ?: alarm.minute
    var minute by remember { mutableIntStateOf(chosen) }
    var range by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val minutes = when (mode) {
        RangeChange.Pause -> 0
        RangeChange.Shift -> amount.toIntOrNull()?.takeIf { it in 0..1439 }?.times(direction.sign)
        RangeChange.Time -> minute
    }
    EditorForm("日期调整", false, onBack, {
        val candidate = minutes?.let { AlarmAdjustment(start.toString(), end.toString(), mode.change, it) }
        val conflict = candidate?.let { proposed -> alarm.adjustments.firstOrNull { it != initial && proposed.start <= it.end && proposed.end >= it.start } }
        error = when { candidate == null -> "请输入 0–1439 分钟"; conflict != null -> "与 ${conflict.start} 至 ${conflict.end} 的调整重叠"; else -> null }
        if (error == null) onSave(requireNotNull(candidate))
    }, saveLabel = "应用到草稿", dismissLabel = "返回闹钟", error = error) {
        Text("生效日期（含首尾）")
        OutlinedButton(onClick = { range = true }) { Text("${formatDate(start)} 至 ${formatDate(end)}") }
        TextButton(onClick = { start = today; end = today }) { Text("仅下一次") }
        Segments(RangeChange.entries, mode, RangeChange::title) { mode = it }
        when (mode) {
            RangeChange.Pause -> Unit
            RangeChange.Shift -> {
                Segments(ShiftDirection.entries, direction, { it.title }) { direction = it }
                OutlinedTextField(amount, { amount = it.filter(Char::isDigit).take(4) }, label = { Text("分钟") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true)
            }
            RangeChange.Time -> CompactTimeRow(minute, { minute = it })
        }
        Text("区间内原本会响的日子", style = MaterialTheme.typography.titleSmall)
        Text("平时 ${alarmTime(alarm.minute)}")
        Text("调整后 " + when (mode) {
            RangeChange.Pause -> "暂停响铃"
            RangeChange.Time -> alarmTime(requireNotNull(minutes))
            RangeChange.Shift -> minutes?.let { alarmTime(alarm.minute + it) } ?: "—"
        })
        Text("${formatDate(LocalDate.fromEpochDays(end.toEpochDays() + 1))} 起恢复平时规则")
        if (onDelete != null) TextButton(onClick = onDelete) { Text("删除该调整") }
    }
    if (range) {
        val picker = rememberDateRangePickerState(dateForPicker(start), dateForPicker(end))
        DatePickerDialog(onDismissRequest = { range = false }, confirmButton = {
            TextButton(enabled = picker.selectedStartDateMillis != null && picker.selectedEndDateMillis != null, onClick = {
                start = dateFromPicker(requireNotNull(picker.selectedStartDateMillis)); end = dateFromPicker(requireNotNull(picker.selectedEndDateMillis)); range = false
            }) { Text("确认范围") }
        }, dismissButton = { TextButton(onClick = { range = false }) { Text("取消") } }) {
            DateRangePicker(picker, Modifier.heightIn(max = 470.dp), showModeToggle = false)
        }
    }
}


@Composable private fun HomeLinkForm(initial: AlarmAction?, actions: List<HomeAction>, used: Set<String>,
    onBack: () -> Unit, onSave: (AlarmAction) -> Unit, onDelete: (() -> Unit)?) {
    val available = actions.filter { it.id !in used }
    var selected by remember { mutableStateOf(initial?.action ?: available.firstOrNull()) }
    var offset by remember { mutableStateOf(initial?.offset?.toString() ?: "0") }
    var error by remember { mutableStateOf<String?>(null) }
    EditorForm("关联家居任务", false, onBack, {
        val minutes = offset.toIntOrNull()
        val action = selected
        error = when { action == null -> "请选择家居任务"; minutes == null || minutes !in -1439..1439 -> "请输入 -1439 至 1439 分钟"; else -> null }
        if (error == null) onSave(AlarmAction(requireNotNull(action), requireNotNull(minutes)))
    }, saveLabel = "应用到草稿", dismissLabel = "返回闹钟", error = error) {
        Choice(selected?.name ?: "选择家居任务", available, { it.name }) { selected = it }
        OutlinedTextField(offset, { offset = (if (it.startsWith('-')) "-" else "") + it.filter(Char::isDigit).take(4) },
            label = { Text("相对响铃的分钟数") }, supportingText = { Text("负数提前，正数延后，0 为同时") }, singleLine = true)
        if (onDelete != null) TextButton(onClick = onDelete) { Text("移除关联") }
    }
}

private fun offsetLabel(value: Int) = when { value < 0 -> "提前 ${abs(value)} 分钟"; value > 0 -> "推迟 $value 分钟"; else -> "同时" }
private enum class RangeChange(val title: String, val change: AlarmChange) {
    Pause("暂停", AlarmChange.PAUSE), Shift("提前／推迟", AlarmChange.SHIFT), Time("指定时间", AlarmChange.TIME)
}
private fun adjustmentLabel(value: AlarmAdjustment) = when (value.mode) {
    AlarmChange.PAUSE -> "暂停"
    AlarmChange.SHIFT -> offsetLabel(value.value)
    AlarmChange.TIME -> alarmTime(value.value)
    AlarmChange.INCLUDE -> "加响"
    AlarmChange.SKIP -> "跳过"
}
internal fun alarmTime(minute: Int): String {
    val normalized = (minute + 1440) % 1440
    return (if (minute < 0) "前一天 " else if (minute >= 1440) "次日 " else "") + formatClock(normalized / 60, normalized % 60)
}

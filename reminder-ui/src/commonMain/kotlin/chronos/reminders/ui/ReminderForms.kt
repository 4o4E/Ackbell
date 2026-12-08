package chronos.reminders.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import chronos.reminders.Device
import chronos.reminders.Item
import chronos.reminders.Rule
import chronos.reminders.nextAt
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atTime
import kotlin.time.Clock
import kotlin.time.ExperimentalTime





@Composable
internal fun ConnectionFields(initialEndpoint: String, initialName: String, busy: Boolean, error: String? = null,
                             onConfigure: (String, String, String) -> Unit) {
    var endpoint by remember(initialEndpoint) { mutableStateOf(initialEndpoint) }
    var token by remember { mutableStateOf("") }
    var name by remember(initialName) { mutableStateOf(initialName) }
    OutlinedTextField(endpoint, { endpoint = it }, label = { Text("后端地址") },
        placeholder = { Text("http://192.168.1.10:8080") }, enabled = !busy, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false),
        modifier = Modifier.fillMaxWidth())
    OutlinedTextField(token, { token = it }, label = { Text("访问令牌（Token）") }, enabled = !busy, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false),
        visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
    OutlinedTextField(name, { name = it }, label = { Text("本设备名称") }, enabled = !busy, singleLine = true, modifier = Modifier.fillMaxWidth())
    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    Button(enabled = !busy && endpoint.isNotBlank() && token.isNotBlank() && name.isNotBlank(),
        onClick = { onConfigure(endpoint.trim(), token, name.trim()) }) { Text(if (busy) "连接中…" else "连接并同步") }
}


private enum class RulePicker { Date, Time }
private enum class RepeatChoice(val label: String) {
    Once("不重复"), Daily("每天"), Weekly("每周"), Custom("自定义间隔"), Keep("原有间隔")
}

@OptIn(ExperimentalTime::class, ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun ReminderRuleEditor(
    initial: Rule?,
    deviceId: String,
    devices: List<Device>,
    busy: Boolean,
    errorMessage: String?,
    onDismiss: () -> Unit,
    onSave: (Rule) -> Unit,
    onDelete: (() -> Unit)? = null
) {
    val zone = remember { TimeZone.currentSystemDefault() }
    val initialAt = remember(initial) { initial?.at ?: (Clock.System.now().toEpochMilliseconds() / 60_000 + 1) * 60_000 }
    val initialLocal = remember(initialAt, zone) { localMinute(initialAt, zone) }
    var title by remember(initial) { mutableStateOf(initial?.title.orEmpty()) }
    var body by remember(initial) { mutableStateOf(initial?.body.orEmpty()) }
    var date by remember(initialLocal) { mutableStateOf(initialLocal.date) }
    var hour by remember(initialLocal) { mutableStateOf(initialLocal.hour) }
    var minute by remember(initialLocal) { mutableStateOf(initialLocal.minute) }
    var picker by remember { mutableStateOf<RulePicker?>(null) }
    val originalInterval = initial?.interval ?: 0L
    val exactUnit = remember(originalInterval) {
        if (originalInterval == 0L) null else RepeatUnit.entries.lastOrNull { originalInterval % it.millis == 0L }
    }
    val initialRepeat = when (originalInterval) {
        0L -> RepeatChoice.Once
        RepeatUnit.Days.millis -> RepeatChoice.Daily
        RepeatUnit.Weeks.millis -> RepeatChoice.Weekly
        else -> if (exactUnit == null) RepeatChoice.Keep else RepeatChoice.Custom
    }
    var choice by remember(initial) { mutableStateOf(initialRepeat) }
    var unit by remember(initial) { mutableStateOf(exactUnit ?: RepeatUnit.Days) }
    var amount by remember(initial) { mutableStateOf(exactUnit?.let { (originalInterval / it.millis).toString() } ?: "1") }
    var unitMenu by remember { mutableStateOf(false) }
    var enabled by remember(initial) { mutableStateOf(initial?.enabled ?: true) }
    val selectedTargets = remember(initial) {
        mutableStateOf(initial?.targets ?: devices.filter { it.id == deviceId }.mapTo(mutableSetOf()) { it.id })
    }
    val interval = when (choice) {
        RepeatChoice.Once -> 0L
        RepeatChoice.Daily -> RepeatUnit.Days.millis
        RepeatChoice.Weekly -> RepeatUnit.Weeks.millis
        RepeatChoice.Custom -> repeatMillis(amount, unit)
        RepeatChoice.Keep -> originalInterval
    }
    val scheduledAt = scheduleMillis(date.atTime(hour, minute), initial?.at, zone)
    val schedule = remember(scheduledAt, interval, enabled) {
        interval?.let { Rule("", "", "", scheduledAt, it, emptySet(), enabled) }
    }
    var validationError by remember { mutableStateOf<String?>(null) }
    EditorForm(
        title = if (initial == null) "新增提醒规则" else "编辑提醒规则",
        busy = busy,
        error = validationError ?: errorMessage,
        onDismiss = onDismiss,
        onSave = {
            when {
                title.isBlank() -> validationError = "请填写标题。"
                interval == null -> validationError = "请填写有效的正整数。"
                selectedTargets.value.isEmpty() -> validationError = "至少选择一台接收设备。"
                else -> {
                    validationError = null
                    onSave(Rule(
                        id = initial?.id ?: "reminder-${Clock.System.now().toEpochMilliseconds()}-${kotlin.random.Random.nextLong().toULong().toString(16)}",
                        title = title.trim(),
                        body = body.trim(),
                        at = scheduledAt,
                        interval = interval,
                        targets = selectedTargets.value,
                        enabled = enabled
                    ))
                }
            }
        }
    ) {
        FormSchedulePreview("提醒", next = { now -> schedule?.let { nextAt(it, now) } })
        FormSection("提醒内容") {
            OutlinedTextField(title, { title = it }, label = { Text("标题") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            HorizontalDivider()
            OutlinedTextField(body, { body = it }, label = { Text("正文") }, minLines = 2, modifier = Modifier.fillMaxWidth())
        }
        FormSection("提醒时间") {
            FormChoiceRow("日期", formatDate(date), !busy) { picker = RulePicker.Date }
            HorizontalDivider()
            FormChoiceRow("时间", formatClock(hour, minute), !busy) { picker = RulePicker.Time }
            HorizontalDivider()
            Text("重复", style = MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RepeatChoice.entries.forEach { option ->
                    if (option != RepeatChoice.Keep || initialRepeat == RepeatChoice.Keep) {
                        FilterChip(selected = choice == option, onClick = { choice = option }, label = { Text(option.label) }, enabled = !busy)
                    }
                }
            }
            if (choice == RepeatChoice.Custom) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(amount, { amount = it.filter(Char::isDigit) }, label = { Text("每隔") }, enabled = !busy, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
                    Box {
                        OutlinedButton(onClick = { unitMenu = true }, enabled = !busy) { Text(unit.label) }
                        DropdownMenu(expanded = unitMenu, onDismissRequest = { unitMenu = false }) {
                            RepeatUnit.entries.forEach { option ->
                                DropdownMenuItem(text = { Text(option.label) }, onClick = { unit = option; unitMenu = false })
                            }
                        }
                    }
                }
            } else if (choice == RepeatChoice.Keep) {
                Text(formatInterval(originalInterval), style = MaterialTheme.typography.bodySmall)
            }
        }
        FormSection("接收设备") {
            if (devices.isEmpty()) Text("尚无已注册设备，请先连接服务并同步设备列表。")
            devices.forEachIndexed { index, device ->
                Row(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 40.dp).toggleable(
                        value = device.id in selectedTargets.value, enabled = !busy, role = Role.Checkbox
                    ) { checked ->
                        val current = selectedTargets.value
                        selectedTargets.value = if (checked) current + device.id else current - device.id
                    },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(device.id in selectedTargets.value, onCheckedChange = null, modifier = Modifier.padding(end = 8.dp))
                    Text(device.name)
                }
                if (index < devices.lastIndex) HorizontalDivider()
            }
        }
        FormSection("提醒状态") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(enabled, { enabled = it }, enabled = !busy)
                Text("启用规则")
            }
        }
        if (onDelete != null) TextButton(onClick = onDelete, enabled = !busy) { Text("删除提醒规则") }
    }
    when (picker) {
        RulePicker.Date -> {
            val state = rememberDatePickerState(initialSelectedDateMillis = dateForPicker(date))
            DatePickerDialog(
                onDismissRequest = { picker = null },
                confirmButton = { TextButton(enabled = state.selectedDateMillis != null, onClick = {
                    date = dateFromPicker(requireNotNull(state.selectedDateMillis))
                    picker = null
                }) { Text("确认日期") } },
                dismissButton = { TextButton(onClick = { picker = null }) { Text("取消") } }
            ) {
                DatePicker(state, title = { Text("选择日期", Modifier.padding(start = 24.dp, top = 16.dp)) }, showModeToggle = false)
            }
        }
        RulePicker.Time -> CompactTimeDialog(hour * 60 + minute, { picker = null }) {
            hour = it / 60
            minute = it % 60
            picker = null
        }
        null -> Unit
    }
}

@Composable
internal fun HistoryCard(item: Item, busy: Boolean, onOpen: () -> Unit, onToggleRead: () -> Unit) {
    val palette = MaterialTheme.colorScheme
    val content = if (item.read) inactiveContentColor else palette.onSurface
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(
        containerColor = if (item.read) palette.surface else palette.surfaceContainerHighest,
        contentColor = content
    )) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).clickable(onClick = onOpen).padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(item.title, style = MaterialTheme.typography.titleMedium)
                Text(localDateTime(item.at), style = MaterialTheme.typography.bodySmall)
            }
            IconButton(onClick = onToggleRead, enabled = !busy, modifier = Modifier.padding(end = 8.dp),
                colors = IconButtonDefaults.iconButtonColors(contentColor = if (item.read) content else palette.primary)) {
                Icon(if (item.read) reopenRecordGlyph else markRecordGlyph, if (item.read) "取消已读" else "标记已读")
            }
        }
    }
}

private val markRecordGlyph = materialSymbol("Done", "M9 16.17 4.83 12l-1.42 1.41L9 19l12-12-1.41-1.41z")
private val reopenRecordGlyph = materialSymbol("Undo", "M12.5 8c-2.65 0-5.05 1-6.9 2.6L2 7v10h10l-3.62-3.62A8 8 0 0 1 12.5 12c3.54 0 6.55 2.31 7.6 5.5l3.55-1.17A11.8 11.8 0 0 0 12.5 8z")


@OptIn(ExperimentalTime::class)
internal fun localDateTime(epochMillis: Long): String {
    val dateTime = localMinute(epochMillis, TimeZone.currentSystemDefault())
    return "${formatDate(dateTime.date)} ${formatClock(dateTime.hour, dateTime.minute)}"
}


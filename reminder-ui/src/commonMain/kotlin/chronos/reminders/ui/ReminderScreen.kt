package chronos.reminders.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerLayoutType
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import chronos.reminders.ClientView
import chronos.reminders.Device
import chronos.reminders.Item
import chronos.reminders.ReminderControl
import chronos.reminders.Rule
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atTime
import kotlin.time.Clock
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

private enum class HistoryFilter { ALL, UNREAD, READ }

@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun ReminderScreen(
    control: ReminderControl,
    onBack: (() -> Unit)? = null,
    openItem: Pair<String, Long>? = null
) {
    val view by control.view.collectAsState()
    val scope = rememberCoroutineScope()
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var editingRule by remember { mutableStateOf<Rule?>(null) }
    var showRuleEditor by remember { mutableStateOf(false) }
    var detail by remember { mutableStateOf<Item?>(null) }
    var filter by remember { mutableStateOf(HistoryFilter.ALL) }
    var confirmDelete by remember { mutableStateOf<Rule?>(null) }
    var editRulesSnapshot by remember { mutableStateOf<List<Rule>>(emptyList()) }
    var editVersionSnapshot by remember { mutableStateOf<Long?>(null) }
    var deleteSnapshot by remember { mutableStateOf<Pair<Long, List<Rule>>?>(null) }
    var consumedOpenItem by remember { mutableStateOf<Pair<String, Long>?>(null) }

    // 通知只定位具体记录，消费一次；打开详情不自动标记已读。
    LaunchedEffect(openItem, view.items) {
        val target = openItem
        if (target == null) {
            consumedOpenItem = null
            return@LaunchedEffect
        }
        if (consumedOpenItem == target) return@LaunchedEffect
        val item = view.items.firstOrNull { it.ruleId == target.first && it.at == target.second } ?: return@LaunchedEffect
        detail = item
        consumedOpenItem = target
    }

    val history = remember(view.items, filter) {
        view.items.filter { item ->
            when (filter) {
                HistoryFilter.ALL -> true
                HistoryFilter.UNREAD -> !item.read
                HistoryFilter.READ -> item.read
            }
        }.sortedByDescending(Item::at)
    }
    fun launchOperation(operation: suspend () -> Unit) {
        if (busy) return
        scope.launch {
            busy = true
            error = null
            try {
                operation()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                error = failure.message?.takeIf(String::isNotBlank) ?: "操作失败，请重试。"
            } finally {
                busy = false
            }
        }
    }

    if (!view.connected) {
        FirstConnection(view, busy, error, onBack) { endpoint, token, name ->
            launchOperation { control.configure(endpoint, token, name) }
        }
        return
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("跨设备提醒") },
                navigationIcon = {
                    if (onBack != null) TextButton(onClick = onBack) { Text("返回") }
                },
                actions = {
                    TextButton(enabled = view.connected && !busy, onClick = { launchOperation { control.sync() } }) {
                        Text(if (busy) "处理中…" else "同步")
                    }
                }
            )
        }
    ) { insets ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(insets),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item(key = "connection") {
                ConnectionCard(view, busy, onConfigure = { endpoint, token, name ->
                    launchOperation { control.configure(endpoint, token, name) }
                })
            }
            if (error != null) {
                item(key = "operation-error") {
                    Card(Modifier.fillMaxWidth()) {
                        Text(error.orEmpty(), Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error)
                    }
                }
            }
            item(key = "rules-header") {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("提醒规则", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                        Button(
                            enabled = !busy && view.connected,
                            onClick = {
                                editingRule = null
                                editVersionSnapshot = view.version
                                editRulesSnapshot = snapshotRules(view.rules)
                                error = null
                                showRuleEditor = true
                            }
                        ) { Text("新增规则") }
                    }
                }
            }
            if (view.rules.isEmpty()) {
                item(key = "no-rules") {
                    Text("暂无提醒规则。创建规则后，所选设备会按本地计划提示。", style = MaterialTheme.typography.bodyMedium)
                }
            } else {
                items(view.rules, key = { "rule-${it.id}" }) { rule ->
                    val versionSnapshot = view.version
                    val rulesSnapshot = snapshotRules(view.rules)
                    RuleCard(
                        rule = rule,
                        devices = view.devices,
                        busy = busy,
                        onToggle = { enabled ->
                            val updated = rulesSnapshot.map { if (it.id == rule.id) it.copy(enabled = enabled) else it }
                            launchOperation { control.saveRules(versionSnapshot, updated) }
                        },
                        onEdit = {
                            editingRule = rule.copy(targets = rule.targets.toSet())
                            editVersionSnapshot = view.version
                            editRulesSnapshot = snapshotRules(view.rules)
                            error = null
                            showRuleEditor = true
                        },
                        onDelete = {
                            confirmDelete = rule
                            deleteSnapshot = view.version to snapshotRules(view.rules)
                            error = null
                        }
                    )
                }
            }
            item(key = "history-title") {
                Text("提醒历史（所有设备）", style = MaterialTheme.typography.titleLarge)
            }
            item(key = "history-filter") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(filter == HistoryFilter.ALL, { filter = HistoryFilter.ALL }, label = { Text("全部") })
                    FilterChip(filter == HistoryFilter.UNREAD, { filter = HistoryFilter.UNREAD }, label = { Text("未读") })
                    FilterChip(filter == HistoryFilter.READ, { filter = HistoryFilter.READ }, label = { Text("已读") })
                }
            }
            if (history.isEmpty()) {
                item(key = "empty-history") {
                    Text(if (filter == HistoryFilter.ALL) "还没有提醒记录。" else "没有符合条件的记录。", style = MaterialTheme.typography.bodyMedium)
                }
            } else {
                items(history, key = { "${it.ruleId}:${it.at}" }) { item ->
                    HistoryCard(item, devices = view.devices, onOpen = { detail = item })
                }
            }
        }

    }
    if (showRuleEditor) {
        RuleEditorDialog(
            deviceId = view.device.id,
            initial = editingRule,
            devices = view.devices,
            busy = busy,
            errorMessage = error,
            onDismiss = { if (!busy) showRuleEditor = false },
            onSave = { rule ->
                val snapshot = editRulesSnapshot
                val version = editVersionSnapshot ?: view.version
                val newRules = if (editingRule == null) snapshot + rule else snapshot.map { if (it.id == rule.id) rule else it }
                launchOperation {
                    control.saveRules(version, newRules)
                    showRuleEditor = false
                }
            }
        )
    }

    confirmDelete?.let { rule ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("删除提醒规则？") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("“${rule.title}”将停止后续提醒，已产生的历史记录会保留。")
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                TextButton(enabled = !busy, onClick = {
                    val snapshot = deleteSnapshot
                    val version = snapshot?.first ?: view.version
                    val updated = (snapshot?.second ?: snapshotRules(view.rules)).filterNot { it.id == rule.id }
                    launchOperation {
                        control.saveRules(version, updated)
                        confirmDelete = null
                    }
                }) { Text("删除") }
            },
            dismissButton = { TextButton(enabled = !busy, onClick = { confirmDelete = null }) { Text("取消") } }
        )
    }

    detail?.let { selected ->
        val item = view.items.firstOrNull { it.ruleId == selected.ruleId && it.at == selected.at } ?: selected
        HistoryDetailDialog(
            item = item,
            devices = view.devices,
            busy = busy,
            errorMessage = error,
            onDismiss = { detail = null },
            onSetRead = { read -> launchOperation { control.mark(item, read) } }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FirstConnection(
    view: ClientView,
    busy: Boolean,
    error: String?,
    onBack: (() -> Unit)?,
    onConfigure: (String, String, String) -> Unit
) {
    val uriHandler = LocalUriHandler.current
    Scaffold(topBar = {
        if (onBack != null) TopAppBar(
            title = { Text("Ackbell") },
            navigationIcon = { TextButton(onClick = onBack) { Text("返回") } }
        )
    }) { insets ->
        Box(Modifier.fillMaxSize().padding(insets).verticalScroll(rememberScrollState()), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = 560.dp).fillMaxWidth().padding(horizontal = 24.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("开始使用跨设备提醒", style = MaterialTheme.typography.headlineSmall)
                Text("服务保存提醒规则和已读状态。各设备同步后在本机按时提醒；在任一设备点「已读」，其他设备下次同步后会撤回。")
                Text("Android 的本地闹钟不需要连接服务。", style = MaterialTheme.typography.bodyMedium)
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("连接 Ackbell 后端", style = MaterialTheme.typography.titleMedium)
                        Text("请先在服务器部署 Ackbell。使用 Docker Compose 时，访问令牌是服务端 .env 中的 CHRONOS_TOKEN。", style = MaterialTheme.typography.bodyMedium)
                        TextButton(onClick = { uriHandler.openUri("https://github.com/4o4E/Ackbell#部署提醒服务") }) { Text("查看部署说明") }
                        if (view.device.id.isEmpty()) {
                            Text("正在读取本机配置…")
                        } else {
                            ConnectionFields(view.endpoint, view.device.name, busy, error, onConfigure)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ConnectionCard(view: ClientView, busy: Boolean, onConfigure: (String, String, String) -> Unit) {
    var editing by remember { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("已连接", style = MaterialTheme.typography.titleMedium)
            Text("本设备：${view.device.name}", style = MaterialTheme.typography.bodyMedium)
            Text("服务：${view.endpoint}", style = MaterialTheme.typography.bodySmall)
            view.error?.let { message -> Text(message, color = MaterialTheme.colorScheme.error) }
            if (editing) {
                ConnectionFields(view.endpoint, view.device.name, busy, onConfigure = onConfigure)
                TextButton(enabled = !busy, onClick = { editing = false }) { Text("取消") }
            } else {
                OutlinedButton(enabled = !busy, onClick = { editing = true }) { Text("编辑连接") }
            }
        }
    }
}

@Composable
private fun ConnectionFields(initialEndpoint: String, initialName: String, busy: Boolean, error: String? = null,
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

@Composable
private fun RuleCard(
    rule: Rule,
    devices: List<Device>,
    busy: Boolean,
    onToggle: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val targetNames = devices.filter { it.id in rule.targets }.joinToString { it.name }.ifBlank { "未选择设备" }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(rule.title, style = MaterialTheme.typography.titleMedium)
                    Text(localDateTime(rule.at), style = MaterialTheme.typography.bodyMedium)
                }
                Switch(checked = rule.enabled, onCheckedChange = onToggle, enabled = !busy)
            }
            Text(rule.body, style = MaterialTheme.typography.bodyMedium)
            Text(formatInterval(rule.interval), style = MaterialTheme.typography.bodySmall)
            Text("目标：$targetNames", style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(enabled = !busy, onClick = onEdit) { Text("编辑") }
                TextButton(enabled = !busy, onClick = onDelete) { Text("删除") }
            }
        }
    }
}

private enum class RulePicker { Date, Time }
private enum class RepeatChoice(val label: String) {
    Once("不重复"), Daily("每天"), Weekly("每周"), Custom("自定义间隔"), Keep("原有间隔")
}

@OptIn(ExperimentalTime::class, ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun RuleEditorDialog(
    initial: Rule?,
    deviceId: String,
    devices: List<Device>,
    busy: Boolean,
    errorMessage: String?,
    onDismiss: () -> Unit,
    onSave: (Rule) -> Unit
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
    var validationError by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(if (initial == null) "新增提醒规则" else "编辑提醒规则") },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(title, { title = it }, label = { Text("标题") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(body, { body = it }, label = { Text("提醒内容") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                Text("提醒时间", style = MaterialTheme.typography.titleSmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { picker = RulePicker.Date }, enabled = !busy) { Text("日期：${formatDate(date)}") }
                    OutlinedButton(onClick = { picker = RulePicker.Time }, enabled = !busy) { Text("时间：${formatClock(hour, minute)}") }
                }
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
                Text("接收设备", style = MaterialTheme.typography.titleSmall)
                if (devices.isEmpty()) Text("尚无已注册设备，请先连接服务并同步设备列表。")
                devices.forEach { device ->
                    Row(
                        modifier = Modifier.fillMaxWidth().clickable {
                            val current = selectedTargets.value
                            selectedTargets.value = if (device.id in current) current - device.id else current + device.id
                        },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = device.id in selectedTargets.value,
                            onCheckedChange = { checked ->
                                val current = selectedTargets.value
                                selectedTargets.value = if (checked) current + device.id else current - device.id
                            }
                        )
                        Text(device.name)
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(enabled, { enabled = it })
                    Text("启用规则")
                }
                validationError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                errorMessage?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(enabled = !busy, onClick = {
                val interval = when (choice) {
                    RepeatChoice.Once -> 0L
                    RepeatChoice.Daily -> RepeatUnit.Days.millis
                    RepeatChoice.Weekly -> RepeatUnit.Weeks.millis
                    RepeatChoice.Custom -> repeatMillis(amount, unit)
                    RepeatChoice.Keep -> originalInterval
                }
                when {
                    title.isBlank() -> validationError = "请填写标题。"
                    interval == null -> validationError = "请选择重复单位，并填写有效的正整数。"
                    selectedTargets.value.isEmpty() -> validationError = "至少选择一台接收设备。"
                    else -> {
                        val rule = Rule(
                            id = initial?.id ?: "reminder-${Clock.System.now().toEpochMilliseconds()}-${kotlin.random.Random.nextLong().toULong().toString(16)}",
                            title = title.trim(),
                            body = body.trim(),
                            at = scheduleMillis(date.atTime(hour, minute), initial?.at, zone),
                            interval = interval,
                            targets = selectedTargets.value,
                            enabled = enabled
                        )
                        onSave(rule)
                    }
                }
            }) { Text(if (busy) "保存中…" else "保存") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text("取消") } }
    )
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
        RulePicker.Time -> {
            val state = rememberTimePickerState(initialHour = hour, initialMinute = minute, is24Hour = true)
            AlertDialog(onDismissRequest = { picker = null }, title = { Text("选择时间") },
                text = { TimePicker(state, layoutType = TimePickerLayoutType.Vertical) },
                confirmButton = { TextButton(onClick = {
                    hour = state.hour
                    minute = state.minute
                    picker = null
                }) { Text("确认时间") } },
                dismissButton = { TextButton(onClick = { picker = null }) { Text("取消") } })
        }
        null -> Unit
    }
}

@Composable
private fun HistoryCard(item: Item, devices: List<Device>, onOpen: () -> Unit) {
    val targetNames = devices.filter { it.id in item.targets }.joinToString { it.name }.ifBlank { "无当前目标" }
    Card(Modifier.fillMaxWidth().clickable(onClick = onOpen)) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(item.title, style = MaterialTheme.typography.titleMedium)
            Text(localDateTime(item.at), style = MaterialTheme.typography.bodySmall)
            Text(if (item.read) "已读" else "未读", color = if (item.read) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary)
            Text("目标：$targetNames", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun HistoryDetailDialog(
    item: Item,
    devices: List<Device>,
    busy: Boolean,
    errorMessage: String?,
    onDismiss: () -> Unit,
    onSetRead: (Boolean) -> Unit
) {
    val targetNames = devices.filter { it.id in item.targets }.joinToString { it.name }.ifBlank { "无当前目标" }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(item.title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(item.body)
                Text("计划时间：${localDateTime(item.at)}")
                Text("目标设备：$targetNames")
                Text("状态：${if (item.read) "已读" else "未读"}")
                errorMessage?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(enabled = !busy, onClick = { onSetRead(!item.read) }) {
                Text(if (item.read) "取消已读" else "标记已读")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("关闭") } }
    )
}

@OptIn(ExperimentalTime::class)
private fun localDateTime(epochMillis: Long): String {
    val dateTime = localMinute(epochMillis, TimeZone.currentSystemDefault())
    return "${formatDate(dateTime.date)} ${formatClock(dateTime.hour, dateTime.minute)}"
}

private fun snapshotRules(rules: List<Rule>): List<Rule> =
    rules.map { it.copy(targets = it.targets.toSet()) }

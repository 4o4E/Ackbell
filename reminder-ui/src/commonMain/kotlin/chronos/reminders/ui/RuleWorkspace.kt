package chronos.reminders.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.pullToRefresh
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import chronos.reminders.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.datetime.TimeZone
import kotlin.time.Clock
import kotlin.math.abs
import kotlin.time.ExperimentalTime

internal enum class WorkspaceTab(val label: String) { Rules("规则"), Records("记录"), Settings("设置") }
private enum class HistoryFilter(val label: String) { All("全部"), Unread("未读"), Read("已读") }
private sealed interface WorkspaceRoute {
    data class Record(val id: String, val at: Long) : WorkspaceRoute
    data class Notice(val rule: Rule?, val version: Long, val baseline: List<Rule>) : WorkspaceRoute
    data class Alarm(val rule: AlarmRuleData, val revision: Long, val new: Boolean) : WorkspaceRoute
}

data class WorkspaceRequest(val serial: Long, val reminder: Pair<String, Long>? = null, val alarmMinute: Int? = null, val createAlarm: Boolean = false)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalTime::class)
@Composable
fun RuleWorkspace(
    reminders: ReminderControl,
    alarms: SharedAlarmControl,
    request: WorkspaceRequest? = null,
    refreshSchedule: Long = 0,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
    globalFloatingAction: (@Composable () -> Unit)? = null,
    onRefresh: (suspend () -> Unit)? = null,
    pickLocalSound: ((AlarmSound?, (AlarmSound?) -> Unit) -> Unit)? = null,
    platformSettings: @Composable ColumnScope.() -> Unit = {}
) {
    var tab by remember(refreshSchedule) { mutableStateOf(WorkspaceTab.Rules) }
    // A switch between real and test data never keeps a draft or selection from the previous data set.
    key(reminders, alarms, refreshSchedule) {
        WorkspaceRoutes(reminders, alarms, request, tab, { tab = it }, snackbarHostState, globalFloatingAction, onRefresh, pickLocalSound, platformSettings)
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalTime::class)
@Composable
private fun WorkspaceRoutes(
    reminders: ReminderControl, alarms: SharedAlarmControl, request: WorkspaceRequest?,
    tab: WorkspaceTab, setTab: (WorkspaceTab) -> Unit, snackbarHostState: SnackbarHostState,
    globalFloatingAction: (@Composable () -> Unit)?, onRefresh: (suspend () -> Unit)?,
    pickLocalSound: ((AlarmSound?, (AlarmSound?) -> Unit) -> Unit)?,
    platformSettings: @Composable ColumnScope.() -> Unit
) {
    val view by reminders.view.collectAsState()
    val alarmView by alarms.alarms.collectAsState()
    var refreshing by remember { mutableStateOf(false) }
    var alarmRoute by remember { mutableStateOf<WorkspaceRoute.Alarm?>(null) }
    var subpageBack by remember { mutableStateOf<(() -> Unit)?>(null) }
    var noticeRoute by remember { mutableStateOf<WorkspaceRoute.Notice?>(null) }
    var recordRoute by remember { mutableStateOf<WorkspaceRoute.Record?>(null) }
    var recordShown by remember { mutableStateOf(false) }
    var shown by remember { mutableStateOf(false) }
    var editorSession by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var filter by remember { mutableStateOf(HistoryFilter.All) }
    var confirmDelete by remember { mutableStateOf<(() -> Unit)?>(null) }
    var newMenu by remember { mutableStateOf(false) }
    val ruleList = rememberLazyListState()
    val recordList = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val zone = remember { TimeZone.currentSystemDefault() }
    val hourNow = { localMinute(Clock.System.now().toEpochMilliseconds() + 60_000, zone) }

    fun action(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try { block() } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { error = failure.message ?: "操作未完成" }
            finally { busy = false }
        }
    }
    fun refresh() {
        if (!view.connected || refreshing || busy) return
        refreshing = true
        scope.launch {
            val failure = try {
                if (onRefresh != null) onRefresh() else { reminders.sync(); alarms.syncAlarms() }
                null
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                "刷新失败：${failure.message ?: "后端暂不可用"}"
            } finally {
                refreshing = false
            }
            if (failure != null) snackbarHostState.showSnackbar(failure)
        }
    }
    fun dismiss() { if (!busy) { shown = false; error = null } }
    fun alarmStart() = alarmView.localDevice?.id ?: alarmView.devices.firstOrNull()?.id.orEmpty()
    fun newAlarm(minute: Int? = null) {
        val local = hourNow()
        val time = minute ?: (local.hour * 60 + local.minute)
        val rule = AlarmRuleData("alarm-${Clock.System.now().toEpochMilliseconds()}-${kotlin.random.Random.nextLong().toULong().toString(16)}",
            alarmStart(), "", time, AlarmRepeat.ONCE, sound = AlarmSound(DEFAULT_ALARM_SOUND, "设备默认铃声"))
        noticeRoute = null; alarmRoute = WorkspaceRoute.Alarm(rule, 0, true); error = null; editorSession++; shown = true
    }
    fun openNotice(rule: Rule?) {
        noticeRoute = WorkspaceRoute.Notice(rule, view.version, view.rules)
        alarmRoute = null; error = null; editorSession++; shown = true
    }
    fun switchTo(value: WorkspaceTab) {
        if (busy || tab == value) return
        newMenu = false; setTab(value); error = null
    }
    LaunchedEffect(request?.serial, alarmView.localDevice?.id) {
        val target = request ?: return@LaunchedEffect
        if (target.reminder != null) {
            setTab(WorkspaceTab.Records)
            recordRoute = WorkspaceRoute.Record(target.reminder.first, target.reminder.second)
            recordShown = true
        } else if (target.createAlarm && alarmView.localDevice != null) {
            setTab(WorkspaceTab.Rules)
            newAlarm(target.alarmMinute)
        }
    }

    val editingRules = shown && tab == WorkspaceTab.Rules
    val editingRecord = recordShown && tab == WorkspaceTab.Records
    val addRule = tab == WorkspaceTab.Rules && !editingRules && (view.connected || alarmView.localDevice != null)
    val showFloating = !editingRules && !editingRecord
    val floatingHeight = (if (globalFloatingAction != null) 64.dp else 0.dp) + (if (addRule) 64.dp else 0.dp)
    val record = recordRoute?.let { r -> view.items.firstOrNull { it.ruleId == r.id && it.at == r.at } }

    @Composable fun body(page: WorkspaceTab, side: Boolean) {
        val active = tab == page
        when (page) {
            WorkspaceTab.Rules -> EditorDrawer(open = shown, canClose = !busy, wide = side, active = active,
                onClose = { if (!busy) subpageBack?.invoke() ?: dismiss() }, editor = {
                key(editorSession) {
                    val route = alarmRoute
                    val notice = noticeRoute
                    if (route != null) {
                        val draft = alarmView.drafts[route.rule.id]
                        val recordInfo = alarmView.records.firstOrNull { it.rule.id == route.rule.id }
                        AlarmRuleForm(route.rule, route.new, alarmView, recordInfo, draft, busy, error, alarms::previewAlarm,
                            pickLocalSound = pickLocalSound,
                            onSave = { rule -> action { alarms.saveAlarm(AlarmWrite(rule, route.revision)); shown = false } },
                            onDismiss = ::dismiss, onSubpage = { subpageBack = it },
                            onSaveLatest = recordInfo?.takeIf { it.revision != route.revision && !it.deleted }?.let { latest ->
                                { rule -> action { alarms.saveAlarm(AlarmWrite(rule, latest.revision)); shown = false } }
                            },
                            onDelete = ({ confirmDelete = { action { alarms.saveAlarm(AlarmWrite(route.rule, route.revision, true)); shown = false } } }).takeUnless { route.new },
                            onResolve = { keep -> action { alarms.resolveAlarm(route.rule.id, keep); shown = false } })
                    } else if (notice != null) {
                        ReminderRuleEditor(notice.rule, view.device.id, view.devices, busy, error, ::dismiss, onSave = { rule ->
                            val updated = if (notice.rule == null) notice.baseline + rule else notice.baseline.map { if (it.id == rule.id) rule else it }
                            action { reminders.saveRules(notice.version, updated); shown = false }
                        }, onDelete = notice.rule?.let { rule -> { confirmDelete = {
                            action { reminders.saveRules(notice.version, notice.baseline.filterNot { it.id == rule.id }); shown = false }
                        } } })
                    }
                }
            }) {
                RefreshableList(ruleList, active && view.connected && !shown, refreshing, ::refresh) {
                    LazyColumn(Modifier.fillMaxSize(), state = ruleList,
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 16.dp + floatingHeight),
                        verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        item {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("规则", style = MaterialTheme.typography.headlineSmall)
                                NextAlarmCountdown(alarmView, alarms, active)
                            }
                        }
                        if (!view.connected) item { Text("跨设备功能尚未连接；连接选项在设置里。", style = MaterialTheme.typography.bodySmall) }
                        if (!shown) (error ?: alarmView.error ?: view.error)?.let { msg -> item { Text(msg, color = MaterialTheme.colorScheme.error) } }
                        val alarmIds = (alarmView.records.filter { !it.deleted || it.applied != it.revision }.map { it.rule.id } + alarmView.drafts.keys)
                            .distinct().filter { id -> alarmView.drafts[id]?.let { !it.deleted || it.conflict } != false }
                        if (alarmIds.isEmpty() && view.rules.isEmpty()) item { Text("暂无规则。") }
                        items(alarmIds, key = { "alarm/$it" }) { id ->
                            val status = alarmView.records.firstOrNull { it.rule.id == id }
                            val draft = alarmView.drafts[id]
                            val rule = draft?.rule ?: requireNotNull(status).let { if (it.consumed) it.rule.copy(enabled = false) else it.rule }
                            val base = formatClock(rule.minute / 60, rule.minute % 60)
                            var estimated by remember(rule) { mutableStateOf<AlarmPreview?>(null) }
                            if (draft != null) LaunchedEffect(rule) { estimated = alarms.previewAlarm(rule) }
                            val actual = if (draft != null) estimated?.nextAt else status?.nextAt
                            val current = actual?.let { localMinute(it, zone).let { t -> formatClock(t.hour, t.minute) } } ?: base
                            AgendaEntry(AgendaKind.Alarm, rule.title, current, alarmStatus(status, draft, view.connected), rule.enabled && status?.deleted != true,
                                { alarmRoute = WorkspaceRoute.Alarm(rule, status?.revision ?: draft?.revision ?: 0, false); noticeRoute = null; editorSession++; shown = true; error = null },
                                { enabled -> action {
                                    val date = if (enabled && rule.repeat == AlarmRepeat.ONCE)
                                        nextSingleAlarmDate(rule.minute, Clock.System.now().toEpochMilliseconds(), zone) else rule.date
                                    alarms.saveAlarm(AlarmWrite(rule.copy(enabled = enabled, date = date), status?.revision ?: draft?.revision ?: 0))
                                } },
                                originalTime = base.takeIf { it != current }, interactive = !busy && status?.deleted != true)
                        }
                        items(view.rules, key = { "notice/${it.id}" }) { rule ->
                            val time = localMinute(rule.at, zone)
                            AgendaEntry(AgendaKind.Notification, rule.title, formatClock(time.hour, time.minute), "${formatInterval(rule.interval)} · ${formatDate(time.date)}", rule.enabled,
                                { openNotice(rule) }, { enabled -> action { reminders.saveRules(view.version, view.rules.map { if (it.id == rule.id) it.copy(enabled = enabled) else it }) } }, interactive = view.connected && !busy)
                        }
                    }
                }
            }
            WorkspaceTab.Records -> EditorDrawer(open = recordShown, canClose = !busy, wide = side, active = active,
                onClose = { recordShown = false; error = null }, editor = {
                    val item = record
                    EditorForm(item?.title ?: "提醒记录", busy, { recordShown = false }, {
                        if (item != null) action { reminders.mark(item, !item.read) } else recordShown = false
                    }, saveLabel = when { item == null -> "关闭"; item.read -> "取消已读"; else -> "标记已读" }, error = error) {
                        if (item == null) Text("尚未取得这条记录。") else {
                            Text(item.body)
                            Text("计划时间：${localDateTime(item.at)}")
                        }
                    }
                }) {
                RefreshableList(recordList, active && view.connected && !recordShown, refreshing, ::refresh) {
                    LazyColumn(Modifier.fillMaxSize(), state = recordList,
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 16.dp + floatingHeight),
                        verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        item {
                            Column {
                                Text("记录", style = MaterialTheme.typography.headlineSmall)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    HistoryFilter.entries.forEach { value -> FilterChip(filter == value, { filter = value }, label = { Text(value.label) }) }
                                }
                            }
                        }
                        if (!recordShown) error?.let { message -> item { Text(message, color = MaterialTheme.colorScheme.error) } }
                        val history = view.items.filter { filter == HistoryFilter.All || it.read == (filter == HistoryFilter.Read) }
                            .sortedWith(historyOrder)
                        if (history.isEmpty()) item { Text(if (view.connected) "没有符合条件的记录。" else "跨设备功能尚未连接。") }
                        items(history, key = { "${it.ruleId}/${it.at}" }) { item ->
                            HistoryCard(item, busy,
                                onOpen = { recordRoute = WorkspaceRoute.Record(item.ruleId, item.at); recordShown = true; error = null },
                                onToggleRead = { action { reminders.mark(item, !item.read) } })
                        }
                    }
                }
            }
            WorkspaceTab.Settings -> Box(Modifier.fillMaxSize()) {
                Column(Modifier.widthIn(max = 680.dp).fillMaxWidth().fillMaxHeight()
                    .verticalScroll(rememberScrollState()).padding(PaddingValues(16.dp, 16.dp, 16.dp, 16.dp + floatingHeight)),
                    verticalArrangement = Arrangement.spacedBy(20.dp)) {
                    Text("设置", style = MaterialTheme.typography.headlineSmall)
                    ConnectionSection(view, busy, error) { url, token, label ->
                        action { reminders.configure(url, token, label); alarms.syncAlarms() }
                    }
                    platformSettings()
                }
            }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize().systemBarsPadding()) {
        val side = maxWidth >= 800.dp
        val viewportWidth = maxWidth
        // The navigation stays outside detail routes, so resizing never replaces their state.
        Row(Modifier.fillMaxSize()) {
            if (side) NavigationRail {
                val colors = NavigationRailItemDefaults.colors(
                    selectedIconColor = MaterialTheme.colorScheme.primary, selectedTextColor = MaterialTheme.colorScheme.primary,
                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant, unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    indicatorColor = Color.Transparent
                )
                WorkspaceTab.entries.forEach { dest ->
                    NavigationRailItem(tab == dest, { switchTo(dest) }, icon = { WorkspaceIcon(dest, tab == dest) },
                        label = { Text(dest.label) }, colors = colors)
                }
            }
            Column(Modifier.weight(1f).fillMaxHeight()) {
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    Box(Modifier.fillMaxSize().clipToBounds()) {
                        WorkspaceTab.entries.forEach { page ->
                            key(page) {
                                Box(Modifier.fillMaxSize().then(if (tab == page) Modifier else Modifier
                                    .offset { IntOffset(viewportWidth.roundToPx(), 0) }.clearAndSetSemantics {})) { body(page, side) }
                            }
                        }
                    }
                    if (showFloating) Column(
                        Modifier.align(Alignment.BottomEnd).padding(16.dp),
                        horizontalAlignment = Alignment.End,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        globalFloatingAction?.invoke()
                        if (addRule) Box {
                            FloatingActionButton(onClick = { if (!busy) newMenu = true }, shape = CircleShape) {
                                Icon(addGlyph, contentDescription = "新增规则")
                            }
                            DropdownMenu(expanded = newMenu, onDismissRequest = { newMenu = false }) {
                                DropdownMenuItem(text = { Text("闹钟") }, enabled = alarmStart().isNotBlank(), onClick = { newMenu = false; newAlarm() })
                                DropdownMenuItem(text = { Text("提醒") }, enabled = view.connected, onClick = { newMenu = false; openNotice(null) })
                            }
                        }
                    }
                    SnackbarHost(snackbarHostState, Modifier.align(Alignment.BottomCenter).padding(bottom = if (showFloating) floatingHeight else 0.dp))
                }
                if (!side && !editingRules && !editingRecord) NavigationBar {
                    Row(Modifier.fillMaxWidth().height(64.dp).selectableGroup()) {
                        WorkspaceTab.entries.forEach { dest ->
                            val selected = tab == dest
                            val color by animateColorAsState(
                                if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                animationSpec = tween(220), label = "导航选中色"
                            )
                            Column(Modifier.weight(1f).fillMaxHeight().selectable(
                                selected, interactionSource = null, indication = null, role = Role.Tab, onClick = { switchTo(dest) }),
                                verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                                WorkspaceIcon(dest, selected, color)
                                Text(dest.label, color = color, style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                }
            }
        }
    }
    confirmDelete?.let { remove ->
        AlertDialog(onDismissRequest = { confirmDelete = null }, title = { Text("删除这条规则？") },
            text = { Text("会停止后续安排，已产生的提醒记录不删除。") },
            confirmButton = { TextButton(onClick = { confirmDelete = null; remove() }) { Text("删除") } },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("取消") } })
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable private fun RefreshableList(
    list: LazyListState, enabled: Boolean, refreshing: Boolean, refresh: () -> Unit, content: @Composable () -> Unit
) {
    val state = rememberPullToRefreshState()
    val onRefresh by rememberUpdatedState(refresh)
    // Desktop scrollables don't turn a primary-button drag into nested scroll.
    val mousePull = if (enabled) Modifier.pointerInput(list) {
        val threshold = 80.dp.toPx()
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            if (down.type != PointerType.Mouse || !currentEvent.buttons.isPrimaryPressed || list.canScrollBackward) return@awaitEachGesture
            var pulling = false
            var distance = 0f
            val released = drag(down.id) { change ->
                val displacement = change.position - down.position
                if (!pulling && displacement.y > viewConfiguration.touchSlop && displacement.y > abs(displacement.x)) pulling = true
                if (pulling) {
                    distance = displacement.y
                    change.consume()
                }
            }
            if (released && distance >= threshold) onRefresh()
        }
    } else Modifier
    Box(Modifier.fillMaxSize().then(mousePull)
        .pullToRefresh(isRefreshing = enabled && refreshing, state = state, enabled = enabled, onRefresh = refresh)) {
        content()
        if (enabled) PullToRefreshDefaults.Indicator(state = state, isRefreshing = refreshing, modifier = Modifier.align(Alignment.TopCenter))
    }
}

@Composable
fun SettingRow(title: String, enabled: Boolean = true, onClick: (() -> Unit)? = null, description: String? = null,
    trailingContent: (@Composable () -> Unit)? = null) {
    val modifier = if (onClick != null) Modifier.clickable(enabled = enabled, onClick = onClick) else Modifier
    ListItem(
        headlineContent = { Text(title, color = if (enabled) MaterialTheme.colorScheme.onSurface else inactiveContentColor) },
        supportingContent = description?.let { { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant) } },
        modifier = modifier,
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        trailingContent = trailingContent ?: if (onClick != null && description == null) {
            { Icon(settingsForward, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant) }
        } else null
    )
}

@Composable
fun SettingGroup(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow) {
            Column(content = content)
        }
    }
}

@Composable
fun SettingDivider() {
    HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant)
}

private val settingsForward = materialSymbol("Open setting", "M8.6 16.6 10 18l6-6-6-6-1.4 1.4L13.2 12z")

@Composable private fun ConnectionSection(view: ClientView, busy: Boolean, error: String?, onSave: (String, String, String) -> Unit) {
    val uri = LocalUriHandler.current
    SettingGroup("后端连接") {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(if (view.connected) "已连接 · ${view.device.name}" else "未连接",
                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            if (view.device.id.isNotBlank()) ConnectionFields(view.endpoint, view.device.name, busy, error, onSave)
        }
        SettingDivider()
        SettingRow("查看部署说明", onClick = { uri.openUri("https://github.com/4o4E/Ackbell#部署提醒服务") })
    }
}

internal fun alarmStatus(record: AlarmRecord?, draft: AlarmDraft?, connected: Boolean): String = when {
    draft?.conflict == true -> "编辑冲突 · 保留本机安排"
    draft != null -> if (connected) "本机已修改 · 等待同步" else "本机已保存"
    record == null -> "未保存"
    record.holder != record.rule.executor -> if (record.nextAt == null) "等待旧设备取消 · 无已确认安排" else "等待旧设备取消 · 旧安排仍有效"
    record.failure != null -> "应用失败 · ${record.failure}" + if (record.nextAt == null) " · 暂无有效安排" else ""
    record.consumed -> "本次已结束"
    record.applied == record.revision -> if (record.deleted) "已删除" else "设备已应用"
    else -> "已保存 · 等待设备应用" + if (record.nextAt == null && record.epoch > 1) " · 暂无有效安排" else ""
}

private val historyOrder = compareBy<Item> { it.read }.thenByDescending { it.at }

private val addGlyph = materialSymbol("Add", "M19 13h-6v6h-2v-6H5v-2h6V5h2v6h6v2z")
private const val checklistMarks = "M8 9.2 6.4 7.6l1-1L8 7.2l2-2 1 1zM8 17.2l-1.6-1.6 1-1 .6.6 2-2 1 1zM12 6h5v2h-5zM12 14h5v2h-5z"
private val ruleOutline = materialSymbol("Checklist outline", "M3 2h18v20H3zM5 4v16h14V4z" + checklistMarks, PathFillType.EvenOdd)
private val ruleFilled = materialSymbol("Checklist filled", "M3 2h18v20H3z" + checklistMarks, PathFillType.EvenOdd)
private val recordsOutline = materialSymbol("Records outline", "M20 2H4c-1.1 0-2 .9-2 2v16c0 1.1.9 2 2 2h16c1.1 0 2-.9 2-2V4c0-1.1-.9-2-2-2zM4 4h16v16H4zM7 7h10v2H7zM7 11h10v2H7zM7 15h7v2H7z", PathFillType.EvenOdd)
private val recordsFilled = materialSymbol("Records filled", "M20 2H4c-1.1 0-2 .9-2 2v16c0 1.1.9 2 2 2h16c1.1 0 2-.9 2-2V4c0-1.1-.9-2-2-2zM7 7h10v2H7zM7 11h10v2H7zM7 15h7v2H7z", PathFillType.EvenOdd)
private const val gearPath = "M19.4 13a7.8 7.8 0 0 0 0-2l2-1.5-2-3.5-2.3 1a7 7 0 0 0-1.8-1L15 3h-4l-.4 3a7 7 0 0 0-1.8 1l-2.3-1-2 3.5 2 1.5a7.8 7.8 0 0 0 0 2l-2 1.5 2 3.5 2.3-1a7 7 0 0 0 1.8 1l.4 3h4l.4-3a7 7 0 0 0 1.8-1l2.3 1 2-3.5z"
private val settingsOutline = materialSymbol("Settings outline", gearPath +
    "M17.4 12l-.1 1.8 1.5 1.1-.6 1.1-1.7-.7-2.9 1.6-.3 2.1h-.6l-.3-2.1-2.9-1.6-1.7.7-.6-1.1 1.5-1.1-.1-1.8.1-1.8-1.5-1.1.6-1.1 1.7.7 2.9-1.6.3-2.1h.6l.3 2.1 2.9 1.6 1.7-.7.6 1.1-1.5 1.1z" +
    "M16 12a3 3 0 1 0-6 0 3 3 0 1 0 6 0zM14.5 12a1.5 1.5 0 1 0-3 0 1.5 1.5 0 1 0 3 0z", PathFillType.EvenOdd)
private val settingsFilled = materialSymbol("Settings filled", gearPath + "M16 12a3 3 0 1 0-6 0 3 3 0 1 0 6 0z", PathFillType.EvenOdd)

@Composable private fun WorkspaceIcon(tab: WorkspaceTab, selected: Boolean, color: Color = LocalContentColor.current) = Icon(when (tab) {
    WorkspaceTab.Rules -> if (selected) ruleFilled else ruleOutline
    WorkspaceTab.Records -> if (selected) recordsFilled else recordsOutline
    WorkspaceTab.Settings -> if (selected) settingsFilled else settingsOutline
}, null, tint = color)

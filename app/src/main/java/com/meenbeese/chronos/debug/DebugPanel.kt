package com.meenbeese.chronos.debug

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import chronos.reminders.*
import com.meenbeese.chronos.BuildConfig
import com.meenbeese.chronos.alarm.*
import com.meenbeese.chronos.data.AlarmData
import java.time.LocalDate
import java.time.ZoneId
import java.util.Calendar
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

internal class DebugSandbox private constructor(context: Context) {
    val alarms = AlarmCoordinator.sandbox(context)
    val reminders = SandboxReminders()

    suspend fun fill() {
        val clock = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, 8); set(Calendar.MINUTE, 40) }
        val alarm = AlarmData(id = 1, name = "起床", time = clock, rule = AlarmRule.CHINA_WORKDAY, isVibrate = false)
        alarms.replaceFromBackup(listOf(alarm), emptyList(), emptyList())
        alarms.currentPlans().single().nextBaseDate?.let {
            val end = LocalDate.parse(it).plusDays(2).toString()
            alarms.saveAdjustment(DateAdjustment(alarmId = 1, startDate = it, endDate = end, mode = AdjustmentMode.SHIFT, value = 17))
        }
        reminders.fill()
    }

    suspend fun clear() {
        alarms.replaceFromBackup(emptyList(), emptyList(), emptyList())
        reminders.clear()
    }

    companion object {
        var active by mutableStateOf<DebugSandbox?>(null)
            private set

        suspend fun fill(context: Context) {
            check(BuildConfig.BUILD_TYPE == "debug")
            val sandbox = active ?: DebugSandbox(context)
            sandbox.fill()
            active = sandbox
        }

        fun exit() { active = null }
    }
}

internal class SandboxReminders : ReminderControl {
    private val phone = Device("debug-phone", "测试手机")
    private val pc = Device("debug-pc", "测试电脑")
    private val devices = listOf(phone, pc)
    private val state = MutableStateFlow(ClientView(phone, "本机测试数据", true, 0, emptyList(), devices, emptyList()))
    override val view: kotlinx.coroutines.flow.StateFlow<ClientView> = state

    fun fill() {
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        fun at(day: LocalDate, hour: Int, minute: Int) = day.atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()
        val targets = setOf(phone.id, pc.id)
        val rules = listOf(
            Rule("lunch", "午饭", "午饭时间到了。", at(today, 11, 59), targets = targets),
            Rule("rest", "午休结束", "准备开始下午的安排。", at(today, 13, 40), targets = targets),
            Rule("exercise", "运动", "到运动时间了。", at(today, 17, 25), targets = targets),
            Rule("sleep", "提醒睡觉", "准备休息。", at(today, 23, 50), targets = targets)
        )
        val previous = rules.map { Item(it.id, it.at - 86_400_000, it.title, it.body, it.targets, read = it.id == "lunch") }
        state.value = state.value.copy(version = state.value.version + 1, rules = rules, items = previous)
    }

    fun clear() { state.value = state.value.copy(version = state.value.version + 1, rules = emptyList(), items = emptyList()) }

    override suspend fun configure(endpoint: String, token: String, name: String) {
        error("退出测试模式后才能连接服务")
    }

    override suspend fun sync() { error("测试数据不连接服务") }

    override suspend fun saveRules(version: Long, rules: List<Rule>) {
        val current = state.value
        check(version == current.version) { "规则已变化，请重新打开编辑" }
        validateRules(rules)
        state.value = current.copy(version = version + 1, rules = rules)
    }

    override suspend fun mark(item: Item, read: Boolean) {
        val current = state.value
        val action = Action("", item.ruleId, item.at, item.generation, read)
        state.value = current.copy(items = current.items.map { applyAction(it, action) })
    }
}

internal class DebugPanelState {
    private var taps = 0
    var unlocked by mutableStateOf(false)
        private set
    var visible by mutableStateOf(false)

    fun tapVersion() {
        if (!unlocked && ++taps < 5) return
        unlocked = true
        visible = true
    }
}

@Composable internal fun rememberDebugPanel() = remember { DebugPanelState() }

@Composable
internal fun DebugPanel(state: DebugPanelState, onReturnToSchedule: () -> Unit) {
    if (!state.unlocked) return
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val sandbox = DebugSandbox.active
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    fun runAction(action: suspend () -> Unit) {
        busy = true
        error = null
        scope.launch {
            try { action(); state.visible = false; onReturnToSchedule() }
            catch (failure: CancellationException) { throw failure }
            catch (failure: Exception) { error = failure.message ?: "测试操作失败" }
            finally { busy = false }
        }
    }
    Box(Modifier.fillMaxSize().systemBarsPadding().padding(16.dp), contentAlignment = Alignment.BottomStart) {
        FloatingActionButton(onClick = { state.visible = true }) { Text(if (sandbox == null) "调试" else "测试模式", Modifier.padding(horizontal = 12.dp)) }
    }
    if (state.visible) AlertDialog(
        onDismissRequest = { if (!busy) state.visible = false },
        title = { Text("调试工具") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("仅在当前进程预览；测试数据不触发闹钟、通知或家居任务。")
                Button(onClick = { runAction { DebugSandbox.fill(context) } }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("填充测试数据") }
                OutlinedButton(onClick = { runAction { checkNotNull(sandbox).clear() } }, enabled = !busy && sandbox != null, modifier = Modifier.fillMaxWidth()) { Text("清空测试数据") }
                if (sandbox != null) TextButton(onClick = { runAction { DebugSandbox.exit() } }, enabled = !busy) { Text("退出测试模式") }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = { TextButton(onClick = { state.visible = false }, enabled = !busy) { Text("关闭") } }
    )
}

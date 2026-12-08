package com.meenbeese.chronos.debug

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BugReport
import chronos.reminders.*
import com.meenbeese.chronos.BuildConfig
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.flow.MutableStateFlow

internal class DebugSandbox private constructor() {
    val alarms = SandboxAlarms()
    val reminders = SandboxReminders()

    suspend fun fill() {
        alarms.fill()
        reminders.fill()
    }

    suspend fun clear() {
        alarms.clear()
        reminders.clear()
    }

    companion object {
        var active by mutableStateOf<DebugSandbox?>(null)
            private set

        fun enter() {
            check(BuildConfig.BUILD_TYPE == "debug")
            active = DebugSandbox()
        }

        fun exit() { active = null }
    }
}

internal class SandboxAlarms : SharedAlarmControl {
    private val device = AlarmDevice("debug-phone", "测试手机", listOf(AlarmSound(DEFAULT_ALARM_SOUND, "设备默认铃声")))
    private val state = MutableStateFlow(AlarmView(localDevice = device, devices = listOf(device)))
    override val alarms = state
    private val calendar = AlarmCalendar((2024..2099).toSet(), emptySet(), emptySet())
    suspend fun fill() {
        val rule = AlarmRuleData("debug-wake", device.id, "起床", 520, AlarmRepeat.CHINA_WORKDAY)
        val day = previewAlarm(rule).baseDate
        val adjusted = if (day == null) rule else rule.copy(adjustments = listOf(
            AlarmAdjustment(day, LocalDate.parse(day).plusDays(2).toString(), AlarmChange.SHIFT, 17)))
        clear()
        saveAlarm(AlarmWrite(adjusted, 0))
    }
    fun clear() { state.value = state.value.copy(records = emptyList()) }
    override suspend fun syncAlarms() = Unit
    override suspend fun resolveAlarm(id: String, keepLocal: Boolean) = Unit
    override suspend fun previewAlarm(rule: AlarmRuleData) = AlarmSchedule.next(rule.timing(), rule.adjustments, calendar)
    override suspend fun saveAlarm(write: AlarmWrite) {
        validateAlarmRule(write.rule)
        val record = AlarmRecord(write.rule, write.revision + 1, device.id, deleted = write.deleted,
            applied = write.revision + 1, nextAt = previewAlarm(write.rule).nextAt)
        state.value = state.value.copy(records = state.value.records.filterNot { it.rule.id == write.rule.id } + record)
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

internal class DebugEntryGesture {
    private var taps = 0

    fun tap(): Boolean {
        if (++taps != 5) return false
        taps = 0
        return true
    }
}

@Composable
internal fun DebugActions(onFill: () -> Unit, onClear: () -> Unit, onExit: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        FloatingActionButton(onClick = { open = true }, shape = CircleShape) {
            Icon(Icons.Filled.BugReport, contentDescription = "测试模式")
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text("填充测试数据") }, onClick = { open = false; onFill() })
            DropdownMenuItem(text = { Text("清空测试数据") }, onClick = { open = false; onClear() })
            DropdownMenuItem(text = { Text("退出测试模式") }, onClick = { open = false; onExit() })
        }
    }
}

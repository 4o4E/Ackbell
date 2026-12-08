package chronos.reminders

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

private val keyPattern = Regex("[A-Za-z0-9_-]{1,128}")
fun isAlarmKey(value: String): Boolean = keyPattern.matches(value)


private val bundledCalendar by lazy {
    val text = requireNotNull(AlarmCalendar::class.java.getResourceAsStream("/chinese-days.json")).bufferedReader().use { it.readText() }
    val root = Json.parseToJsonElement(text).jsonObject
    fun dates(name: String) = root.getValue(name).jsonArray.mapTo(mutableSetOf()) { LocalDate.parse(it.jsonPrimitive.content) }
    AlarmCalendar(root.getValue("coverageYears").jsonArray.mapTo(mutableSetOf()) { it.jsonPrimitive.content.toInt() },
        dates("workdays"), dates("holidays"))
}

fun bundledAlarmCalendar(): AlarmCalendar = bundledCalendar
data class AlarmCalendar(val years: Set<Int>, val workdays: Set<LocalDate>, val holidays: Set<LocalDate>)
data class AlarmTiming(val minute: Int, val repeat: AlarmRepeat, val date: LocalDate?, val days: Set<Int>, val enabled: Boolean)

fun AlarmRuleData.timing() = AlarmTiming(minute, repeat, date?.let(LocalDate::parse), days, enabled)

fun validateAlarmRule(rule: AlarmRuleData) {
    require(isAlarmKey(rule.id) && isAlarmKey(rule.executor)) { "闹钟或执行设备无效" }
    require(rule.title.isNotBlank() && rule.title.length <= 250 && rule.minute in 0..1439) { "请填写名称和有效时间" }
    val timing = rule.timing()
    require(timing.repeat != AlarmRepeat.ONCE || timing.date != null) { "请选择一次性闹钟日期" }
    require(rule.days.all { it in 0..6 } && (timing.repeat != AlarmRepeat.WEEKLY || rule.days.isNotEmpty())) { "每周至少选择一天" }
    require(rule.adjustments.size <= 366 && rule.actions.size <= 64) { "日期调整或关联任务过多" }
    for (a in rule.adjustments.sortedBy { it.start }.also { sorted ->
        sorted.zipWithNext { previous, next -> require(previous.end < next.start) { "日期调整与已有区间 ${previous.start} 至 ${previous.end} 重叠" } }
    }) {
        require(!LocalDate.parse(a.end).isBefore(LocalDate.parse(a.start))) { "日期范围无效" }
        require(when (a.mode) {
            AlarmChange.PAUSE -> a.value == 0
            AlarmChange.SHIFT -> a.value in -1439..1439
            AlarmChange.TIME -> a.value in 0..1439
            AlarmChange.INCLUDE, AlarmChange.SKIP -> rule.repeat == AlarmRepeat.WEEKLY && a.start == a.end && a.value == 0
        }) { "日期调整时间无效" }
    }
    require(rule.actions.map { it.action.id }.toSet().size == rule.actions.size && rule.actions.all { it.offset in -1439..1439 }) { "关联任务重复或偏移无效" }
}

/** 归属日始终由平时规则决定，偏移跨午夜也不改变它。 */
object AlarmSchedule {
    fun next(timing: AlarmTiming, adjustments: List<AlarmAdjustment>, calendar: AlarmCalendar,
             now: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()): AlarmPreview {
        if (!timing.enabled || timing.repeat == AlarmRepeat.WEEKLY && timing.days.isEmpty()) return AlarmPreview(null)
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val once = timing.date.takeIf { timing.repeat == AlarmRepeat.ONCE }
        if (timing.repeat == AlarmRepeat.ONCE && (once == null || once.isBefore(today.minusDays(1)))) return AlarmPreview(null)
        var day = once ?: today.minusDays(1)
        var next: Long? = null
        var base: String? = null
        while (true) {
            val change = adjustmentFor(day, adjustments)
            if (change?.mode != AlarmChange.PAUSE) {
                val at = adjustedTime(timing, day, change, zone)
                if (at > now && (next == null || at < next)) {
                    if (timing.repeat == AlarmRepeat.CHINA_WORKDAY && day.year !in calendar.years) {
                        return AlarmPreview(null, problem = "${day.year} 年中国工作日数据尚未收录")
                    }
                    if (runsOn(timing, day, calendar, change)) { next = at; base = day.toString() }
                }
            }
            if (once != null) return AlarmPreview(next, base)
            day = if (change?.mode == AlarmChange.PAUSE) LocalDate.parse(change.end).plusDays(1) else day.plusDays(1)
            if (next != null && day.minusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() > next) return AlarmPreview(next, base)
        }
    }

    fun at(timing: AlarmTiming, day: LocalDate, adjustments: List<AlarmAdjustment>, calendar: AlarmCalendar, zone: ZoneId): Long? {
        if (!timing.enabled) return null
        val change = adjustmentFor(day, adjustments)
        return if (runsOn(timing, day, calendar, change)) adjustedTime(timing, day, change, zone) else null
    }

    private fun runsOn(timing: AlarmTiming, day: LocalDate, calendar: AlarmCalendar, change: AlarmAdjustment?) =
        when (change?.mode) {
            AlarmChange.PAUSE, AlarmChange.SKIP -> false
            AlarmChange.INCLUDE -> timing.repeat == AlarmRepeat.WEEKLY
            else -> matches(timing, day, calendar)
        }

    fun matches(timing: AlarmTiming, day: LocalDate, calendar: AlarmCalendar): Boolean = when (timing.repeat) {
        AlarmRepeat.ONCE -> timing.date == day
        AlarmRepeat.WEEKLY -> day.dayOfWeek.value % 7 in timing.days
        AlarmRepeat.CHINA_WORKDAY -> day.year in calendar.years && day !in calendar.holidays && (day in calendar.workdays || day.dayOfWeek.value <= 5)
    }

    private fun adjustmentFor(day: LocalDate, adjustments: List<AlarmAdjustment>): AlarmAdjustment? {
        val text = day.toString()
        return adjustments.firstOrNull { text >= it.start && text <= it.end }
    }

    private fun adjustedTime(timing: AlarmTiming, day: LocalDate, change: AlarmAdjustment?, zone: ZoneId): Long {
        val minute = when (change?.mode) {
            AlarmChange.TIME -> change.value
            AlarmChange.SHIFT -> timing.minute + change.value
            else -> timing.minute
        }
        return day.atStartOfDay().plusMinutes(minute.toLong()).atZone(zone).toInstant().toEpochMilli()
    }
}

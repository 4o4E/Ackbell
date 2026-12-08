package com.meenbeese.chronos.alarm

import chronos.reminders.AlarmCalendar
import chronos.reminders.AlarmTiming
import chronos.reminders.AlarmSchedule
import chronos.reminders.AlarmAdjustment
import chronos.reminders.AlarmRepeat
import chronos.reminders.AlarmChange
import chronos.reminders.AlarmPreview
import com.meenbeese.chronos.data.AlarmData
import java.time.LocalDate
import java.time.ZoneId

internal typealias HolidayCalendar = AlarmCalendar
internal typealias ScheduleResult = AlarmPreview

/** 仅以基础日判断规则；SHIFT 可跨午夜，但不改变实例所属的基础日期。 */
internal object ScheduleCalculator {
    fun next(alarm: AlarmData, adjustments: List<DateAdjustment>, holidays: HolidayCalendar,
             nowMillis: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()): ScheduleResult =
        AlarmSchedule.next(alarm.timing(zone), adjustments.map { it.shared() }, holidays, nowMillis, zone)

    fun instanceAt(alarm: AlarmData, date: LocalDate, adjustments: List<DateAdjustment>, holidays: HolidayCalendar,
                   zone: ZoneId = ZoneId.systemDefault()): Long? =
        AlarmSchedule.at(alarm.timing(zone), date, adjustments.map { it.shared() }, holidays, zone)

    fun matching(alarm: AlarmData, date: LocalDate, holidays: HolidayCalendar): Boolean =
        AlarmSchedule.matches(alarm.timing(ZoneId.systemDefault()), date, holidays)
}

private fun AlarmData.timing(zone: ZoneId) = AlarmTiming(timeMinute, AlarmRepeat.valueOf(rule.name),
    oneShotDate?.let(LocalDate::parse) ?: time.toInstant().atZone(zone).toLocalDate(),
    days.indices.filterTo(mutableSetOf()) { days[it] }, isEnabled)

internal fun DateAdjustment.shared() = AlarmAdjustment(startDate, endDate, AlarmChange.valueOf(mode.name), value)

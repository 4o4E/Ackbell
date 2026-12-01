package com.meenbeese.chronos.alarm

import com.meenbeese.chronos.data.AlarmData
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

internal data class HolidayCalendar(
    val years: Set<Int>,
    val workdays: Set<LocalDate>,
    val holidays: Set<LocalDate>
)

internal data class ScheduleResult(val nextAt: Long?, val problem: String?, val baseDate: String? = null)

/** 仅以基础日判断规则；SHIFT 可跨午夜，但不改变实例所属的基础日期。 */
internal object ScheduleCalculator {
    fun next(
        alarm: AlarmData,
        adjustments: List<DateAdjustment>,
        holidays: HolidayCalendar,
        nowMillis: Long = System.currentTimeMillis(),
        zone: ZoneId = ZoneId.systemDefault()
    ): ScheduleResult {
        if (!alarm.isEnabled) return ScheduleResult(null, null)
        if (alarm.rule == AlarmRule.WEEKLY && alarm.days.none { it }) return ScheduleResult(null, null)
        val today = LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(nowMillis), zone).toLocalDate()
        val onceDate = alarm.oneShotDate?.let(LocalDate::parse)
            ?: alarm.time.toInstant().atZone(zone).toLocalDate()
        if (alarm.rule == AlarmRule.ONCE && onceDate.isBefore(today.minusDays(1))) {
            return ScheduleResult(null, null)
        }

        var date = if (alarm.rule == AlarmRule.ONCE) onceDate else today.minusDays(1)
        var nextAt: Long? = null
        var nextBaseDate: String? = null
        while (true) {
            if (alarm.rule == AlarmRule.ONCE && date.isAfter(onceDate)) return ScheduleResult(nextAt, null, nextBaseDate)

            val dateText = date.toString()
            val adjustment = adjustments.firstOrNull {
                dateText >= it.startDate && dateText <= it.endDate
            }
            if (adjustment?.mode == AdjustmentMode.PAUSE) {
                date = LocalDate.parse(adjustment.endDate).plusDays(1)
                if (alarm.rule == AlarmRule.ONCE && date.isAfter(onceDate)) return ScheduleResult(nextAt, null, nextBaseDate)
                if (nextAt != null) {
                    val earliestPossible = date.atStartOfDay(zone).toInstant().minusSeconds(1440L * 60)
                    if (earliestPossible.toEpochMilli() > nextAt!!) return ScheduleResult(nextAt, null, nextBaseDate)
                }
                continue
            }

            val at = adjustedAt(alarm, date, adjustment, zone)
            if (alarm.rule == AlarmRule.CHINA_WORKDAY && date.year !in holidays.years) {
                // 未收录年份只有在该日期可能产生更早的未来实例时才阻断排程。
                if (at > nowMillis && (nextAt == null || at < nextAt)) {
                    return ScheduleResult(null, "${date.year} 年中国工作日数据尚未收录")
                }
            } else if (matches(alarm, date, holidays, zone) &&
                at > nowMillis && (nextAt == null || at < nextAt)
            ) {
                nextAt = at
                nextBaseDate = dateText
            }
            if (alarm.rule == AlarmRule.ONCE) return ScheduleResult(nextAt, null, nextBaseDate)

            val nextDate = date.plusDays(1)
            if (nextAt != null) {
                val earliestPossible = nextDate.atStartOfDay(zone).toInstant().minusSeconds(1440L * 60)
                if (earliestPossible.toEpochMilli() > nextAt!!) return ScheduleResult(nextAt, null, nextBaseDate)
            }
            date = nextDate
        }
    }

    fun instanceAt(
        alarm: AlarmData,
        date: LocalDate,
        adjustments: List<DateAdjustment>,
        holidays: HolidayCalendar,
        zone: ZoneId = ZoneId.systemDefault()
    ): Long? {
        if (!alarm.isEnabled || !matches(alarm, date, holidays, zone)) return null
        val dateText = date.toString()
        val adjustment = adjustments.firstOrNull {
            dateText >= it.startDate && dateText <= it.endDate
        }
        if (adjustment?.mode == AdjustmentMode.PAUSE) return null
        return adjustedAt(alarm, date, adjustment, zone)
    }

    private fun adjustedAt(
        alarm: AlarmData,
        date: LocalDate,
        adjustment: DateAdjustment?,
        zone: ZoneId
    ): Long {
        val minute = when (adjustment?.mode) {
            AdjustmentMode.TIME -> adjustment.value
            AdjustmentMode.SHIFT -> alarm.timeMinute + adjustment.value
            else -> alarm.timeMinute
        }
        return date.atStartOfDay().plusMinutes(minute.toLong())
            .atZone(zone).toInstant().toEpochMilli()
    }

    fun matching(alarm: AlarmData, date: LocalDate, holidays: HolidayCalendar): Boolean =
        matches(alarm, date, holidays, ZoneId.systemDefault())

    private fun matches(alarm: AlarmData, date: LocalDate, holidays: HolidayCalendar, zone: ZoneId): Boolean =
        when (alarm.rule) {
            AlarmRule.ONCE -> (alarm.oneShotDate?.let(::parseDate)
                ?: alarm.time.toInstant().atZone(zone).toLocalDate()) == date
            AlarmRule.WEEKLY -> alarm.days.getOrNull(date.dayOfWeek.value % 7) == true
            AlarmRule.CHINA_WORKDAY -> when {
                date.year !in holidays.years -> false
                date in holidays.holidays -> false
                date in holidays.workdays -> true
                else -> date.dayOfWeek.value <= 5
            }
        }

    private fun parseDate(value: String): LocalDate = LocalDate.parse(value)
}

package com.meenbeese.chronos.alarm

import com.meenbeese.chronos.data.AlarmData
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Calendar
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScheduleCalculatorTest {
    private val zone = ZoneOffset.UTC
    private val calendar = HolidayCalendar(
        years = setOf(2026),
        workdays = setOf(LocalDate.parse("2026-01-04")),
        holidays = setOf(LocalDate.parse("2026-01-01"))
    )

    @Test
    fun dateAdjustmentRangesTreatSharedEndpointsAsConflicts() {
        val original = adjustment("2026-11-01", "2026-11-07")
        assertTrue(original.overlaps(adjustment("2026-11-07", "2026-11-09")))
        assertTrue(original.overlaps(adjustment("2026-11-03", "2026-11-04")))
        assertFalse(original.overlaps(adjustment("2026-11-08", "2026-11-09")))
        assertTrue(adjustment("2026-11-05", "2026-11-05").overlaps(original))
    }

    @Test
    fun pausedWeeklyRangeResumesAtNextBaseRuleDate() {
        val alarm = alarm(AlarmRule.WEEKLY, 7 * 60, days = mondayOnly())
        val paused = adjustment("2026-01-05", "2026-01-12", AdjustmentMode.PAUSE)
        val now = Instant.parse("2026-01-05T06:00:00Z").toEpochMilli()

        val result = ScheduleCalculator.next(alarm, listOf(paused), calendar, now, zone)

        assertEquals(Instant.parse("2026-01-19T07:00:00Z").toEpochMilli(), result.nextAt)
        assertNull(result.problem)
    }

    @Test
    fun customCalendarSkipsAnOrdinaryMondayAndAddsOnlyTheSelectedTuesday() {
        val alarm = alarm(AlarmRule.WEEKLY, 7 * 60, days = mondayOnly())
        val exceptions = listOf(
            adjustment("2026-01-05", "2026-01-05", AdjustmentMode.SKIP),
            adjustment("2026-01-06", "2026-01-06", AdjustmentMode.INCLUDE)
        )
        fun instant(value: String) = Instant.parse(value).toEpochMilli()
        assertEquals(instant("2026-01-06T07:00:00Z"), ScheduleCalculator.next(alarm, exceptions, calendar, instant("2026-01-05T06:00:00Z"), zone).nextAt)
        assertEquals(instant("2026-01-12T07:00:00Z"), ScheduleCalculator.next(alarm, exceptions, calendar, instant("2026-01-06T07:00:00Z"), zone).nextAt)
        assertNull(ScheduleCalculator.instanceAt(alarm, LocalDate.parse("2026-01-05"), exceptions, calendar, zone))
        assertEquals(instant("2026-01-06T07:00:00Z"), ScheduleCalculator.instanceAt(alarm, LocalDate.parse("2026-01-06"), exceptions, calendar, zone))
    }

    @Test
    fun timeAdjustmentAppliesWithinInclusiveRangeThenRestoresBaseTime() {
        val alarm = alarm(AlarmRule.WEEKLY, 7 * 60, days = MutableList(7) { true })
        val changed = adjustment("2026-01-05", "2026-01-07", AdjustmentMode.TIME, 8 * 60)

        assertEquals(
            Instant.parse("2026-01-04T07:00:00Z").toEpochMilli(),
            ScheduleCalculator.instanceAt(alarm, LocalDate.parse("2026-01-04"), listOf(changed), calendar, zone)
        )
        assertEquals(
            Instant.parse("2026-01-07T08:00:00Z").toEpochMilli(),
            ScheduleCalculator.instanceAt(alarm, LocalDate.parse("2026-01-07"), listOf(changed), calendar, zone)
        )
        assertEquals(
            Instant.parse("2026-01-08T07:00:00Z").toEpochMilli(),
            ScheduleCalculator.instanceAt(alarm, LocalDate.parse("2026-01-08"), listOf(changed), calendar, zone)
        )
    }

    @Test
    fun makeupSundayIsAChinaWorkday() {
        val alarm = alarm(AlarmRule.CHINA_WORKDAY, 8 * 60)
        val now = Instant.parse("2026-01-03T23:00:00Z").toEpochMilli()

        val result = ScheduleCalculator.next(alarm, emptyList(), calendar, now, zone)

        assertEquals(Instant.parse("2026-01-04T08:00:00Z").toEpochMilli(), result.nextAt)
        assertNull(result.problem)
    }

    @Test
    fun unknownChinaWorkdayYearReturnsActionableProblem() {
        val alarm = alarm(AlarmRule.CHINA_WORKDAY, 8 * 60)
        val now = Instant.parse("2027-01-01T00:00:00Z").toEpochMilli()

        val result = ScheduleCalculator.next(alarm, emptyList(), calendar, now, zone)

        assertNull(result.nextAt)
        assertTrue(result.problem.orEmpty().contains("2027"))
    }

    @Test
    fun shiftAcrossMidnightBelongsToOriginalWeeklyDate() {
        val alarm = alarm(AlarmRule.WEEKLY, 23 * 60 + 50, days = mondayOnly())
        val shift = adjustment("2026-01-05", "2026-01-05", AdjustmentMode.SHIFT, 20)
        val now = Instant.parse("2026-01-05T23:40:00Z").toEpochMilli()

        val result = ScheduleCalculator.next(alarm, listOf(shift), calendar, now, zone)

        assertEquals(Instant.parse("2026-01-06T00:10:00Z").toEpochMilli(), result.nextAt)
        assertEquals("2026-01-05", result.baseDate)
    }

    @Test
    fun nextChoosesEarliestAdjustedInstantAcrossBaseDates() {
        val alarm = alarm(AlarmRule.WEEKLY, 10, days = MutableList(7) { true })
        val adjustments = listOf(
            adjustment("2026-01-05", "2026-01-05", AdjustmentMode.TIME, 23 * 60 + 50),
            adjustment("2026-01-06", "2026-01-06", AdjustmentMode.SHIFT, -30)
        )
        val now = Instant.parse("2026-01-05T23:00:00Z").toEpochMilli()

        val result = ScheduleCalculator.next(alarm, adjustments, calendar, now, zone)

        assertEquals(Instant.parse("2026-01-05T23:40:00Z").toEpochMilli(), result.nextAt)
    }

    @Test
    fun longPauseSkipsDirectlyToFirstWeeklyInstanceAfterEnd() {
        val alarm = alarm(AlarmRule.WEEKLY, 7 * 60, days = mondayOnly())
        val paused = adjustment("2026-01-05", "2038-01-01", AdjustmentMode.PAUSE)
        val now = Instant.parse("2026-01-05T06:00:00Z").toEpochMilli()

        val result = ScheduleCalculator.next(alarm, listOf(paused), calendar, now, zone)

        assertEquals(Instant.parse("2038-01-04T07:00:00Z").toEpochMilli(), result.nextAt)
    }

    @Test
    fun onceAlarmShiftedAcrossMidnightUsesPreviousBaseDate() {
        val alarm = alarm(AlarmRule.ONCE, 23 * 60 + 55).apply {
            oneShotDate = "2026-01-05"
        }
        val shift = adjustment("2026-01-05", "2026-01-05", AdjustmentMode.SHIFT, 10)
        val now = Instant.parse("2026-01-06T00:00:00Z").toEpochMilli()

        val result = ScheduleCalculator.next(alarm, listOf(shift), calendar, now, zone)

        assertEquals(Instant.parse("2026-01-06T00:05:00Z").toEpochMilli(), result.nextAt)
        assertEquals("2026-01-05", result.baseDate)
    }

    @Test
    fun knownYearDoesNotRequireExpiredPreviousYearDates() {
        val result = ScheduleCalculator.next(
            alarm(AlarmRule.CHINA_WORKDAY, 8 * 60), emptyList(), calendar,
            Instant.parse("2026-01-01T06:00:00Z").toEpochMilli(), zone
        )
        assertEquals(Instant.parse("2026-01-02T08:00:00Z").toEpochMilli(), result.nextAt)
        assertNull(result.problem)
    }

    @Test
    fun lastKnownYearWorkdayStillRingsBeforeUnknownYear() {
        val result = ScheduleCalculator.next(
            alarm(AlarmRule.CHINA_WORKDAY, 8 * 60), emptyList(), calendar,
            Instant.parse("2026-12-31T06:00:00Z").toEpochMilli(), zone
        )
        assertEquals(Instant.parse("2026-12-31T08:00:00Z").toEpochMilli(), result.nextAt)
        assertNull(result.problem)
    }

    private fun alarm(rule: AlarmRule, minute: Int, days: MutableList<Boolean> = MutableList(7) { false }) =
        AlarmData(
            id = 1,
            time = Calendar.getInstance(java.util.TimeZone.getTimeZone(zone)).apply {
                set(2026, Calendar.JANUARY, 5, minute / 60, minute % 60, 0)
                set(Calendar.MILLISECOND, 0)
            },
            days = days,
            rule = rule,
            oneShotDate = null
        )

    private fun mondayOnly() = MutableList(7) { it == Calendar.MONDAY - Calendar.SUNDAY }

    private fun adjustment(
        start: String,
        end: String,
        mode: AdjustmentMode = AdjustmentMode.PAUSE,
        value: Int = 0
    ) = DateAdjustment(alarmId = 1, startDate = start, endDate = end, mode = mode, value = value)
}

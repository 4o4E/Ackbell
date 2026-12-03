@file:OptIn(kotlin.time.ExperimentalTime::class)

package chronos.reminders.ui

import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Instant

class ReminderScheduleTest {
    @Test fun editingWithoutChangingTheDisplayedMinutePreservesTheOccurrence() {
        val zone = TimeZone.of("America/New_York")
        val original = Instant.parse("2026-11-01T06:30:49.123Z").toEpochMilliseconds()
        val displayed = LocalDate(2026, 11, 1).atTime(1, 30)
        assertEquals(displayed, localMinute(original, zone))
        assertEquals(original, scheduleMillis(displayed, original, zone))
    }

    @Test fun pickerDateAndLocalTimeStayOnTheUserSelectedDay() {
        val date = LocalDate(2026, 12, 4)
        assertEquals(date, dateFromPicker(dateForPicker(date)))
        val scheduled = scheduleMillis(date.atTime(0, 5), null, TimeZone.of("Asia/Shanghai"))
        assertEquals(Instant.parse("2026-12-03T16:05:00Z").toEpochMilliseconds(), scheduled)
    }

    @Test fun customIntervalPreservesUnitsAndRejectsZeroAndOverflow() {
        assertEquals(7_200_000L, repeatMillis("2", RepeatUnit.Hours))
        assertEquals(1_209_600_000L, repeatMillis("2", RepeatUnit.Weeks))
        assertNull(repeatMillis("0", RepeatUnit.Minutes))
        assertNull(repeatMillis("-1", RepeatUnit.Minutes))
        assertNull(repeatMillis(Long.MAX_VALUE.toString(), RepeatUnit.Weeks))
        assertEquals("每天", formatInterval(86_400_000L))
        assertEquals("每 5 分钟", formatInterval(300_000L))
        assertEquals("每 2 分 3.456 秒", formatInterval(123_456L))
    }
}

package gallery

import java.time.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ActionOffsetTest {
    @Test fun customMinutesFollowTheAlarm() {
        val base = LocalTime.of(8, 40)
        for ((input, expected) in mapOf("-17" to "08:23", "0" to "08:40", "+23" to "09:03", "23" to "09:03",
            "-1439" to "前一天 08:41", "1439" to "次日 08:39")) {
            assertEquals(expected, actionTime(base, requireNotNull(parseActionOffset(input))))
        }
    }

    @Test fun unfinishedOrOutOfRangeInputIsNotAPlan() {
        for (input in listOf("", "-", "+", "-1440", "1440", "1.5", "abc")) assertNull(parseActionOffset(input), input)
    }
}

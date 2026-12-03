@file:OptIn(kotlin.time.ExperimentalTime::class)

package chronos.reminders.ui

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atTime
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

internal enum class RepeatUnit(val label: String, val millis: Long) {
    Minutes("分钟", 60_000), Hours("小时", 3_600_000), Days("天", 86_400_000), Weeks("周", 604_800_000)
}

internal fun repeatMillis(text: String, unit: RepeatUnit): Long? = text.toLongOrNull()
    ?.takeIf { it in 1..Long.MAX_VALUE / unit.millis }
    ?.times(unit.millis)

internal fun formatInterval(millis: Long): String = when (millis) {
    0L -> "不重复"
    RepeatUnit.Days.millis -> "每天"
    RepeatUnit.Weeks.millis -> "每周"
    else -> {
        val exact = RepeatUnit.entries.lastOrNull { millis % it.millis == 0L }
        if (exact != null) "每 ${millis / exact.millis} ${exact.label}"
        else {
            // Fine-grained intervals already stored by older clients or YAML are displayed without rounding.
            val minutes = millis / RepeatUnit.Minutes.millis
            val seconds = millis / 1_000 % 60
            val fraction = (millis % 1_000).toString().padStart(3, '0').trimEnd('0')
            "每 $minutes 分 ${if (fraction.isEmpty()) "$seconds" else "$seconds.$fraction"} 秒"
        }
    }
}

internal fun localMinute(millis: Long, zone: TimeZone): LocalDateTime = Instant.fromEpochMilliseconds(millis)
    .toLocalDateTime(zone).let { it.date.atTime(it.hour, it.minute) }

internal fun scheduleMillis(selected: LocalDateTime, original: Long?, zone: TimeZone): Long =
    // Editing a title or devices must not move the occurrence, even if its source included seconds or a DST fold.
    if (original != null && localMinute(original, zone) == selected) original else selected.toInstant(zone).toEpochMilliseconds()

internal fun dateForPicker(date: LocalDate): Long = date.atTime(0, 0).toInstant(TimeZone.UTC).toEpochMilliseconds()
internal fun dateFromPicker(millis: Long): LocalDate = Instant.fromEpochMilliseconds(millis).toLocalDateTime(TimeZone.UTC).date

internal fun formatDate(date: LocalDate): String = "${date.year}年${date.month.ordinal + 1}月${date.day}日"
internal fun formatClock(hour: Int, minute: Int): String = "${hour.toString().padStart(2, '0')}:${minute.toString().padStart(2, '0')}"

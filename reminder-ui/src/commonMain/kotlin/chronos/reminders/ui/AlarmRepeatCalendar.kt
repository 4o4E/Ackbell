package chronos.reminders.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import chronos.reminders.AlarmAdjustment
import chronos.reminders.AlarmChange
import chronos.reminders.isCalendarException
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlin.time.ExperimentalTime

@OptIn(ExperimentalTime::class)
internal fun nextSingleAlarmDate(minute: Int, now: Long, zone: TimeZone): String {
    val today = localMinute(now, zone).date
    val at = LocalDateTime(today.year, today.month, today.day, minute / 60, minute % 60).toInstant(zone)
    return (if (at.toEpochMilliseconds() > now) today else LocalDate.fromEpochDays(today.toEpochDays() + 1)).toString()
}

@Composable internal fun AlarmRepeatCalendar(days: Set<Int>, adjustments: List<AlarmAdjustment>, today: LocalDate, minute: Int,
    currentMinute: Int, enabled: Boolean, onDays: (Set<Int>) -> Unit, onAdjustments: (List<AlarmAdjustment>) -> Unit) {
    var expanded by remember { mutableStateOf(true) }
    var month by remember(today) { mutableStateOf(LocalDate(today.year, today.month, 1)) }
    val selectedDates = remember(days, adjustments, today, minute, currentMinute) {
        buildList {
            for (n in 0..34) {
                val date = LocalDate.fromEpochDays(today.toEpochDays() + n)
                if (date != today || minute > currentMinute) {
                    if (calendarRings(date, days, adjustments)) add(if (n == 0) "今天" else if (n == 1) "明天" else "${date.monthNumber}月${date.day}日")
                }
                if (size == 5) break
            }
        }
    }
    FormSection {
        Row(Modifier.fillMaxWidth().clickable { expanded = !expanded }.padding(vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text("响铃重复日期", style = MaterialTheme.typography.titleMedium)
                Text(selectedDates.joinToString(" · ").ifEmpty { "近期无响铃日期" },
                    color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall)
            }
            Icon(if (expanded) collapseCalendar else expandCalendar, if (expanded) "收起日期" else "展开日期")
        }
        AnimatedVisibility(expanded) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                WeekdayButtons(days, enabled) { updated ->
                    onDays(updated)
                    onAdjustments(adjustments.filter { item ->
                        !item.mode.isCalendarException || (LocalDate.parse(item.start).dayOfWeek.ordinal.plus(1) % 7 in updated) != (item.mode == AlarmChange.INCLUDE)
                    })
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { month = monthBefore(month) }, enabled = month > LocalDate(today.year, today.month, 1)) {
                        Icon(monthBack, "上个月")
                    }
                    Text("${month.year}年${month.monthNumber}月", style = MaterialTheme.typography.titleSmall)
                    IconButton(onClick = { month = monthAfter(month) }) { Icon(monthForward, "下个月") }
                }
                val end = monthAfter(month)
                val first = month.toEpochDays() - (month.dayOfWeek.ordinal + 1) % 7
                repeat(6) { row ->
                    val rowStart = first + row * 7
                    if (rowStart < end.toEpochDays()) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        repeat(7) { column ->
                            val day = LocalDate.fromEpochDays(rowStart + column)
                            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                                if (day >= month && day < end) {
                                    val key = day.toString()
                                    val change = adjustments.firstOrNull { key >= it.start && key <= it.end }
                                    val active = calendarRings(day, days, adjustments)
                                    val past = day < today || day == today && minute <= currentMinute
                                    val editable = enabled && !past && (change == null || change.mode.isCalendarException)
                                    val scheme = MaterialTheme.colorScheme
                                    Surface(shape = CircleShape,
                                        color = if (active && !past) scheme.primary else scheme.surfaceContainer,
                                        contentColor = if (past) inactiveContentColor else if (active) scheme.onPrimary else scheme.onSurface) {
                                        Box(Modifier.size(36.dp).toggleable(active && !past, editable, role = Role.Checkbox) { rings ->
                                            val remaining = adjustments.filterNot { it.mode.isCalendarException && it.start == key }
                                            val normal = (day.dayOfWeek.ordinal + 1) % 7 in days
                                            onAdjustments(if (rings == normal) remaining else remaining + AlarmAdjustment(key, key,
                                                if (rings) AlarmChange.INCLUDE else AlarmChange.SKIP))
                                        }.semantics { contentDescription = "$key${if (change != null && !change.mode.isCalendarException) " 已有区间调整" else ""}" }, contentAlignment = Alignment.Center) {
                                            Text(day.day.toString(), style = MaterialTheme.typography.bodySmall)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun calendarRings(day: LocalDate, days: Set<Int>, adjustments: List<AlarmAdjustment>): Boolean {
    val date = day.toString()
    return when (adjustments.firstOrNull { date >= it.start && date <= it.end }?.mode) {
        AlarmChange.INCLUDE -> true
        AlarmChange.SKIP, AlarmChange.PAUSE -> false
        else -> (day.dayOfWeek.ordinal + 1) % 7 in days
    }
}

private fun monthAfter(month: LocalDate) = if (month.monthNumber == 12) LocalDate(month.year + 1, 1, 1) else LocalDate(month.year, month.monthNumber + 1, 1)
private fun monthBefore(month: LocalDate) = if (month.monthNumber == 1) LocalDate(month.year - 1, 12, 1) else LocalDate(month.year, month.monthNumber - 1, 1)
private val monthBack = materialSymbol("Back", "M15.4 7.4 14 6l-6 6 6 6 1.4-1.4L10.8 12z")
private val monthForward = materialSymbol("Forward", "M8.6 16.6 10 18l6-6-6-6-1.4 1.4 4.6 4.6z")
private val expandCalendar = materialSymbol("Expand", "M7 9l5 5 5-5z")
private val collapseCalendar = materialSymbol("Collapse", "M7 15l5-5 5 5z")

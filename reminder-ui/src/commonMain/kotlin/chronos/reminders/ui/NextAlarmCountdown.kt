package chronos.reminders.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import chronos.reminders.AlarmView
import chronos.reminders.SharedAlarmControl
import kotlinx.coroutines.delay
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

@OptIn(ExperimentalTime::class)
@Composable internal fun NextAlarmCountdown(view: AlarmView, alarms: SharedAlarmControl, active: Boolean) {
    var remaining by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(view.records, view.drafts, alarms, active) {
        if (!active) return@LaunchedEffect
        // A local draft has already been applied. For other rules, only the last device receipt is authoritative.
        val confirmed = view.records.mapNotNull { record ->
            record.nextAt?.takeIf { record.applied != null && !record.consumed && record.rule.id !in view.drafts }
        }.sorted()
        val local = view.drafts.values.filter { !it.deleted && it.rule.enabled }
        suspend fun nextLocal() = local.mapNotNull { alarms.previewAlarm(it.rule).nextAt }.minOrNull()
        var localAt = nextLocal()
        while (true) {
            val now = Clock.System.now().toEpochMilliseconds()
            if (localAt?.let { it <= now } == true) localAt = nextLocal()
            val remoteAt = confirmed.firstOrNull { it > now }
            val localFuture = localAt?.takeIf { it > now }
            val next = if (localFuture != null && remoteAt != null) minOf(localFuture, remoteAt) else localFuture ?: remoteAt
            if (next == null) {
                remaining = null
                break
            }
            val delta = next - now
            remaining = formatAlarmRemaining(delta)
            // Recompute at the next displayed-minute boundary, or when the last minute expires.
            delay(if (delta < 60_000) delta else delta % 60_000 + 1)
        }
    }
    Text(remaining?.let { "距下次闹钟还有 $it" } ?: "暂无已安排的闹钟",
        color = if (remaining == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary,
        style = MaterialTheme.typography.bodyMedium)
}

internal fun formatAlarmRemaining(millis: Long): String {
    if (millis < 60_000) return "不到 1 分钟"
    val minutes = millis / 60_000
    val hours = minutes / 60
    val days = hours / 24
    return buildString {
        if (days > 0) append("$days 天 ")
        if (hours % 24 > 0) append("${hours % 24} 小时 ")
        if (minutes % 60 > 0) append("${minutes % 60} 分钟")
    }.trimEnd()
}

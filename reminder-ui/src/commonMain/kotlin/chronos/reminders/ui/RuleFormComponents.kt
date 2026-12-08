package chronos.reminders.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

@Composable internal fun FormSection(title: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainer) {
        Column {
            if (title != null) {
                Text(title, Modifier.padding(horizontal = 12.dp, vertical = 8.dp), style = MaterialTheme.typography.titleSmall)
                HorizontalDivider()
            }
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
        }
    }
}

@Composable internal fun FormChoiceRow(label: String, value: String, enabled: Boolean = true, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
        Text(label)
        Spacer(Modifier.weight(1f).widthIn(min = 8.dp))
        Text(value, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable internal fun <T> FormChoiceDialog(title: String, options: List<T>, current: T, label: (T) -> String,
    onDismiss: () -> Unit, onSelect: (T) -> Unit) {
    AlertDialog(onDismissRequest = onDismiss, title = { Text(title) }, text = {
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 280.dp).selectableGroup()) {
            items(options.size) { index ->
                val item = options[index]
                ChoiceOption(label(item), item == current) { onSelect(item) }
                if (index < options.lastIndex) HorizontalDivider()
            }
        }
    }, confirmButton = { TextButton(onClick = onDismiss) { Text("取消") } })
}

@Composable private fun ChoiceOption(text: String, selected: Boolean, choose: () -> Unit) {
    ListItem(headlineContent = { Text(text) }, leadingContent = { RadioButton(selected, onClick = null) },
        colors = ListItemDefaults.colors(containerColor = androidx.compose.ui.graphics.Color.Transparent),
        modifier = Modifier.selectable(selected, role = Role.RadioButton, onClick = choose))
}

@Composable internal fun CompactTimeRow(value: Int, change: (Int) -> Unit, enabled: Boolean = true) {
    var open by remember { mutableStateOf(false) }
    FormChoiceRow("时间", alarmTime(value), enabled) { open = true }
    if (open) CompactTimeDialog(value, { open = false }) { change(it); open = false }
}

@Composable internal fun CompactTimeDialog(initial: Int, dismiss: () -> Unit, confirm: (Int) -> Unit) {
    var hour by remember(initial) { mutableIntStateOf(initial / 60) }
    var minute by remember(initial) { mutableIntStateOf(initial % 60) }
    AlertDialog(onDismissRequest = dismiss, title = { Text("选择时间") }, text = {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TimeColumn("小时", 24, hour, { hour = it }, Modifier.weight(1f))
            TimeColumn("分钟", 60, minute, { minute = it }, Modifier.weight(1f))
        }
    }, confirmButton = { TextButton(onClick = { confirm(hour * 60 + minute) }) { Text("确认时间") } },
        dismissButton = { TextButton(onClick = dismiss) { Text("取消") } })
}

@Composable private fun TimeColumn(unit: String, count: Int, selected: Int, choose: (Int) -> Unit, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(unit, style = MaterialTheme.typography.titleSmall)
        Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            LazyColumn(Modifier.height(144.dp).selectableGroup(), state = rememberLazyListState((selected - 1).coerceAtLeast(0))) {
                items(count) { n ->
                    val label = n.toString().padStart(2, '0')
                    Text(label, color = if (n == selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.fillMaxWidth().selectable(n == selected, role = Role.RadioButton, onClick = { choose(n) })
                            .semantics { contentDescription = "$label $unit" }.padding(horizontal = 12.dp, vertical = 12.dp))
                }
            }
        }
    }
}

@OptIn(ExperimentalTime::class)
@Composable internal fun FormSchedulePreview(kind: String, next: (Long) -> Long?, problem: String? = null) {
    var now by remember { mutableLongStateOf(Clock.System.now().toEpochMilliseconds()) }
    val at = next(now)
    LaunchedEffect(at) {
        while (true) {
            val current = Clock.System.now().toEpochMilliseconds()
            now = current
            val delta = (at ?: break) - current
            if (delta <= 0) break
            delay(if (delta < 60_000) delta else delta % 60_000 + 1)
        }
    }
    FormSection {
        val delta = at?.minus(now)
        Text(problem ?: if (delta != null && delta > 0) "距下次${kind}还有 ${formatAlarmRemaining(delta)}" else "暂无下次$kind",
            style = MaterialTheme.typography.titleSmall, color = if (problem == null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
    }
}

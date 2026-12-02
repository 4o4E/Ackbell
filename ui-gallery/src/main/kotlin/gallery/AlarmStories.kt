package gallery

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import gallery.resources.Res
import gallery.resources.volume_off
import org.jetbrains.compose.resources.painterResource
import java.time.LocalTime
import java.time.format.DateTimeFormatter

private val clockFormat = DateTimeFormatter.ofPattern("HH:mm")
private fun LocalTime.clock() = format(clockFormat)

internal fun actionTime(base: LocalTime, offset: Int): String {
    val minutes = base.hour * 60 + base.minute + offset
    val day = when { minutes < 0 -> "前一天 "; minutes >= 24 * 60 -> "次日 "; else -> "" }
    return day + base.plusMinutes(offset.toLong()).clock()
}

internal fun parseActionOffset(text: String) = text.toIntOrNull()?.takeIf { it in -1439..1439 }

// State belongs to the exhibit; no credential, clock or HA action leaves this process.
internal class AlarmPrototype {
    var rule by mutableStateOf("工作日")
    var days by mutableStateOf(listOf("一", "二", "三", "四", "五"))
    var dateMillis by mutableLongStateOf(java.time.LocalDate.of(2026,12,3).toEpochDay()*86_400_000L)
    var sound by mutableStateOf("系统闹钟铃声")
    var vibrate by mutableStateOf(true)
    var base by mutableStateOf(LocalTime.of(8, 40))
    var offsetMinutes by mutableIntStateOf(-5)
    var linked by mutableStateOf(true)
    var endpoint by mutableStateOf("")
    var device by mutableStateOf("手机")
}

@Composable private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Surface(shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
            content()
        }
    }
}

@Composable private fun Segments(options: List<String>, active: String, select: (String) -> Unit) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        options.forEachIndexed { i, option ->
            SegmentedButton(selected = active == option, onClick = { select(option) },
                shape = SegmentedButtonDefaults.itemShape(i, options.size)) { Text(option) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable internal fun AlarmEditorStory(p: AlarmPrototype, saved: () -> Unit) {
    val clock = rememberTimePickerState(p.base.hour, p.base.minute, is24Hour = true)
    var rule by remember { mutableStateOf(p.rule) }
    val days = remember { mutableStateListOf<String>().apply { addAll(p.days) } }
    val date = rememberDatePickerState(initialSelectedDateMillis = p.dateMillis)
    var calendar by remember { mutableStateOf(false) }
    var sound by remember { mutableStateOf(p.sound) }
    var picking by remember { mutableStateOf(false) }
    var vibrate by remember { mutableStateOf(p.vibrate) }
    var linked by remember { mutableStateOf(p.linked) }
    var offsetText by remember { mutableStateOf(p.offsetMinutes.toString()) }
    val offset = parseActionOffset(offsetText)
    val time = LocalTime.of(clock.hour, clock.minute)
    Section("响铃时间") { TimePicker(clock, Modifier.align(Alignment.CenterHorizontally), layoutType = TimePickerLayoutType.Vertical) }
    Section("重复") {
        Segments(listOf("一次性", "每周", "工作日"), rule) { rule = it }
        if (rule == "每周") FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            listOf("一","二","三","四","五","六","日").forEach { d -> FilterChip(d in days, { if (d in days) days.remove(d) else days.add(d) }, { Text(d) }) }
        }
        if (rule == "一次性") TextButton(onClick = { calendar = true }) { Text("日期　${java.time.LocalDate.ofEpochDay(date.selectedDateMillis!! / 86_400_000L)}") }
    }
    Section("声音与振动") {
        ListItem(headlineContent = { Text("铃声") }, supportingContent = { Text(sound) }, modifier = Modifier.clickable { picking = true }, trailingContent = {
            IconButton(onClick = { sound = "无铃声" }, enabled = sound != "无铃声") { Icon(painterResource(Res.drawable.volume_off), "设为无铃声", Modifier.size(24.dp)) }
        })
        ListItem(headlineContent = { Text("振动") }, trailingContent = { Switch(vibrate, { vibrate = it }) })
    }
    Section("关联动作") {
        ListItem(headlineContent = { Text("书房电脑开机") }, supportingContent = { Text("后端提供的动作") }, trailingContent = { Checkbox(linked, { linked = it }) })
        if (linked) {
            OutlinedTextField(offsetText, { offsetText = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                label = { Text("相对响铃时间") }, suffix = { Text("分钟") }, isError = offset == null,
                supportingText = { Text(if (offset == null) "请输入 -1439 至 1439 的整数" else "负数提前，正数延后，0 表示同时") })
            if (offset != null) Text("计划开机　${actionTime(time, offset)}")
        }
    }
    Button(onClick = {
        p.base=time; p.linked=linked; if (linked) p.offsetMinutes=requireNotNull(offset); p.sound=sound; p.vibrate=vibrate
        p.rule=rule; p.days=days.toList(); p.dateMillis=date.selectedDateMillis ?: p.dateMillis
        saved()
    }, enabled = (rule != "每周" || days.isNotEmpty()) && (!linked || offset != null), modifier = Modifier.fillMaxWidth()) { Text("保存并预览联动") }
    if (picking) SimpleChoices("选择铃声", listOf("系统闹钟铃声", "晨光", "无铃声"), { picking=false }) { sound=it; picking=false }
    if (calendar) DatePickerDialog(onDismissRequest={calendar=false}, confirmButton={TextButton({calendar=false}){Text("完成")}}){ DatePicker(date) }
}

@Composable private fun SimpleChoices(title: String, items: List<String>, close: () -> Unit, choose: (String) -> Unit) {
    AlertDialog(onDismissRequest=close, title={Text(title)}, text={Column { items.forEach { TextButton({choose(it)}) { Text(it) } } }}, confirmButton={TextButton(close){Text("取消")}})
}

@Composable internal fun SettingsStory(p: AlarmPrototype) {
    var editing by remember { mutableStateOf(false) }
    Section("服务连接") {
        ListItem(headlineContent = { Text("Ackbell 服务") }, supportingContent = { Text(p.endpoint.ifEmpty { "未配置" }) }, trailingContent={TextButton({editing=true}) { Text(if(p.endpoint.isEmpty()) "配置" else "修改") }})
        if (p.endpoint.isNotEmpty()) Text("设备名称　${p.device}")
    }
    Section("闹钟与通知权限") { for (row in listOf("系统通知", "精确闹钟", "锁屏响铃")) ListItem(headlineContent={Text(row)}, trailingContent={ Text("已允许",color=MaterialTheme.colorScheme.primary) }) }
    Section("备份与恢复") { ListItem(headlineContent={Text("导出闹钟")}, supportingContent={Text("闹钟、日期调整和关联动作")}); HorizontalDivider(); ListItem(headlineContent={Text("从备份恢复")}, supportingContent={Text("替换本机闹钟")}) }
    if (editing) {
        var url by remember { mutableStateOf(p.endpoint) }; var token by remember { mutableStateOf("") }; var name by remember { mutableStateOf(p.device) }
        val valid=runCatching { val u=java.net.URI(url); u.scheme in listOf("http","https") && !u.host.isNullOrBlank() }.getOrDefault(false)
        AlertDialog(onDismissRequest={editing=false},title={Text("连接 Ackbell 服务")},text={Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
            OutlinedTextField(url,{url=it},label={Text("后端地址")},singleLine=true); OutlinedTextField(token,{token=it},label={Text("访问令牌")},visualTransformation=PasswordVisualTransformation(),singleLine=true); OutlinedTextField(name,{name=it},label={Text("设备名称")},singleLine=true)
        }},confirmButton={TextButton({p.endpoint=url; p.device=name; editing=false},enabled=valid && name.isNotBlank() && token.isNotBlank()){Text("保存示例")}},dismissButton={TextButton({editing=false}){Text("取消")}})
    }
}

@Composable internal fun LateWakeStory(p: AlarmPrototype) {
    var network by remember { mutableStateOf("在线") }; var localDelay by remember { mutableIntStateOf(0) }; var remoteDelay by remember { mutableIntStateOf(0) }
    val applied = localDelay == remoteDelay
    Section("明天 · 起床闹钟") { Text(p.base.plusMinutes(localDelay.toLong()).clock(), style=MaterialTheme.typography.displayMedium); Text("平时 ${p.base.clock()}"); Button({ localDelay=if(localDelay==0) 10 else 0; if(network=="在线") remoteDelay=localDelay }) { Text(if(localDelay==0) "仅明天推迟 10 分钟" else "恢复平时时间") } }
    Section("后端安排") { Text(if(applied) "已同步" else "本机已保存 · 待同步",style=MaterialTheme.typography.titleLarge); Text(if(p.linked) "书房电脑开机　${actionTime(p.base.plusMinutes(remoteDelay.toLong()), p.offsetMinutes)}" else "未关联家居动作"); if(!applied) Text("后端仍按上次保存的时间执行。") }
    Section("展厅条件") { Segments(listOf("在线", "离线"),network) { network=it; if(it=="在线") remoteDelay=localDelay }; Text("此处仅预览规则同步，不连接设备。") }
}

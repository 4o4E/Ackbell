package chronos.reminders.ui

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.platform.PlatformContext
import androidx.compose.ui.scene.CanvasLayersComposeScene
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsOwner
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.IntSize
import chronos.reminders.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlin.test.*
import kotlin.time.Clock
import kotlin.time.Instant
import kotlin.time.ExperimentalTime
@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class, ExperimentalTime::class)
class RuleWorkspaceTest {
    @Test fun backendConnectionIsOnlyInSettingsAndKeepsItsDraftWhenResized() = Harness().use { h ->
        h.render()
        assertTrue(setOf("规则", "记录", "设置").all(h::visible))
        assertFalse(h.visible("后端地址"))
        h.click("设置")
        assertTrue(h.visible("后端地址"))
        h.enterText("http://localhost:8080")
        h.scene.size = IntSize(1000, 700); h.render()
        assertTrue(h.visible("http://localhost:8080"))
        assertTrue(h.visible("通知权限"))
        assertEquals(h.bounds("通知权限").left, h.bounds("版本号").left)
        assertFalse(h.visible("返回设置"))
        h.click("规则")
        assertFalse(h.visible("后端地址"))
    }

    @Test fun bottomTabDoesNotDrawPressFeedbackAndFadesItsSelectionColor() = Harness().use { h ->
        h.render()
        val tab = h.bounds("记录")
        val idle = h.colorsIn(tab)
        h.pointer(PointerEventType.Press, tab.center)
        h.render()
        assertEquals(idle, h.colorsIn(tab))
        h.pointer(PointerEventType.Release, tab.center)
        h.render(frames = 5)
        val transitioning = h.colorsIn(tab)
        assertNotEquals(idle, transitioning)
        h.render()
        assertNotEquals(transitioning, h.colorsIn(tab))
    }

    @Test fun recordsCanBeMarkedAndReopenedDirectlyFromTheList() = Harness().use { h ->
        h.render()
        h.click("记录")
        h.click("标记已读")
        assertFalse(h.textContains("测试设备"))
        assertTrue(h.control.view.value.items.single().read)
        assertFalse(h.visible("午饭到了"))
        h.click("取消已读")
        assertFalse(h.control.view.value.items.single().read)
        assertFalse(h.visible("午饭到了"))
        h.click("午饭")
        assertTrue(h.visible("午饭到了"))
        assertFalse(h.control.view.value.items.single().read)
    }

    @Test fun openingFromSystemNotificationDoesNotMarkRead() = Harness().use { h ->
        h.request.value = WorkspaceRequest(1, reminder = "lunch" to 1_800_000_000_000L)
        h.render()
        assertTrue(h.visible("午饭到了"))
        assertFalse(h.control.view.value.items.single().read)
        h.click("标记已读")
        assertTrue(h.control.view.value.items.single().read)
        h.click("取消已读")
        assertFalse(h.control.view.value.items.single().read)
    }

    @Test fun narrowingAndWideningTheAlarmEditorKeepsTheUnsavedName() = Harness().use { h ->
        val device = AlarmDevice("p", "平板", listOf(AlarmSound(DEFAULT_ALARM_SOUND, "默认")))
        h.alarmControl.alarms.value = AlarmView(devices = listOf(device), localDevice = device)
        h.request.value = WorkspaceRequest(1, createAlarm = true)
        h.render()
        h.enterText("工作日起床")
        h.scene.size = IntSize(1000, 700); h.render()
        assertTrue(h.visible("工作日起床"))
        h.scene.size = IntSize(600, 700); h.render()
        assertTrue(h.visible("工作日起床"))
    }

    @Test fun newAlarmSelectsCustomWeekdaysAndCompactTimeWithoutExposingEditOnlyOptions() = Harness().use { h ->
        h.alarmControl.addLocalDevice()
        h.request.value = WorkspaceRequest(1, alarmMinute = 520, createAlarm = true)
        h.render()
        assertTrue(h.textContains("距下次闹钟还有"))
        assertFalse(h.visible("启用闹钟") || h.visible("添加日期调整"))
        h.enterText("周末起床")
        h.click("自定义")
        assertEquals(1, "日一二三四五六".map { h.bounds("周$it").top }.distinct().size)
        h.click("周日"); h.click("周六")
        h.click("时间")
        h.click("09 小时"); h.click("41 分钟"); h.click("确认时间")
        h.click("保存")
        val saved = requireNotNull(h.alarmControl.lastSaved)
        assertEquals(AlarmRepeat.WEEKLY, saved.rule.repeat)
        assertEquals(setOf(0, 6), saved.rule.days)
        assertEquals(9 * 60 + 41, saved.rule.minute)
        assertTrue(saved.rule.enabled)
        assertTrue(saved.rule.adjustments.isEmpty())
    }

    @Test fun customCalendarSavesOnlyChangesToTheWeeklyPattern() = Harness().use { h ->
        val today = localMinute(Clock.System.now().toEpochMilliseconds(), TimeZone.currentSystemDefault()).date
        val nextMonth = if (today.monthNumber == 12) LocalDate(today.year + 1, 1, 1) else LocalDate(today.year, today.monthNumber + 1, 1)
        val skip = LocalDate.fromEpochDays(nextMonth.toEpochDays() + 3)
        val add = LocalDate.fromEpochDays(skip.toEpochDays() + 1)
        val weeklyDay = (skip.dayOfWeek.ordinal + 1) % 7
        h.alarmControl.addLocalDevice()
        h.scene.size = IntSize(600, 920)
        h.request.value = WorkspaceRequest(1, alarmMinute = 520, createAlarm = true)
        h.render()
        h.enterText("例外排班")
        h.click("自定义")
        h.click("周${"日一二三四五六"[weeklyDay]}")
        h.click("下个月")
        h.click(skip.toString()); h.click(add.toString())
        h.click("保存")
        val saved = requireNotNull(h.alarmControl.lastSaved)
        assertEquals(setOf(weeklyDay), saved.rule.days)
        assertEquals(listOf(
            AlarmAdjustment(skip.toString(), skip.toString(), AlarmChange.SKIP),
            AlarmAdjustment(add.toString(), add.toString(), AlarmChange.INCLUDE)
        ), saved.rule.adjustments)
    }

    @Test fun oneShotUsesTheUpcomingClockTimeAndCanBeArmedAgainAfterRinging() = Harness().use { h ->
        fun dateAt(time: String) = nextSingleAlarmDate(8 * 60, Instant.parse(time).toEpochMilliseconds(), TimeZone.UTC)
        assertEquals("2026-12-31", dateAt("2026-12-31T07:59:59Z"))
        assertEquals("2027-01-01", dateAt("2026-12-31T08:00:00Z"))
        h.alarmControl.addLocalDevice()
        val oneShot = AlarmRuleData("wake", "p", "起床", 8 * 60, AlarmRepeat.ONCE, "2025-01-01")
        val view = h.alarmControl.alarms.value
        h.alarmControl.alarms.value = view.copy(records = listOf(AlarmRecord(oneShot, 1, "p", applied = 1, consumed = true)))
        h.render()
        h.click("起床 启用")
        val saved = requireNotNull(h.alarmControl.lastSaved)
        assertTrue(saved.rule.enabled)
        assertNotEquals(oneShot.date, saved.rule.date)
        h.click("起床")
        assertTrue(h.visible("响一次"))
        assertFalse(h.textContains("日期："))
    }

    @Test fun alarmVibrationAndSilentSoundAreSelectedInDialogsAndSaved() = Harness().use { h ->
        h.alarmControl.addLocalDevice()
        h.request.value = WorkspaceRequest(1, alarmMinute = 520, createAlarm = true)
        h.scene.size = IntSize(600, 920)
        h.render()
        h.enterText("静音闹钟")
        h.click("铃声"); h.click("无铃声")
        h.click("振动"); h.click("关闭振动")
        h.click("保存")
        val saved = requireNotNull(h.alarmControl.lastSaved)
        assertNull(saved.rule.sound)
        assertFalse(saved.rule.vibrate)
    }

    @Test fun reminderEditorShowsNextReminderAboveTheFormAndUsesTheCompactPicker() = Harness().use { h ->
        val later = Clock.System.now().toEpochMilliseconds() + 7_200_000L
        h.control.view.value = h.control.view.value.copy(connected = true,
            rules = listOf(Rule("later", "午饭提醒", "", later, targets = setOf("p"))))
        h.render()
        h.click("午饭提醒")
        assertTrue(h.textContains("距下次提醒还有"))
        h.click("时间")
        assertTrue(h.visible("小时") && h.visible("分钟"))
        h.click("确认时间")
        assertTrue(h.textContains("距下次提醒还有"))
    }

    @Test fun locallyDeletedAlarmStopsShowingBeforeTheBackendConfirms() = Harness().use { h ->
        val rule = AlarmRuleData("wake", "p", "起床", 520, AlarmRepeat.CHINA_WORKDAY)
        val old = AlarmView(records = listOf(AlarmRecord(rule, 1, "p", applied = 1)))
        h.alarmControl.alarms.value = old
        h.render()
        assertTrue(h.visible("起床"))
        h.alarmControl.alarms.value = old.copy(drafts = mapOf(rule.id to AlarmDraft(rule, 1, deleted = true)))
        h.render()
        assertFalse(h.visible("起床"))
    }

    @Test fun countdownUsesAppliedAlarmsAndHidesDeviceNamesFromRules() = Harness().use { h ->
        val now = Clock.System.now().toEpochMilliseconds()
        val phone = AlarmDevice("p", "卧室平板", emptyList())
        val wake = AlarmRuleData("wake", phone.id, "起床", 520, AlarmRepeat.CHINA_WORKDAY)
        val confirmed = AlarmRecord(wake, 2, phone.id, applied = 1, nextAt = now + 90_000)
        h.alarmControl.alarms.value = AlarmView(records = listOf(
            AlarmRecord(wake.copy(id = "pending"), 1, phone.id, nextAt = now + 1_000),
            confirmed
        ), devices = listOf(phone))
        h.control.view.value = h.control.view.value.copy(
            devices = listOf(Device("p", "卧室平板")), rules = listOf(Rule("plain", "普通提醒", "", now + 1_000, 0, setOf("p")))
        )
        h.render()
        assertTrue(h.visible("距下次闹钟还有 1 分钟"))
        assertTrue(h.visible("起床") && h.visible("普通提醒"))
        assertFalse(h.textContains("卧室平板"))
        h.alarmControl.alarms.value = h.alarmControl.alarms.value.copy(drafts = mapOf(
            wake.id to AlarmDraft(wake.copy(enabled = false), confirmed.revision)
        ))
        h.render()
        assertTrue(h.visible("暂无已安排的闹钟"))
    }

    @Test fun unreadRecordsComeFirstAndReopenedRecordsReturnToTheUnreadGroup() = Harness().use { h ->
        val initial = h.control.view.value.items.single()
        val newer = initial.copy(ruleId = "latest", title = "较新的已读", at = initial.at + 60_000, read = true)
        h.control.view.value = h.control.view.value.copy(items = listOf(newer, initial))
        h.render()
        h.click("记录")
        assertTrue(h.bounds("午饭").top < h.bounds(newer.title).top)
        h.click("取消已读")
        assertTrue(h.bounds(newer.title).top < h.bounds("午饭").top)
    }

    @Test fun enabledRuleIconsUseDistinctAccentsAndDisabledRulesUseGrayInBothThemes() = Harness().use { h ->
        val wake = AlarmRuleData("wake", "p", "起床", 520, AlarmRepeat.CHINA_WORKDAY)
        h.alarmControl.alarms.value = AlarmView(records = listOf(
            AlarmRecord(wake, 1, "p", applied = 1),
            AlarmRecord(wake.copy(id = "off", title = "停用闹钟", enabled = false), 1, "p", applied = 1)
        ))
        h.control.view.value = h.control.view.value.copy(
            rules = listOf(Rule("notice", "午饭提醒", "", 1_800_000_000_000, 0, setOf("p")))
        )
        for (dark in listOf(false, true)) {
            h.dark.value = dark; h.render()
            val alarms = h.iconBounds("闹钟")
            assertEquals(2, alarms.size)
            val activeAlarm = h.colorsIn(alarms[0])
            val inactiveAlarm = h.colorsIn(alarms[1])
            val reminder = h.colorsIn(h.iconBounds("提醒").single())
            assertTrue((activeAlarm - inactiveAlarm - reminder).isNotEmpty())
            assertTrue((reminder - activeAlarm - inactiveAlarm).isNotEmpty())
            assertTrue(inactiveAlarm.any { it.red == it.green && it.green == it.blue })
            assertEquals(16f, alarms[0].width)
        }
    }

    @Test fun darkModePaintsTheWorkspaceBehindItsContent() = Harness().use { h ->
        h.render()
        val light = h.surfacePixel()
        h.dark.value = true
        h.render()
        val dark = h.surfacePixel()
        assertTrue(light.red > .8f && dark.red < .2f)
        assertEquals(1f, dark.alpha)
    }

    @Test fun floatingActionsAreStackedAboveTheNavigationAndDebugStaysAvailableAcrossTabs() = Harness().use { h ->
        h.control.view.value = h.control.view.value.copy(connected = true)
        h.debug.value = true
        h.render()
        for (width in listOf(600, 1000)) {
            h.scene.size = IntSize(width, 700); h.render()
            val add = h.bounds("新增规则")
            val debug = h.bounds("测试模式")
            assertTrue(add.left > width * .5f && debug.left > width * .5f)
            assertTrue(debug.bottom < add.top)
            assertEquals(add.width, add.height)
            assertFalse(h.hasText("新增规则"))
            assertFalse(h.hasText("测试模式"))
            if (width == 600) assertTrue(add.bottom < h.bounds("设置").top)
            h.click("设置")
            assertTrue(h.visible("测试模式"))
            assertFalse(h.visible("新增规则"))
            h.click("规则")
        }
        h.click("新增规则")
        assertTrue(h.visible("提醒"))
    }

    @Test fun touchAndMousePullRefreshTheOpenListOnlyWhenConnected() = Harness().use { h ->
        h.render()
        h.pull(PointerType.Touch)
        assertFalse(h.visible("刚拉取的规则 1"))
        h.control.view.value = h.control.view.value.copy(connected = true)
        h.render()
        h.pull(PointerType.Touch)
        assertTrue(h.visible("刚拉取的规则 1"))
        h.scene.size = IntSize(1000, 700); h.render()
        h.click("记录")
        h.pull(PointerType.Mouse)
        assertTrue(h.visible("刚拉取的记录 2"))
        assertFalse(h.visible("刚拉取的规则 2"))
    }

    private class Harness : AutoCloseable {
        val request = mutableStateOf<WorkspaceRequest?>(null)
        val control = TestReminders()
        val alarmControl = TestAlarmControl()
        private val owners = mutableListOf<SemanticsOwner>()
        val dark = mutableStateOf(false)
        val debug = mutableStateOf(false)
        private val viewport = mutableStateOf(IntSize(600, 700))
        private val platform = object : PlatformContext by PlatformContext.Empty {
            override val windowInfo = object : WindowInfo {
                override val isWindowFocused: Boolean get() = true
                override val containerSize: IntSize get() = viewport.value
            }
            override val semanticsOwnerListener = object : PlatformContext.SemanticsOwnerListener {
                override fun onSemanticsOwnerAppended(semanticsOwner: SemanticsOwner) { owners += semanticsOwner }
                override fun onSemanticsOwnerRemoved(semanticsOwner: SemanticsOwner) { owners -= semanticsOwner }
                override fun onSemanticsChange(semanticsOwner: SemanticsOwner) = Unit
                override fun onLayoutChange(semanticsOwner: SemanticsOwner, semanticsNodeId: Int) = Unit
            }
        }
        val scene = CanvasLayersComposeScene(size = IntSize(600, 700), coroutineContext = Dispatchers.Unconfined, platformContext = platform)
        private val bitmap = ImageBitmap(1000, 920)
        private val canvas = Canvas(bitmap)
        private var time = 0L
        init {
            scene.setContent {
                AckbellTheme(dark.value) {
                    RuleWorkspace(control, alarmControl, request.value, globalFloatingAction = if (debug.value) {
                        {
                            FloatingActionButton(onClick = {}, shape = CircleShape) {
                                Icon(materialSymbol("Test", "M4 4h16v16H4z"), contentDescription = "测试模式")
                            }
                        }
                    } else null) {
                        SettingGroup("通知") { SettingRow("通知权限", onClick = {}) }
                        SettingGroup("其他") { SettingRow("版本号", description = "1.0.1 · Debug", onClick = {}) }
                    }
                }
            }
        }
        fun render(frames: Int = 24) {
            viewport.value = requireNotNull(scene.size)
            repeat(frames) { time += 16_000_000; scene.render(canvas, time) }
        }
        fun pointer(event: PointerEventType, position: Offset) {
            scene.sendPointerEvent(event, position, type = PointerType.Touch, timeMillis = time / 1_000_000,
                buttons = PointerButtons(isPrimaryPressed = event == PointerEventType.Press), button = PointerButton.Primary)
        }
        private fun nodes() = owners.asSequence().flatMap { owner -> walk(owner.rootSemanticsNode) }.filter {
            val box = it.boundsInRoot
            val width = requireNotNull(scene.size).width
            box.width > 0 && box.height > 0 && box.left >= 0 && box.left < width
        }
        private fun walk(node: SemanticsNode): Sequence<SemanticsNode> = sequence { yield(node); node.children.forEach { yieldAll(walk(it)) } }
        private fun SemanticsNode.labels(): List<String> = config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
            config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() +
            listOfNotNull(config.getOrNull(SemanticsProperties.EditableText)?.text)
        fun visible(label: String) = nodes().any { label in it.labels() }
        fun hasText(label: String) = nodes().any { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == label } }
        fun textContains(value: String) = nodes().any { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { value in it.text } }
        fun bounds(label: String) = nodes().firstOrNull { label in it.labels() }?.boundsInRoot
            ?: error("找不到 $label（窗口 ${scene.size}）：${nodes().map { it.labels() to it.boundsInRoot }.toList()}")
        fun iconBounds(label: String) = owners.asSequence().flatMap { walk(it.unmergedRootSemanticsNode) }
            .filter { it.config.getOrNull(SemanticsProperties.ContentDescription) == listOf(label) }
            .map { it.boundsInRoot }.filter { it.width > 0 && it.height > 0 }.toList()
        fun colorsIn(rect: androidx.compose.ui.geometry.Rect): Set<androidx.compose.ui.graphics.Color> {
            val pixels = bitmap.toPixelMap(rect.left.toInt(), rect.top.toInt(), rect.width.toInt(), rect.height.toInt())
            return buildSet { for (y in 0 until pixels.height) for (x in 0 until pixels.width) add(pixels[x, y]) }
        }
        fun surfacePixel() = bitmap.toPixelMap(startX = 300, startY = 300, width = 1, height = 1)[0, 0]
        fun pull(type: PointerType) {
            val pressed = PointerButtons(isPrimaryPressed = true)
            scene.sendPointerEvent(PointerEventType.Press, Offset(180f, 115f), type = type, buttons = pressed, button = PointerButton.Primary)
            for (y in 145..415 step 30) {
                scene.sendPointerEvent(PointerEventType.Move, Offset(180f, y.toFloat()), type = type, buttons = pressed)
            }
            scene.sendPointerEvent(PointerEventType.Release, Offset(180f, 415f), type = type, button = PointerButton.Primary)
            render()
        }
        fun click(label: String) {
            val button = nodes().firstOrNull { label in it.labels() && it.config.getOrNull(SemanticsActions.OnClick) != null }
                ?: error("找不到操作 $label，当前可见：${nodes().flatMap { it.labels().asSequence() }.toList()}")
            assertTrue(requireNotNull(button.config[SemanticsActions.OnClick].action).invoke()); render()
        }
        fun enterText(value: String) {
            val field = nodes().first { it.config.getOrNull(SemanticsActions.SetText) != null }
            assertTrue(requireNotNull(field.config[SemanticsActions.SetText].action).invoke(AnnotatedString(value))); render()
        }
        override fun close() { scene.close() }
    }

    private class TestReminders : ReminderControl {
        override val view = MutableStateFlow(ClientView(Device("p", "测试设备"), "", false, 0, emptyList(), emptyList(),
            listOf(Item("lunch", 1_800_000_000_000L, "午饭", "午饭到了", setOf("p")))))
        override suspend fun mark(item: Item, read: Boolean) {
            view.value = view.value.copy(items = view.value.items.map { if (it.ruleId == item.ruleId && it.at == item.at) it.copy(read = read) else it })
        }
        override suspend fun configure(endpoint: String, token: String, name: String): Unit = error("此测试不连接服务")
        override suspend fun saveRules(version: Long, rules: List<Rule>): Unit = error("此测试不修改规则")
        private var refreshCount = 0
        override suspend fun sync() {
            val number = ++refreshCount
            view.value = view.value.copy(
                rules = listOf(Rule("fresh", "刚拉取的规则 $number", "", 1_800_000_000_000L, 0, setOf("p"))),
                items = listOf(Item("fresh", 1_800_000_000_000L, "刚拉取的记录 $number", "", setOf("p")))
            )
        }
    }
    private class TestAlarmControl : SharedAlarmControl {
        override val alarms = MutableStateFlow(AlarmView())
        override suspend fun syncAlarms() = Unit
        var lastSaved: AlarmWrite? = null
        fun addLocalDevice() {
            val device = AlarmDevice("p", "平板", listOf(AlarmSound(DEFAULT_ALARM_SOUND, "默认")))
            alarms.value = AlarmView(devices = listOf(device), localDevice = device)
        }
        override suspend fun saveAlarm(write: AlarmWrite) { lastSaved = write }
        override suspend fun resolveAlarm(id: String, keepLocal: Boolean): Unit = error("此测试没有冲突")
        override suspend fun previewAlarm(rule: AlarmRuleData) = AlarmPreview(Clock.System.now().toEpochMilliseconds() + 150_000L)
    }
}

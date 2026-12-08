package chronos.reminders.desktop

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import chronos.reminders.ui.AckbellTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowState
import androidx.compose.ui.window.application
import chronos.reminders.Item
import chronos.reminders.ReminderClient
import chronos.reminders.ReleasePlatform
import chronos.reminders.ui.RuleWorkspace
import chronos.reminders.ui.WorkspaceRequest
import chronos.reminders.ui.SettingRow
import chronos.reminders.ui.SettingGroup
import chronos.reminders.ui.rememberAppUpdate
import androidx.compose.material3.Switch
import java.awt.Color
import java.awt.Font
import java.awt.MouseInfo
import java.awt.RenderingHints
import java.awt.SystemTray
import java.awt.TrayIcon
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.image.BufferedImage
import java.io.File
import java.nio.file.Path
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption
import java.util.Base64
import kotlinx.serialization.json.Json
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import javax.swing.JCheckBoxMenuItem
import javax.swing.JDialog
import javax.swing.JMenuItem
import javax.swing.JPopupMenu
import javax.swing.event.PopupMenuEvent
import javax.swing.event.PopupMenuListener
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.decodeFromString

fun main(args: Array<String>) {
    val initialActivation = parseActivation(args)
    val dataDirectory = desktopDataDirectory()
    val instanceLock = acquireInstanceLock(dataDirectory)
    if (instanceLock == null) {
        val event = initialActivation ?: if (args.contains("--background")) null else BridgeEvent("open")
        if (event != null && !DesktopInstanceServer.forward(event))
            System.err.println("无法将请求路由到运行中的 Ackbell 提醒实例")
        return
    }
    application {
        val pendingSync = androidx.compose.runtime.remember { Channel<Unit>(Channel.CONFLATED) }
        val client = androidx.compose.runtime.remember { desktopClient { pendingSync.trySend(Unit) } }
        val mainScope = androidx.compose.runtime.rememberCoroutineScope()
        val visible = androidx.compose.runtime.remember {
            androidx.compose.runtime.mutableStateOf(!args.contains("--background") || initialActivation != null)
        }
        val openItem = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<Pair<String, Long>?>(null) }
        val openSequence = androidx.compose.runtime.remember { androidx.compose.runtime.mutableIntStateOf(0) }
        val autoStart = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
        val openWindowRequest = androidx.compose.runtime.remember { androidx.compose.runtime.mutableIntStateOf(0) }
        val runtimeError = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<String?>(null) }
        val launcher = launcherPath()
        val allowAutoStart = !File(launcher).name.lowercase().let { it == "java.exe" || it == "javaw.exe" }
        val windowState = androidx.compose.runtime.remember { WindowState(size = DpSize(960.dp, 640.dp)) }
        val showWindow: () -> Unit = {
            visible.value = true
            windowState.isMinimized = false
            openWindowRequest.intValue++
        }
        val handleUiEvent: (BridgeEvent) -> Unit = androidx.compose.runtime.remember(client, mainScope) {
            { event: BridgeEvent ->
                mainScope.launch {
                    when (event.kind) {
                        "open" -> showWindow()
                        "activated" -> {
                            val identity = parseIdentity(event.key)
                            if (identity != null) {
                                val current = client.find(identity.first, identity.second)
                                if (event.action == "read") {
                                    if (current != null && !current.read && current.generation == event.generation) {
                                        try {
                                            client.mark(current, true)
                                        } catch (error: CancellationException) {
                                            throw error
                                        } catch (error: Exception) {
                                            runtimeError.value = "无法标记提醒已读：${error.message}"
                                        }
                                    }
                                } else if (event.action == "open" && current != null) {
                                    openItem.value = identity
                                    openSequence.intValue++
                                    showWindow()
                                }
                            }
                        }
                        "autostart" -> {
                            autoStart.value = event.action == "enabled"
                        }
                        "error" -> {
                            runtimeError.value = event.message ?: "桌面提醒运行失败"
                        }
                    }
                }
            }
        }
        val runtime = androidx.compose.runtime.remember(client) {
            DesktopRuntime(client, launcher, pendingSync, handleUiEvent)
        }
        val instanceServer = androidx.compose.runtime.remember(handleUiEvent) {
            DesktopInstanceServer { event ->
                mainScope.launch {
                    try {
                        runtime.awaitLoaded()
                        handleUiEvent(event)
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        runtimeError.value = "桌面提醒启动中无法处理请求：${error.message ?: error::class.simpleName}"
                    }
                }
            }
        }
        androidx.compose.runtime.DisposableEffect(runtime, instanceServer) {
            instanceServer.start()
            val tray = if (SystemTray.isSupported()) {
                DesktopTray(
                    onOpen = showWindow,
                    onExit = { exitApplication() },
                    allowAutoStart = allowAutoStart,
                    isAutoStart = { autoStart.value },
                    setAutoStart = { runtime.setAutoStart(it) }
                ).also {
                    it.install()
                }
            } else null
            runtime.start(initialActivation)
            onDispose {
                tray?.remove()
                instanceServer.stop()
                runtime.stop()
                instanceLock.release()
            }
        }

        Window(
            onCloseRequest = { visible.value = false },
            title = "Ackbell 提醒",
            state = windowState,
            visible = visible.value
        ) {
            LaunchedEffect(openWindowRequest.intValue, visible.value) {
                if (visible.value && openWindowRequest.intValue != 0) {
                    window.toFront()
                    window.requestFocus()
                }
            }
            AckbellTheme {
                val version = androidx.compose.runtime.remember {
                    checkNotNull(object {}.javaClass.getResource("/ackbell-version.txt")).readText().trim()
                }
                val appPath = androidx.compose.runtime.remember(launcher) { Path.of(launcher).toAbsolutePath().normalize() }
                val packaged = androidx.compose.runtime.remember(appPath) { appPath.fileName.toString() == "Ackbell.exe" && isPackagedInstall(appPath.parent) }
                val updates = rememberAppUpdate(version, ReleasePlatform.Windows)
                Column(Modifier.fillMaxSize()) {
                    runtimeError.value?.let { Text(it, Modifier.padding(12.dp)) }
                    RuleWorkspace(client, client.alarmRemote,
                        openItem.value?.let { WorkspaceRequest(openSequence.intValue.toLong(), reminder = it) },
                        onRefresh = runtime::syncNow) {
                        SettingGroup("Windows") {
                            SettingRow("登录时静默启动",
                                trailingContent = { Switch(autoStart.value, { runtime.setAutoStart(it) }, enabled = allowAutoStart) })
                        }
                        SettingGroup("版本与更新") {
                            SettingRow("版本号", description = version)
                            if (packaged) updates.Rows { asset, progress ->
                                prepareWindowsUpdate(appPath, asset, progress)
                                exitApplication()
                            }
                        }
                    }
                }
            }
        }
    }
}

private class DesktopRuntime(
    private val client: ReminderClient,
    private val launcher: String,
    private val pendingSync: Channel<Unit>,
    private val onEvent: (BridgeEvent) -> Unit
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val bridge = NotificationBridge(scope, ::handleEvent)
    private val reconcileLock = Mutex()
    private val syncLock = Mutex()
    private val displayed = mutableMapOf<String, Item>()
    private val loaded = CompletableDeferred<Unit>()
    private var loop:Job?=null

    fun start(initialActivation: BridgeEvent?) {
        loop = scope.launch {
            try {
                client.load()
                client.alarmRemote.loadAlarms()
                loaded.complete(Unit)
                bridge.start(launcher)
                initialActivation?.let(::handleEvent)
                client.tick()
                syncQuietly()
                reconcile()
                launch {
                    for (signal in pendingSync) syncQuietly()
                }
                var lastSync = System.currentTimeMillis()
                while (isActive) {
                    if (!bridge.isRunning()) {
                        bridge.start(launcher)
                        displayed.clear()
                    }
                    client.tick()
                    reconcile()
                    val now = System.currentTimeMillis()
                    if (now - lastSync >= SYNC_INTERVAL) {
                        syncQuietly()
                        lastSync = now
                        reconcile()
                    }
                    delay(RECONCILE_INTERVAL)
                }
            } catch (error: CancellationException) {
                if (!loaded.isCompleted) loaded.cancel(error)
                throw error
            } catch (error: Exception) {
                onEvent(BridgeEvent("error", message = error.message ?: error::class.simpleName))
                loaded.completeExceptionally(error)
            }
        }
    }
    suspend fun awaitLoaded() {
        loaded.await()
    }

    private fun handleEvent(event: BridgeEvent) {
        when (event.kind) {
            "tracked" -> scope.launch {
                val id = parseIdentity(event.key) ?: return@launch
                reconcileLock.withLock {
                    val item = client.find(id.first, id.second)
                    if (item == null || item.read || client.view.value.device.id !in item.targets)
                        bridge.removeKey(requireNotNull(event.key), event.generation)
                    else if (item.generation == event.generation)
                        displayed.putIfAbsent(requireNotNull(event.key), item)
                }
            }
            "dismissed" -> scope.launch {
                val identity = parseIdentity(event.key) ?: return@launch
                reconcileLock.withLock {
                    val current = client.find(identity.first, identity.second) ?: return@withLock
                    if (!current.read && current.generation == event.generation &&
                        current.targets.contains(client.view.value.device.id)) {
                        bridge.show(current, update = true)
                        displayed[NotificationBridge.identity(current.ruleId, current.at)] = current
                    }
                }
            }
            "resume" -> scope.launch {
                try {
                    client.tick()
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    onEvent(BridgeEvent("error", message = "本地调度失败：${error.message ?: error::class.simpleName}"))
                }
                syncQuietly()
                reconcile()
            }
            else -> onEvent(event)
        }
    }

    suspend fun syncNow() = syncLock.withLock {
        client.sync()
        client.alarmRemote.syncAlarms()
    }

    private suspend fun syncQuietly() {
        try {
            syncNow()
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            // 离线时保留本地调度与通知，客户端继续按其同步状态处理重试。
        }
    }

    private suspend fun reconcile() = reconcileLock.withLock {
        val visibleItems = client.visible().associateBy { NotificationBridge.identity(it.ruleId, it.at) }
        for ((identity, old) in displayed.toMap()) {
            if (identity !in visibleItems) {
                bridge.remove(old)
                displayed.remove(identity)
            }
        }
        for ((identity, item) in visibleItems) {
            val old = displayed[identity]
            if (old == null || old.generation != item.generation || old.title != item.title || old.body != item.body) {
                bridge.show(item, update = old != null)
                displayed[identity] = item
            }
        }
    }

    fun setAutoStart(enabled: Boolean) = bridge.setAutoStart(enabled, launcher)

    fun stop() {
        loop?.cancel()
        runBlocking { bridge.stop() }
        scope.cancel()
    }

    companion object {
        private const val RECONCILE_INTERVAL = 1_000L
        private const val SYNC_INTERVAL = 60_000L
    }
}

private class DesktopTray(
    private val onOpen: () -> Unit,
    private val onExit: () -> Unit,
    private val allowAutoStart: Boolean,
    private val isAutoStart: () -> Boolean,
    private val setAutoStart: (Boolean) -> Unit
) {
    private var trayIcon: TrayIcon? = null
    private var menuOwner: JDialog? = null

    fun install() {
        if (!SystemTray.isSupported()) return
        val owner = JDialog().apply {
            isUndecorated = true
            isAlwaysOnTop = true
            setSize(0, 0)
        }
        menuOwner = owner
        val menu = JPopupMenu().apply { isLightWeightPopupEnabled = false }
        val open = JMenuItem("打开 Ackbell 提醒").apply { addActionListener { onOpen() } }
        val startup = JCheckBoxMenuItem("登录时静默启动").apply {
            isEnabled = allowAutoStart
            addActionListener { setAutoStart(isSelected) }
        }
        val exit = JMenuItem("退出").apply { addActionListener { onExit() } }
        // The Windows AWT popup uses legacy text drawing; Swing uses Java2D's Unicode renderer.
        val labels = open.text + startup.text + exit.text
        val chinese = Font("Microsoft YaHei UI", Font.PLAIN, open.font.size)
        if (chinese.canDisplayUpTo(labels) == -1) listOf(open, startup, exit).forEach { it.font = chinese }
        menu.add(open)
        menu.add(startup)
        menu.addSeparator()
        menu.add(exit)
        menu.addPopupMenuListener(object : PopupMenuListener {
            override fun popupMenuWillBecomeVisible(event: PopupMenuEvent) { startup.isSelected = isAutoStart() }
            override fun popupMenuWillBecomeInvisible(event: PopupMenuEvent) { owner.isVisible = false }
            override fun popupMenuCanceled(event: PopupMenuEvent) { owner.isVisible = false }
        })
        trayIcon = TrayIcon(createTrayImage(), "Ackbell 提醒").apply {
            isImageAutoSize = true
            addActionListener { onOpen() }
            addMouseListener(object : MouseAdapter() {
                override fun mouseReleased(event: MouseEvent) {
                    if (!event.isPopupTrigger && event.button != MouseEvent.BUTTON3) return
                    val pointer = MouseInfo.getPointerInfo()
                    val screen = pointer.device.defaultConfiguration.bounds
                    val size = menu.preferredSize
                    val x = (pointer.location.x - size.width).coerceAtLeast(screen.x)
                    val y = (pointer.location.y - size.height).coerceAtLeast(screen.y)
                    owner.setLocation(x, y)
                    owner.isVisible = true
                    menu.show(owner, 0, 0)
                }
            })
        }
        SystemTray.getSystemTray().add(trayIcon)
    }

    fun remove() {
        trayIcon?.let { SystemTray.getSystemTray().remove(it) }
        trayIcon = null
        menuOwner?.dispose()
        menuOwner = null
    }
    private fun createTrayImage(): BufferedImage = BufferedImage(32, 32, BufferedImage.TYPE_INT_ARGB).also { image ->
        val graphics = image.createGraphics()
        try {
            graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            graphics.color = Color(0x37, 0x80, 0xD8)
            graphics.fillOval(2, 2, 28, 28)
            graphics.color = Color.WHITE
            graphics.fillRoundRect(10, 8, 12, 17, 3, 3)
            graphics.fillOval(8, 23, 16, 4)
            graphics.fillOval(14, 28, 4, 3)
        } finally { graphics.dispose() }
    }
}

private fun launcherPath(): String =
    System.getenv("CHRONOS_LAUNCHER")
        ?: System.getProperty("jpackage.app-path")
        ?: ProcessHandle.current().info().command().orElseThrow { IllegalStateException("无法定位 Ackbell 桌面启动器") }

private fun parseActivation(args: Array<String>): BridgeEvent? {
    val index = args.indexOf("--toast-activation")
    if (index < 0 || index + 1 >= args.size) return null
    return runCatching {
        val bytes = Base64.getDecoder().decode(args[index + 1])
        Json.decodeFromString<BridgeEvent>(bytes.decodeToString())
    }.getOrNull()
}

private fun parseIdentity(key: String?): Pair<String, Long>? {
    if (key == null) return null
    val separator = key.lastIndexOf('|')
    if (separator <= 0) return null
    val at = key.substring(separator + 1).toLongOrNull() ?: return null
    return key.substring(0, separator) to at
}
private data class RunningInstanceLock(private val channel: FileChannel, private val lock: java.nio.channels.FileLock) {
    fun release() {
        runCatching { lock.release() }
        runCatching { channel.close() }
    }
}

private fun acquireInstanceLock(directory: File): RunningInstanceLock? {
    val channel = FileChannel.open(
        File(directory, "desktop-instance.lock").toPath(),
        StandardOpenOption.CREATE, StandardOpenOption.WRITE
    )
    return try {
        channel.tryLock()?.let { RunningInstanceLock(channel, it) } ?: run {
            channel.close()
            null
        }
    } catch (_: java.nio.channels.OverlappingFileLockException) {
        channel.close()
        null
    }
}

package chronos.reminders.desktop

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import chronos.reminders.ui.AckbellTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowState
import androidx.compose.ui.window.application
import chronos.reminders.Item
import chronos.reminders.ReminderClient
import chronos.reminders.ui.ReminderScreen
import java.awt.CheckboxMenuItem
import java.awt.Color
import java.awt.MenuItem
import java.awt.PopupMenu
import java.awt.RenderingHints
import java.awt.SystemTray
import java.awt.TrayIcon
import java.awt.image.BufferedImage
import java.io.File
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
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
        val client = androidx.compose.runtime.remember { desktopClient() }
        val mainScope = androidx.compose.runtime.rememberCoroutineScope()
        val visible = androidx.compose.runtime.remember {
            androidx.compose.runtime.mutableStateOf(!args.contains("--background") || initialActivation != null)
        }
        val openItem = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<Pair<String, Long>?>(null) }
        val openSequence = androidx.compose.runtime.remember { androidx.compose.runtime.mutableIntStateOf(0) }
        val autoStart = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
        val openWindowRequest = androidx.compose.runtime.remember { androidx.compose.runtime.mutableIntStateOf(0) }
        val runtimeError = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<String?>(null) }
        val trayState = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<DesktopTray?>(null) }
        val launcher = launcherPath()
        val allowAutoStart = !File(launcher).name.lowercase().let { it == "java.exe" || it == "javaw.exe" }
        val windowState = androidx.compose.runtime.remember { WindowState() }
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
                            trayState.value?.setAutoStartState(autoStart.value)
                        }
                        "error" -> {
                            runtimeError.value = event.message ?: "桌面提醒运行失败"
                        }
                    }
                }
            }
        }
        val runtime = androidx.compose.runtime.remember(client) {
            DesktopRuntime(client, launcher, handleUiEvent)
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
                    trayState.value = it
                    it.install()
                }
            } else null
            runtime.start(initialActivation)
            onDispose {
                trayState.value = null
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
                Column(Modifier.fillMaxSize()) {
                    key(openSequence.intValue) {
                        ReminderScreen(control = client, openItem = openItem.value)
                    }
                    runtimeError.value?.let { Text(it, Modifier.padding(12.dp)) }
                }
            }
        }
    }
}

private class DesktopRuntime(
    private val client: ReminderClient,
    private val launcher: String,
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
                loaded.complete(Unit)
                bridge.start(launcher)
                initialActivation?.let(::handleEvent)
                client.tick()
                syncQuietly()
                reconcile()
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

    private suspend fun syncQuietly() = syncLock.withLock {
        try {
            client.sync()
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
    private var startupItem: CheckboxMenuItem? = null

    fun install() {
        if (!SystemTray.isSupported()) return
        val popup = PopupMenu()
        popup.add(MenuItem("打开 Ackbell 提醒").apply { addActionListener { onOpen() } })
        startupItem = CheckboxMenuItem("登录时静默启动", isAutoStart()).apply {
            isEnabled = allowAutoStart
            addItemListener { setAutoStart(state) }
        }
        popup.add(startupItem)
        popup.addSeparator()
        popup.add(MenuItem("退出").apply { addActionListener { onExit() } })
        trayIcon = TrayIcon(createTrayImage(), "Ackbell 提醒", popup).apply {
            isImageAutoSize = true
            addActionListener { onOpen() }
        }
        SystemTray.getSystemTray().add(trayIcon)
    }

    fun remove() {
        trayIcon?.let { SystemTray.getSystemTray().remove(it) }
        trayIcon = null
    }
    fun setAutoStartState(enabled: Boolean) {
        java.awt.EventQueue.invokeLater { startupItem?.state = enabled }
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

package chronos.reminders.desktop

import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.zip.ZipInputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json

@Serializable
internal data class BridgeCommand(
    val cmd: String,
    val key: String? = null,
    val generation: Long = 0,
    val title: String? = null,
    val body: String? = null,
    val update: Boolean = false,
    val enabled: Boolean = false,
    val launcher: String? = null
)

@Serializable
internal data class BridgeEvent(
    val kind: String,
    val action: String? = null,
    val key: String? = null,
    val generation: Long = 0,
    val message: String? = null
)

/** 通过标准输入/输出驱动用户会话中的原生 Windows Toast 组件。 */
internal class NotificationBridge(
    private val scope: CoroutineScope,
    private val onEvent: (BridgeEvent) -> Unit
) {
    private val json = Json { ignoreUnknownKeys = true }
    private var process: Process? = null
    private var writer: BufferedWriter? = null
    private var readerJob: Job? = null
    private val writeLock = Any()

    suspend fun start(launcher: String) {
        if (process?.isAlive == true) return
        val executable = extractBridge()
        val builder = ProcessBuilder(
            executable.absolutePath,
            "--bridge", "--launcher", launcher
        ).redirectError(ProcessBuilder.Redirect.DISCARD)
        builder.environment()["CHRONOS_DATA_DIR"] = desktopDataDirectory().absolutePath
        val child = builder.start()
        process = child
        writer = BufferedWriter(OutputStreamWriter(child.outputStream, Charsets.UTF_8))
        readerJob = scope.launch(Dispatchers.IO) {
            BufferedReader(InputStreamReader(child.inputStream, Charsets.UTF_8)).useLines { lines ->
                lines.forEach { line ->
                    runCatching { json.decodeFromString<BridgeEvent>(line) }
                        .onSuccess(onEvent)
                        .onFailure { onEvent(BridgeEvent("error", message = it::class.simpleName)) }
                }
            }
        }
        send(BridgeCommand("status"))
    }
    fun isRunning(): Boolean = process?.isAlive == true


    fun show(item: chronos.reminders.Item, update: Boolean) {
        send(BridgeCommand(
            cmd = "show",
            key = identity(item.ruleId, item.at),
            generation = item.generation,
            title = item.title,
            body = item.body,
            update = update
        ))
    }

    fun remove(item: chronos.reminders.Item) {
        removeKey(identity(item.ruleId, item.at), item.generation)
    }

    fun removeKey(key:String,generation:Long) {
        send(BridgeCommand("remove", key, generation))
    }

    fun setAutoStart(enabled: Boolean, launcher: String) {
        send(BridgeCommand("autostart", enabled = enabled, launcher = launcher))
    }

    private fun send(command: BridgeCommand) {
        synchronized(writeLock) {
            val target = writer ?: return
            try {
                target.write(json.encodeToString(BridgeCommand.serializer(), command))
                target.newLine()
                target.flush()
            } catch (_: Exception) {
                onEvent(BridgeEvent("error", message = "NativeBridgeUnavailable"))
            }
        }
    }

    suspend fun stop() {
        send(BridgeCommand("shutdown"))
        readerJob?.let { job ->
            val finished = scope.launch { job.join() }
            kotlinx.coroutines.withTimeoutOrNull(2_000) { finished.join() }
            if (finished.isActive) finished.cancelAndJoin()
        }
        val child = process
        if (child?.isAlive == true) {
            delay(250)
            child.destroy()
            if (!child.waitFor(1, java.util.concurrent.TimeUnit.SECONDS)) child.destroyForcibly()
        }
        writer = null
        process = null
    }

    private fun extractBridge(): File {
        val base = File(desktopDataDirectory(), "native")
        val executable = File(base, "ChronosToastBridge.exe")
        val versionFile = File(base, "bridge.version")
        if (executable.isFile && versionFile.isFile && versionFile.readText() == NATIVE_VERSION) return executable
        check(base.mkdirs() || base.isDirectory) { "无法创建原生通知目录" }
        val resource = requireNotNull(javaClass.getResourceAsStream("/native/ChronosToastBridge.zip")) { "安装包缺少Windows原生通知组件" }
        val temp = Files.createTempFile(base.toPath(), "bridge-", ".exe")
        try {
            ZipInputStream(resource).use { zip ->
                var entry = zip.nextEntry
                while (entry != null && entry.name != executable.name) entry = zip.nextEntry
                check(entry != null) { "原生通知程序缺失" }
                Files.copy(zip, temp, StandardCopyOption.REPLACE_EXISTING)
            }
            Files.move(temp, executable.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            versionFile.writeText(NATIVE_VERSION)
        } finally { Files.deleteIfExists(temp) }
        return executable
    }

    companion object {
        private const val NATIVE_VERSION = "1.0.3"
        fun identity(ruleId: String, at: Long) = "$ruleId|$at"
    }
}

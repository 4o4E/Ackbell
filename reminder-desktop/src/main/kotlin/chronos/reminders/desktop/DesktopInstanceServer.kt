package chronos.reminders.desktop

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Base64
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
private data class ForwardEnvelope(val token: String, val event: BridgeEvent)

internal class DesktopInstanceServer(private val onEvent: (BridgeEvent) -> Unit) {
    private val scope = CoroutineScope(Dispatchers.IO)
    private val server = ServerSocket()
    private val token = ByteArray(32).also(SecureRandom()::nextBytes).let {
        Base64.getUrlEncoder().withoutPadding().encodeToString(it)
    }
    private val endpoint = File(desktopDataDirectory(), "desktop-instance.endpoint")
    private var acceptJob: Job? = null
    private var boundPort: Int? = null

    fun start() {
        check(!server.isClosed && !server.isBound) { "桌面实例路由已启动" }
        endpoint.parentFile?.let { check(it.mkdirs() || it.isDirectory) { "无法创建实例路由目录" } }
        server.bind(InetSocketAddress(InetAddress.getLoopbackAddress(), 0))
        boundPort = server.localPort
        val temporary = File(endpoint.parentFile, endpoint.name + ".tmp")
        temporary.writeText("$boundPort\n$token\n", Charsets.UTF_8)
        Files.move(temporary.toPath(), endpoint.toPath(), StandardCopyOption.REPLACE_EXISTING)
        acceptJob = scope.launch {
            while (isActive) {
                val client = try {
                    server.accept()
                } catch (error: java.net.SocketException) {
                    if (!isActive) break
                    throw error
                }
                client.use { socket ->
                    try {
                        receive(socket)
                    } catch (error: java.io.IOException) {
                        System.err.println("桌面实例路由请求失败：${error::class.simpleName}")
                    }
                }
            }
        }
    }

    private fun receive(socket: Socket) {
        socket.soTimeout = 2_000
        val input = DataInputStream(socket.getInputStream())
        val output = DataOutputStream(socket.getOutputStream())
        val envelope = try {
            json.decodeFromString<ForwardEnvelope>(input.readUTF())
        } catch (error: Exception) {
            System.err.println("拒绝无法解析的桌面实例请求：${error::class.simpleName}")
            output.writeUTF("rejected")
            output.flush()
            return
        }
        val expected = token.toByteArray(Charsets.US_ASCII)
        val actual = envelope.token.toByteArray(Charsets.US_ASCII)
        if (!MessageDigest.isEqual(expected, actual)) {
            output.writeUTF("rejected")
            output.flush()
            return
        }
        output.writeUTF("accepted")
        output.flush()
        onEvent(envelope.event)
    }

    fun stop() {
        acceptJob?.cancel()
        scope.cancel()
        server.close()
        val published = if (endpoint.isFile) endpoint.readText(Charsets.UTF_8) else null
        if (published == "${boundPort}\n$token\n" && !endpoint.delete())
            System.err.println("无法清理桌面实例路由文件")
    }

    companion object {
        private val json = Json

        fun forward(event: BridgeEvent): Boolean {
            val endpoint = File(desktopDataDirectory(), "desktop-instance.endpoint")
            repeat(40) {
                val values = try {
                    if (endpoint.isFile) endpoint.readLines(Charsets.UTF_8) else null
                } catch (error: java.io.IOException) {
                    System.err.println("无法读取桌面实例路由：${error::class.simpleName}")
                    null
                }
                if (values != null && values.size >= 2) {
                    val port = values[0].toIntOrNull()
                    val token = values[1]
                    if (port != null && port in 1..65535) {
                        try {
                            Socket().use { socket ->
                                socket.connect(InetSocketAddress(InetAddress.getLoopbackAddress(), port), 500)
                                socket.soTimeout = 1_000
                                val output = DataOutputStream(socket.getOutputStream())
                                val input = DataInputStream(socket.getInputStream())
                                output.writeUTF(json.encodeToString(ForwardEnvelope.serializer(), ForwardEnvelope(token, event)))
                                output.flush()
                                return input.readUTF() == "accepted"
                            }
                        } catch (_: java.io.IOException) {
                            // 锁已持有而路由端点仍在创建/替换时，稍后再读取完整端点。
                        }
                    }
                }
                Thread.sleep(50)
            }
            return false
        }
    }
}

internal fun desktopDataDirectory(): File {
    val configured = System.getenv("CHRONOS_DATA_DIR")
    val fallback = File(
        System.getenv("LOCALAPPDATA") ?: File(System.getProperty("user.home"), "AppData/Local").path,
        "ChronosReminders/data"
    )
    val directory = File(configured ?: fallback.path)
    check(directory.mkdirs() || directory.isDirectory) { "无法创建提醒数据目录" }
    return directory.canonicalFile
}

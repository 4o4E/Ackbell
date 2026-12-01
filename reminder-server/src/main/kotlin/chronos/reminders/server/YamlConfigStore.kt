package chronos.reminders.server

import chronos.reminders.Device
import chronos.reminders.Rule
import chronos.reminders.validateRules
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.StandardOpenOption.WRITE
import org.yaml.snakeyaml.DumperOptions
import org.yaml.snakeyaml.LoaderOptions
import org.yaml.snakeyaml.Yaml
import org.yaml.snakeyaml.constructor.SafeConstructor

internal data class ReminderConfig(
    val version: Long,
    val devices: List<Device>,
    val rules: List<Rule>
)

internal class YamlConfigStore(private val path: Path) {
    fun read(): ReminderConfig? {
        if (!Files.exists(path)) return null
        val size = Files.size(path)
        if (size > MAX_CONFIG_BYTES) throw InvalidConfig("YAML 配置超过 $MAX_CONFIG_BYTES 字节")
        val bytes = Files.readAllBytes(path)
        val root = try {
            parser().load<Any?>(String(bytes, StandardCharsets.UTF_8))
        } catch (error: Exception) {
            throw InvalidConfig("YAML 配置语法无效", error)
        }
        return try {
            root.asStringMap("根节点").also { requireKeys(it, setOf("version", "devices", "rules"), "根节点") }.let { values ->
                val version = values.getValue("version").asLong("version")
                if (version < 0) throw InvalidConfig("version 不能小于零")
                val devices = values.getValue("devices").asList("devices").map { value ->
                    val item = value.asStringMap("device")
                    requireKeys(item, setOf("id", "name"), "device")
                    Device(item.getValue("id").asString("device.id"), item.getValue("name").asString("device.name"))
                }
                val rules = values.getValue("rules").asList("rules").map { value ->
                    val item = value.asStringMap("rule")
                    requireOptionalKeys(item, setOf("id", "title", "body", "at", "targets"), setOf("interval", "enabled"), "rule")
                    Rule(
                        id = item.getValue("id").asString("rule.id"),
                        title = item.getValue("title").asString("rule.title"),
                        body = item.getValue("body").asString("rule.body"),
                        at = item.getValue("at").asLong("rule.at"),
                        interval = if (item.containsKey("interval")) item.getValue("interval").asLong("rule.interval") else 0L,
                        targets = item.getValue("targets").asList("rule.targets").map { it.asString("rule target") }.toSet(),
                        enabled = if (item.containsKey("enabled")) item.getValue("enabled").asBoolean("rule.enabled") else true
                    )
                }
                val config = ReminderConfig(version, devices, rules)
                validateConfig(config)
                config
            }
        } catch (error: InvalidConfig) {
            throw error
        } catch (error: Exception) {
            throw InvalidConfig("YAML 配置字段无效：${error.message ?: "未知字段错误"}", error)
        }
    }

    fun encode(config: ReminderConfig): ByteArray {
        validateConfig(config)
        val root = linkedMapOf<String, Any>(
            "version" to config.version,
            "devices" to config.devices.sortedBy { it.id }.map { device ->
                linkedMapOf("id" to device.id, "name" to device.name)
            },
            "rules" to config.rules.sortedBy { it.id }.map { rule ->
                linkedMapOf(
                    "id" to rule.id,
                    "title" to rule.title,
                    "body" to rule.body,
                    "at" to rule.at,
                    "interval" to rule.interval,
                    "targets" to rule.targets.sorted(),
                    "enabled" to rule.enabled
                )
            }
        )
        val bytes = dumper().dump(root).toByteArray(StandardCharsets.UTF_8)
        if (bytes.size > MAX_CONFIG_BYTES) throw InvalidConfig("生成的 YAML 配置超过 $MAX_CONFIG_BYTES 字节")
        return bytes
    }

    fun writeAtomically(bytes: ByteArray) {
        val parent = path.parent ?: throw IllegalStateException("配置路径必须有父目录")
        Files.createDirectories(parent)
        val temporary = Files.createTempFile(parent, ".${path.fileName}.", ".tmp")
        try {
            FileChannel.open(temporary, WRITE).use { channel ->
                val buffer = ByteBuffer.wrap(bytes)
                while (buffer.hasRemaining()) channel.write(buffer)
                channel.force(true)
            }
            try {
                Files.move(temporary, path, ATOMIC_MOVE, REPLACE_EXISTING)
            } catch (error: AtomicMoveNotSupportedException) {
                throw IllegalStateException("配置文件系统不支持同目录原子替换", error)
            }
        } finally {
            Files.deleteIfExists(temporary)
        }
    }

    fun readOriginalBytes(): ByteArray? = if (Files.exists(path)) Files.readAllBytes(path) else null

    fun restore(bytes: ByteArray?) {
        if (bytes == null) Files.deleteIfExists(path) else writeAtomically(bytes)
    }

    private fun validateConfig(config: ReminderConfig) {
        if (config.version < 0) throw InvalidConfig("version 不能小于零")
        val deviceIds = config.devices.map { it.id }
        if (deviceIds.toSet().size != deviceIds.size) throw InvalidConfig("device ID 重复")
        config.devices.forEach { device ->
            if (!device.id.matches(DEVICE_ID) || device.name.isBlank() || device.name.length > 120) {
                throw InvalidConfig("设备 ID 或名称无效")
            }
        }
        validateRules(config.rules)
        val knownDevices = deviceIds.toSet()
        config.rules.forEach { rule ->
            if (!knownDevices.containsAll(rule.targets)) {
                val unknown = rule.targets - knownDevices
                throw InvalidConfig("规则 ${rule.id} 引用了未注册设备：${unknown.sorted().joinToString()}")
            }
        }
        if (config.devices.size > MAX_DEVICES || config.rules.size > MAX_RULES) {
            throw InvalidConfig("设备或规则数量超过上限")
        }
    }

    private fun parser(): Yaml {
        val options = LoaderOptions()
        options.setAllowDuplicateKeys(false)
        options.setMaxAliasesForCollections(0)
        options.setNestingDepthLimit(20)
        options.setCodePointLimit(MAX_CONFIG_BYTES)
        return Yaml(SafeConstructor(options))
    }

    private fun dumper(): Yaml {
        val options = DumperOptions()
        options.setDefaultFlowStyle(DumperOptions.FlowStyle.BLOCK)
        options.setDefaultScalarStyle(DumperOptions.ScalarStyle.PLAIN)
        options.setIndent(2)
        options.setIndicatorIndent(0)
        options.setPrettyFlow(true)
        options.setWidth(120)
        options.setLineBreak(DumperOptions.LineBreak.UNIX)
        return Yaml(options)
    }

    private fun Any?.asStringMap(field: String): Map<String, Any?> {
        val source = this as? Map<*, *> ?: throw InvalidConfig("$field 必须是 YAML 映射")
        val result = linkedMapOf<String, Any?>()
        for ((key, value) in source) {
            val name = key as? String ?: throw InvalidConfig("$field 的键必须是字符串")
            result[name] = value
        }
        return result
    }

    private fun Any?.asList(field: String): List<Any?> =
        this as? List<*> ?: throw InvalidConfig("$field 必须是 YAML 列表")

    private fun Any?.asString(field: String): String =
        this as? String ?: throw InvalidConfig("$field 必须是字符串")

    private fun Any?.asBoolean(field: String): Boolean =
        this as? Boolean ?: throw InvalidConfig("$field 必须是布尔值")

    private fun Any?.asLong(field: String): Long {
        val number = this as? Number ?: throw InvalidConfig("$field 必须是整数")
        return when (number) {
            is Byte, is Short, is Int, is Long -> number.toLong()
            is BigInteger -> try {
                number.longValueExact()
            } catch (error: ArithmeticException) {
                throw InvalidConfig("$field 超出整数范围", error)
            }
            else -> throw InvalidConfig("$field 必须是整数")
        }
    }

    private fun requireOptionalKeys(
        value: Map<String, Any?>,
        required: Set<String>,
        optional: Set<String>,
        field: String
    ) {
        val missing = required - value.keys
        val unknown = value.keys - required - optional
        if (missing.isNotEmpty() || unknown.isNotEmpty()) {
            throw InvalidConfig("$field 字段不匹配；缺少=${missing.sorted()}，未知=${unknown.sorted()}")
        }
    }
    private fun requireKeys(value: Map<String, Any?>, allowed: Set<String>, field: String) {
        if (value.keys != allowed) {
            val missing = allowed - value.keys
            val unknown = value.keys - allowed
            throw InvalidConfig("$field 字段不匹配；缺少=${missing.sorted()}，未知=${unknown.sorted()}")
        }
    }

    companion object {
        const val MAX_CONFIG_BYTES = 1_048_576
        const val MAX_DEVICES = 256
        const val MAX_RULES = 5_000
        private val DEVICE_ID = Regex("[A-Za-z0-9_-]{1,128}")
    }
}

package chronos.reminders.server

import chronos.reminders.Device
import chronos.reminders.Rule
import chronos.reminders.SaveRules
import chronos.reminders.SyncReply
import chronos.reminders.SyncRequest
import chronos.reminders.validateRules

internal class ReminderService(
    config: ServerConfig,
    private val now: () -> Long = System::currentTimeMillis
) : AutoCloseable {
    private val gate = Any()
    private val yaml = YamlConfigStore(config.yamlPath)
    private val store = SqliteReminderStore(config.databasePath, ServerJson)

    init {
        try {
            synchronized(gate) { reconcileConfig() }
        } catch (_: InvalidConfig) {
            // Invalid manual edits are surfaced as 422 by API calls without preventing service startup.
        } catch (failure: Throwable) {
            store.close()
            throw failure
        }
    }

    fun saveRules(request: SaveRules) = synchronized(gate) {
        val current = reconcileConfig()
        if (request.version != current.version) throw ConfigConflict(current.version)
        try {
            validateRules(request.rules)
        } catch (error: IllegalArgumentException) {
            throw RequestInvalid(error.message ?: "规则无效")
        }
        ensureKnownTargets(request.rules, current.devices)
        if (request.rules == current.rules) return@synchronized
        val updated = ReminderConfig(nextVersion(current.version), current.devices, request.rules)
        publish(updated)
    }

    fun sync(request: SyncRequest): SyncReply = synchronized(gate) {
        validateSyncRequest(request)
        var current = reconcileConfig()
        validateDevice(request.device)
        val latestCursor = store.latestCursor()
        if (request.cursor > latestCursor) {
            throw RequestInvalid("游标无效；服务器当前游标为 $latestCursor")
        }
        val existing = current.devices.firstOrNull { it.id == request.device.id }
        if (existing != request.device) {
            val devices = if (existing == null) current.devices + request.device
            else current.devices.map { if (it.id == request.device.id) request.device else it }
            current = ReminderConfig(nextVersion(current.version), devices, current.rules)
            publish(current)
        }
        store.sync(request, now(), MAX_GENERATED_ITEMS)
    }

    private fun reconcileConfig(): ReminderConfig {
        val current = store.currentConfig()
        val disk = yaml.read()
        if (current == null) {
            val initial = disk ?: ReminderConfig(0L, emptyList(), emptyList())
            if (disk == null) yaml.writeAtomically(yaml.encode(initial))
            store.initializeConfig(initial, now())
            return store.currentConfig() ?: error("Could not initialize reminder configuration")
        }
        if (disk == null) {
            yaml.writeAtomically(yaml.encode(current))
            return current
        }
        if (disk.devices != current.devices || disk.rules != current.rules) {
            val updated = ReminderConfig(nextVersion(current.version), disk.devices, disk.rules)
            publish(updated)
            return updated
        }
        if (disk.version != current.version) {
            yaml.writeAtomically(yaml.encode(current))
        }
        return current
    }

    private fun publish(updated: ReminderConfig) {
        val previousBytes = yaml.readOriginalBytes()
        val encoded = yaml.encode(updated)
        yaml.writeAtomically(encoded)
        try {
            store.publishConfig(updated, now())
        } catch (failure: Throwable) {
            try {
                yaml.restore(previousBytes)
            } catch (restoreFailure: Throwable) {
                failure.addSuppressed(restoreFailure)
            }
            throw failure
        }
    }

    private fun ensureKnownTargets(rules: List<Rule>, devices: List<Device>) {
        val deviceIds = devices.mapTo(HashSet()) { it.id }
        val unknown = rules.flatMap { it.targets }.toSet() - deviceIds
        if (unknown.isNotEmpty()) {
            throw RequestInvalid("规则引用未注册设备：${unknown.sorted().joinToString()}")
        }
    }

    private fun validateDevice(device: Device) {
        if (!device.id.matches(DEVICE_ID) || device.name.isBlank() || device.name.length > 120) {
            throw RequestInvalid("设备 ID 或名称无效")
        }
    }

    private fun validateSyncRequest(request: SyncRequest) {
        if (request.cursor < 0) throw RequestInvalid("cursor 不能小于零")
        if (request.items.size > MAX_REQUEST_ITEMS || request.actions.size > MAX_REQUEST_ITEMS) {
            throw RequestInvalid("单次 items/actions 数量超过上限")
        }
        validateDevice(request.device)
        request.items.forEach { item ->
            if (item.ruleId.isBlank() || item.ruleId.length > 128 || item.at <= 0) {
                throw RequestInvalid("上报提醒标识无效")
            }
        }
        request.actions.forEach { action ->
            if (action.id.isBlank() || action.id.length > 128 || action.ruleId.isBlank() ||
                action.ruleId.length > 128 || action.at <= 0 || action.generation < 0
            ) {
                throw RequestInvalid("操作标识无效")
            }
        }
    }

    private fun nextVersion(version: Long): Long =
        try {
            Math.addExact(version, 1L)
        } catch (_: ArithmeticException) {
            throw IllegalStateException("Configuration version space exhausted")
        }

    override fun close() = synchronized(gate) { store.close() }

    companion object {
        const val MAX_GENERATED_ITEMS = 10_000
        const val MAX_REQUEST_ITEMS = 5_000
        private val DEVICE_ID = Regex("[A-Za-z0-9_-]{1,128}")
    }
}

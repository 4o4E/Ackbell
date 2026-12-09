package chronos.reminders

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString

class AlarmRemote internal constructor(
    private val connection: () -> Connection?,
    private val load: suspend () -> String?,
    private val persist: suspend (String) -> Unit
) : SharedAlarmControl {
    @Serializable private data class Cache(val cursor: Long = 0, val rules: List<AlarmRecord> = emptyList(),
        val devices: List<AlarmDevice> = emptyList(), val actions: List<HomeAction> = emptyList(), val homeEnabled: Boolean = false)
    private val mutex = Mutex()
    private val mutable = MutableStateFlow(AlarmView())
    override val alarms = mutable.asStateFlow()
    private var cache: Cache? = null

    suspend fun loadAlarms() = mutex.withLock { publish(loaded()) }
    private suspend fun loaded(): Cache = cache ?: (load()?.let { wire.decodeFromString(Cache.serializer(), it) } ?: Cache()).also { cache = it }
    private fun publish(value: Cache) { mutable.value = AlarmView(value.rules, value.devices, value.actions, homeEnabled = value.homeEnabled) }

    override suspend fun syncAlarms() = mutex.withLock {
        try { fetch() } catch (error: CancellationException) { throw error } catch (error: Exception) {
            mutable.value = mutable.value.copy(error = error.message)
            throw error
        }
    }

    suspend fun connected(): Boolean = connection() != null

    suspend fun register(registration: AlarmRegistration) = mutex.withLock {
        exchange(active(), "POST", "/api/alarms/register", wire.encodeToString(registration)); fetch()
    }

    suspend fun submit(write: AlarmWrite): AlarmWriteReply = mutex.withLock {
        val reply = wire.decodeFromString<AlarmWriteReply>(exchange(active(), "POST", "/api/alarms/write", wire.encodeToString(write)))
        merge(listOf(reply.record), loaded()); reply
    }

    suspend fun confirm(receipt: AlarmReceipt) = mutex.withLock {
        val reply = wire.decodeFromString<AlarmRecord>(exchange(active(), "POST", "/api/alarms/report", wire.encodeToString(receipt)))
        merge(listOf(reply), loaded()); reply
    }

    override suspend fun saveAlarm(write: AlarmWrite) {
        val reply = submit(write)
        check(!reply.conflict) { "规则已被其他设备修改。可返回查看新版本，或明确覆盖该版本。" }
    }
    override suspend fun resolveAlarm(id: String, keepLocal: Boolean): Unit = error("此设备没有本机响铃版本")
    override suspend fun previewAlarm(rule: AlarmRuleData): AlarmPreview = AlarmSchedule.next(rule.timing(), rule.adjustments, bundledAlarmCalendar())

    private fun active(): Connection = connection() ?: error("请先在设置中连接后端")
    private suspend fun fetch() {
        val old = loaded()
        if (connection() == null) { publish(old); return }
        val reply = wire.decodeFromString<AlarmSyncReply>(exchange(active(), "POST", "/api/alarms/sync", wire.encodeToString(AlarmSyncRequest(old.cursor))))
        merge(reply.records, old.copy(cursor = reply.cursor, devices = reply.devices, actions = reply.actions, homeEnabled = reply.homeEnabled))
    }

    private suspend fun merge(records: List<AlarmRecord>, base: Cache) {
        val rules = base.rules.associateBy { it.rule.id }.toMutableMap()
        for (record in records) {
            if ((rules[record.rule.id]?.revision ?: -1) <= record.revision) rules[record.rule.id] = record
        }
        val next = base.copy(rules = rules.values.toList())
        persist(wire.encodeToString(Cache.serializer(), next)); cache = next; publish(next)
    }
}

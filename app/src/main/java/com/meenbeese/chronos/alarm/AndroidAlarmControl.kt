package com.meenbeese.chronos.alarm

import android.content.Context
import android.media.RingtoneManager
import android.net.Uri
import androidx.room.withTransaction
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import chronos.reminders.*
import com.meenbeese.chronos.data.SoundData
import com.meenbeese.chronos.db.*
import com.meenbeese.chronos.reminders.AndroidReminders
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

internal class AndroidAlarmControl(private val context: Context, private val reminders: ReminderClient) : SharedAlarmControl {
    private val database = AlarmDatabase.getDatabase(context)
    private val dao = database.alarmDao()
    private val calendar = HolidayRepository(context, dao)
    private val http = reminders.alarmRemote
    private val local = Mutex()
    private val network = Mutex()
    private val state = MutableStateFlow(AlarmView())
    override val alarms = state.asStateFlow()
    private val json = Json { ignoreUnknownKeys = true }
    private var sounds: Map<AlarmSound, SoundData>? = null
    private var registration: AlarmRegistration? = null

    private val prefs by lazy {
        EncryptedSharedPreferences.create(context, "reminder_connection",
            MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM)
    }

    suspend fun reloadLocalBackup() {
        local.withLock { dao.clearReplicas() }
        load()
    }

    suspend fun load() = local.withLock {
        http.loadAlarms()
        val device = device()
        importLegacy(device.id)
        publish(device)
    }

    suspend fun refreshLocalStatus() = local.withLock {
        state.value.localDevice?.let { publish(it, state.value.error) }
    }

    override suspend fun previewAlarm(rule: AlarmRuleData): AlarmPreview = AlarmSchedule.next(rule.timing(), rule.adjustments, calendar.load())

    override suspend fun saveAlarm(write: AlarmWrite) {
        val remote = local.withLock {
            val device = device()
            val current = http.alarms.value.records.firstOrNull { it.rule.id == write.rule.id }
            val row = dao.replica(write.rule.id) ?: AlarmReplicaEntity(write.rule.id, null, 0)
            if (write.rule.executor != device.id || current != null && current.holder != device.id) return@withLock true
            check(!row.conflict) { "请先处理这条闹钟的版本冲突" }
            check(current == null || current.revision == write.revision) { "规则已变化，请重新打开编辑" }
            val pending = json.encodeToString(write)
            if (write.deleted) cancel(row.copy(pending = pending))
            else apply(row.copy(pending = pending), write.rule, write.revision)
            publish(device)
            false
        }
        if (remote) {
            http.saveAlarm(write)
            local.withLock { publish(device()) }
        }
        AndroidReminders.enqueueSync(context)
    }

    override suspend fun resolveAlarm(id: String, keepLocal: Boolean) {
        local.withLock {
            val row = dao.replica(id) ?: return
            val remote = http.alarms.value.records.first { it.rule.id == id }
            if (keepLocal) {
                val pending = json.decodeFromString<AlarmWrite>(requireNotNull(row.pending))
                dao.putReplica(row.copy(conflict = false, pending = json.encodeToString(pending.copy(revision = remote.revision))))
            } else {
                dao.putReplica(row.copy(conflict = false, pending = null, revision = -1))
            }
            publish(device())
        }
        AndroidReminders.enqueueSync(context)
    }

    override suspend fun syncAlarms() = network.withLock {
        if (!http.connected()) { load(); return@withLock }
        val device = local.withLock { device().also { importLegacy(it.id) } }
        val credential = prefs.getString("alarm-credential", null) ?: (UUID.randomUUID().toString() + UUID.randomUUID().toString()).also {
            check(prefs.edit().putString("alarm-credential", it).commit()) { "无法保存闹钟设备凭证" }
        }
        val nextRegistration = AlarmRegistration(device, credential)
        try {
            if (registration != nextRegistration) { http.register(nextRegistration); registration = nextRegistration }
            else http.syncAlarms()
            val pending = local.withLock { dao.replicas().filter { it.pending != null && !it.conflict } }
            for (row in pending) {
                val payload = requireNotNull(row.pending)
                val write = json.decodeFromString<AlarmWrite>(payload)
                val reply = http.submit(write)
                local.withLock {
                    val live = requireNotNull(dao.replica(row.id))
                    if (live.pending == payload) dao.putReplica(live.copy(pending = payload.takeIf { reply.conflict },
                        conflict = reply.conflict, revision = if (reply.conflict) live.revision else reply.record.revision))
                    else if (!reply.conflict && live.pending != null) {
                        val update = json.decodeFromString<AlarmWrite>(live.pending)
                        dao.putReplica(live.copy(pending = json.encodeToString(update.copy(revision = reply.record.revision))))
                    }
                }
            }
            for (record in http.alarms.value.records) {
                val receipt = local.withLock { prepare(record, device, credential) } ?: continue
                http.confirm(receipt)
            }
            local.withLock { publish(device) }
        } catch (cancelled: CancellationException) { throw cancelled } catch (failure: Exception) {
            local.withLock { publish(device, failure.message ?: "连接闹钟服务失败") }
            throw failure
        }
    }

    private suspend fun prepare(record: AlarmRecord, device: AlarmDevice, secret: String): AlarmReceipt? {
        if (record.holder != device.id) return null
        val row = dao.replica(record.rule.id) ?: AlarmReplicaEntity(record.rule.id, null, -1)
        if (row.pending != null) return null
        val base = AlarmReceipt(device.id, secret, record.rule.id, record.revision, record.epoch, AlarmReceiptKind.APPLIED)
        if (record.holder != record.rule.executor) {
            cancel(row)
            return base.copy(kind = AlarmReceiptKind.REVOKED)
        }
        if (record.consumed) return null
        try {
            val replaced = !record.deleted && (row.revision != record.revision || row.localId == null)
            if (record.deleted) {
                if (row.localId != null) cancel(row.copy(revision = record.revision))
            } else if (replaced) {
                apply(row, record.rule, record.revision)
            }
            val localAlarm = dao.replica(record.rule.id)?.localId?.let { dao.getAlarmById(it) }
            if (!record.deleted && record.rule.enabled && record.rule.repeat == AlarmRepeat.ONCE && localAlarm?.isEnabled == false) {
                return base.copy(kind = AlarmReceiptKind.CONSUMED)
            }
            val now = System.currentTimeMillis()
            val coverage = now + 30 * 86_400_000L
            val next = if (record.deleted) AlarmPreview(null) else previewAlarm(record.rule)
            require(next.problem == null) { next.problem.orEmpty() }
            if (!replaced && !record.deleted && localAlarm != null) {
                val at = next.nextAt
                if (at == null) AlarmScheduler.cancel(context, localAlarm.id)
                else AlarmScheduler.schedule(context, localAlarm.id, at)
            }
            val instances = if (!record.deleted && record.rule.enabled) instances(record.rule, now, coverage) else emptyList()
            return base.copy(nextAt = next.nextAt, coverage = coverage, instances = instances)
        } catch (cancelled: CancellationException) { throw cancelled } catch (failure: Exception) {
            return base.copy(kind = AlarmReceiptKind.FAILED, error = failure.message ?: "设备未应用闹钟")
        }
    }

    private suspend fun apply(row: AlarmReplicaEntity, rule: AlarmRuleData, revision: Long) {
        validateAlarmRule(rule)
        val time = previewAlarm(rule)
        require(time.problem == null) { time.problem.orEmpty() }
        val sound = rule.sound?.let { selected -> catalog().entries.firstOrNull { it.key.id == selected.id }?.value
            ?: error("设备上没有所选铃声：${selected.name}") }
        database.withTransaction {
            val old = row.localId?.let { dao.getAlarmById(it) }
            val zone = ZoneId.systemDefault()
            val date = rule.date?.let(LocalDate::parse) ?: LocalDate.now(zone)
            val item = AlarmEntity(id = old?.id ?: 0, name = rule.title, timeInMillis = date.atStartOfDay(zone).toInstant().toEpochMilli(),
                isEnabled = rule.enabled, days = List(7) { it in rule.days }, isVibrate = rule.vibrate, sound = sound?.encode(),
                rule = rule.repeat.name, oneShotDate = rule.date.takeIf { rule.repeat == AlarmRepeat.ONCE }, timeMinute = rule.minute,
                revision = (old?.revision ?: 0) + 1)
            val id = if (old == null) dao.insert(item).toInt() else old.id.also { dao.update(item) }
            dao.deleteAlarmAdjustments(id)
            rule.adjustments.forEach { dao.insertAdjustment(DateAdjustmentEntity(alarmId = id, startDate = it.start, endDate = it.end, mode = it.mode.name, value = it.value)) }
            dao.deleteAlarmLinks(id)
            rule.actions.forEach { dao.insertLink(AlarmLinkEntity(alarmId = id, entityId = it.action.id, name = it.action.name, offsetMinutes = it.offset)) }
            dao.putReplica(row.copy(localId = id, revision = revision))
            if (time.nextAt == null) AlarmScheduler.cancel(context, id) else AlarmScheduler.schedule(context, id, requireNotNull(time.nextAt))
        }
    }

    private suspend fun cancel(row: AlarmReplicaEntity) {
        database.withTransaction {
            row.localId?.let { AlarmScheduler.cancel(context, it) }
            row.localId?.let { id ->
                dao.getAlarmById(id)?.let { dao.delete(it) }
                dao.deleteAlarmAdjustments(id); dao.deleteAlarmLinks(id)
            }
            dao.putReplica(row.copy(localId = null))
        }
    }

    private suspend fun instances(rule: AlarmRuleData, now: Long, coverage: Long): List<HomeOccurrence> {
        if (rule.actions.isEmpty()) return emptyList()
        val zone = ZoneId.systemDefault()
        val days = calendar.load()
        val timing = rule.timing()
        val start = Instant.ofEpochMilli(now).atZone(zone).toLocalDate().minusDays(2)
        return buildList {
            repeat(34) { ix ->
                val at = AlarmSchedule.at(timing, start.plusDays(ix.toLong()), rule.adjustments, days, zone) ?: return@repeat
                for (action in rule.actions) if (at in (now - 86_400_000L)..coverage && at + action.offset * 60_000L in now..coverage) {
                    add(HomeOccurrence(at, action.action.id))
                }
            }
        }
    }

    private suspend fun importLegacy(deviceId: String) = database.withTransaction {
        val mapped = dao.replicas().mapNotNull { it.localId }.toSet()
        for (alarm in dao.getAllAlarmsDirect()) if (alarm.id !in mapped) {
            val id = UUID.randomUUID().toString()
            val sound = alarm.sound?.let(SoundData::decode)?.let(::soundKey)
            val date = alarm.oneShotDate ?: if (alarm.rule == AlarmRepeat.ONCE.name)
                Instant.ofEpochMilli(alarm.timeInMillis).atZone(ZoneId.systemDefault()).toLocalDate().toString() else null
            val rule = AlarmRuleData(id, deviceId, alarm.name?.ifBlank { "闹钟" } ?: "闹钟", alarm.timeMinute,
                AlarmRepeat.valueOf(alarm.rule), date, alarm.days.indices.filterTo(mutableSetOf()) { alarm.days[it] },
                alarm.isEnabled, alarm.isVibrate, sound,
                dao.adjustments(alarm.id).map { AlarmAdjustment(it.startDate, it.endDate, AlarmChange.valueOf(it.mode), it.value) },
                dao.links(alarm.id).map { AlarmAction(HomeAction(it.entityId, it.name), it.offsetMinutes) })
            dao.putReplica(AlarmReplicaEntity(id, alarm.id, 0, json.encodeToString(AlarmWrite(rule, 0))))
        }
    }

    private suspend fun publish(device: AlarmDevice, error: String? = null) {
        val remote = http.alarms.value
        val rows = dao.replicas()
        val inactiveOnce = dao.disabledOnceIds().toSet()
        val finished = rows.filter { it.localId in inactiveOnce }.associateBy { it.id }
        val drafts = rows.mapNotNull { row -> row.pending?.let {
            val pending = json.decodeFromString<AlarmWrite>(it)
            val rule = if (row.id in finished && !pending.deleted) pending.rule.copy(enabled = false) else pending.rule
            row.id to AlarmDraft(rule, pending.revision, row.conflict, pending.deleted)
        } }.toMap()
        val records = remote.records.map { record ->
            if (record.rule.enabled && !record.consumed && finished[record.rule.id]?.revision == record.revision &&
                record.holder == device.id && record.rule.repeat == AlarmRepeat.ONCE) record.copy(consumed = true, nextAt = null)
            else record
        }
        state.value = remote.copy(localDevice = device, devices = (listOf(device) + remote.devices).distinctBy { it.id },
            records = records, drafts = drafts, error = error)
    }

    suspend fun pickerUri(sound: AlarmSound): Uri? =
        catalog().entries.firstOrNull { it.key.id == sound.id }?.value?.let { Uri.parse(it.url) }

    suspend fun pickerSound(uri: Uri): AlarmSound =
        catalog().entries.firstOrNull { Uri.parse(it.value.url) == uri }?.key
            ?: error("所选铃声未出现在此设备的闹钟铃声列表")

    private suspend fun device(): AlarmDevice = reminders.loadIdentity().let { AlarmDevice(it.id, it.name, catalog().keys.distinctBy(AlarmSound::id)) }
    private suspend fun catalog(): Map<AlarmSound, SoundData> {
        val system = sounds ?: withContext(Dispatchers.IO) {
            buildMap {
                put(AlarmSound(DEFAULT_ALARM_SOUND, "设备默认铃声"), SoundData("设备默认铃声", "ringtone", RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM).toString()))
                val manager = RingtoneManager(context).apply { setType(RingtoneManager.TYPE_ALARM) }
                manager.cursor.use { cursor ->
                    while (cursor.moveToNext()) {
                        val name = cursor.getString(RingtoneManager.TITLE_COLUMN_INDEX)?.takeIf { it.isNotBlank() } ?: continue
                        val uri = manager.getRingtoneUri(cursor.position) ?: continue
                        val sound = SoundData(name, "ringtone", uri.toString())
                        put(soundKey(sound), sound)
                    }
                }
            }
        }.also { sounds = it }
        return system + dao.getAllAlarmsDirect().mapNotNull { it.sound?.let(SoundData::decode) }.associateBy(::soundKey)
    }

    private fun soundKey(sound: SoundData): AlarmSound {
        if (Uri.parse(sound.url) == RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)) return AlarmSound(DEFAULT_ALARM_SOUND, "设备默认铃声")
        val id = MessageDigest.getInstance("SHA-256").digest(sound.url.toByteArray()).joinToString("") { "%02x".format(it) }
        return AlarmSound(id, sound.name.take(250).ifBlank { "设备铃声" })
    }
}

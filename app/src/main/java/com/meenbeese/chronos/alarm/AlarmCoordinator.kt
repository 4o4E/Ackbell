package com.meenbeese.chronos.alarm

import android.content.Context
import androidx.room.withTransaction
import androidx.room.Room
import com.meenbeese.chronos.data.AlarmData
import com.meenbeese.chronos.data.toData
import com.meenbeese.chronos.data.toEntity
import com.meenbeese.chronos.db.AlarmDatabase
import com.meenbeese.chronos.db.AlarmEntity
import com.meenbeese.chronos.db.AlarmLinkEntity
import com.meenbeese.chronos.db.DateAdjustmentEntity
import com.meenbeese.chronos.db.SyncOutboxEntity
import com.meenbeese.chronos.reminders.AndroidReminders
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.ZoneId

class AlarmCoordinator private constructor(context: Context, private val database: AlarmDatabase, private val live: Boolean) {
    private val context = context.applicationContext
    private val dao = database.alarmDao()
    private val holidays = HolidayRepository(this.context, dao)

    fun observePlans(): Flow<List<AlarmPlan>> = flow {
        val bundledOrCached = holidays.load()
        combine(
            dao.observeAlarms(),
            dao.observeAdjustments(),
            dao.observeLinks(),
            dao.observeOutbox(),
            dao.observeHolidayDays()
        ) { alarms, adjustments, links, outbox, holidayDays ->
            val calendar = if (holidayDays.isEmpty()) bundledOrCached else holidayDays.toCalendar()
            alarms.map { alarm ->
                val alarmAdjustments = adjustments.filter { it.alarmId == alarm.id }.map { it.toModel() }
                val alarmLinks = links.filter { it.alarmId == alarm.id }.map { it.toModel() }
                val result = ScheduleCalculator.next(alarm.toData(), alarmAdjustments, calendar)
                buildPlan(alarm, alarmAdjustments, alarmLinks, result, outbox.firstOrNull { it.alarmId == alarm.id })
            }
        }.collect { emit(it) }
    }

    suspend fun currentPlans(): List<AlarmPlan> {
        val calendar = holidays.load()
        val outbox = dao.allOutbox()
        return dao.getAllAlarmsDirect().map { alarm ->
            val alarmAdjustments = dao.adjustments(alarm.id).map { it.toModel() }
            val alarmLinks = dao.links(alarm.id).map { it.toModel() }
            val next = ScheduleCalculator.next(alarm.toData(), alarmAdjustments, calendar)
            buildPlan(alarm, alarmAdjustments, alarmLinks, next, outbox.firstOrNull { it.alarmId == alarm.id })
        }
    }

    private fun buildPlan(
        alarm: AlarmEntity,
        adjustments: List<DateAdjustment>,
        links: List<AlarmLink>,
        schedule: ScheduleResult,
        outbox: SyncOutboxEntity?
    ): AlarmPlan {
        val instances = if (outbox?.deleted == false) decodeInstances(outbox.payload) else emptyList()
        return AlarmPlan(
            alarm = alarm.toData(),
            adjustments = adjustments,
            links = links,
            nextAt = schedule.nextAt,
            nextBaseDate = schedule.baseDate,
            problem = schedule.problem,
            syncStatus = outbox?.syncStatus ?: "PENDING",
            linkNextAt = nextLinkedExecutions(instances, links, System.currentTimeMillis())
        )
    }

    private fun nextLinkedExecutions(
        instances: List<PendingInstance>,
        links: List<AlarmLink>,
        now: Long
    ): Map<String, Long> {
        val entityIds = links.mapTo(HashSet()) { it.entityId }
        val result = mutableMapOf<String, Long>()
        instances.forEach { instance ->
            if (instance.entityId !in entityIds) return@forEach
            val executeAt = instance.atUtc + instance.offsetMinutes * 60_000L
            val previous = result[instance.entityId]
            if (executeAt > now && (previous == null || executeAt < previous)) {
                result[instance.entityId] = executeAt
            }
        }
        return result
    }

    suspend fun saveAlarm(alarm: AlarmData): Int {
        validateAlarm(alarm)
        val id = database.withTransaction {
            val old = if (alarm.id == 0) null else dao.getAlarmById(alarm.id)
            val previousRevision = old?.revision ?: if (alarm.id == 0) 0L else dao.outbox(alarm.id)?.revision ?: 0L
            val entity = alarm.toEntity().copy(revision = previousRevision + 1L)
            val savedId = if (old == null) dao.insert(entity).toInt() else {
                dao.update(entity)
                entity.id
            }
            val saved = entity.copy(id = savedId)
            dao.putOutbox(outboxFor(saved, deleted = false))
            savedId
        }
        refresh()
        enqueueSync()
        return id
    }

    suspend fun replaceFromBackup(
        alarms: List<AlarmData>,
        adjustments: List<DateAdjustment>,
        links: List<AlarmLink>
    ) {
        require(alarms.all { it.id > 0 }) { "备份中的闹钟 ID 必须为正数" }
        require(alarms.map { it.id }.toSet().size == alarms.size) { "备份包含重复闹钟 ID" }
        val alarmIds = alarms.map { it.id }.toSet()
        alarms.forEach(::validateAlarm)

        require(adjustments.all { it.id > 0L }) { "备份中的日期调整 ID 无效" }
        require(adjustments.map { it.id }.toSet().size == adjustments.size) { "备份包含重复日期调整 ID" }
        adjustments.forEach { adjustment ->
            validateAdjustment(adjustment)
            require(adjustment.alarmId in alarmIds) { "日期调整引用了不存在的闹钟 ${adjustment.alarmId}" }
        }
        adjustments.groupBy { it.alarmId }.values.forEach { group ->
            for (first in group.indices) {
                for (second in first + 1 until group.size) {
                    if (group[first].overlaps(group[second])) {
                        throw DateAdjustmentConflictException(group[second])
                    }
                }
            }
        }

        require(links.all { it.id > 0L }) { "备份中的家居关联 ID 无效" }
        require(links.map { it.id }.toSet().size == links.size) { "备份包含重复家居关联 ID" }
        require(links.map { it.alarmId to it.entityId }.toSet().size == links.size) {
            "同一闹钟不能重复关联相同实体"
        }
        links.forEach { link ->
            validateLink(link)
            require(link.alarmId in alarmIds) { "家居关联引用了不存在的闹钟 ${link.alarmId}" }
        }

        holidays.load()
        val replacedIds = database.withTransaction {
            val oldAlarms = dao.getAllAlarmsDirect()
            val previousOutbox = dao.allOutbox().associateBy { it.alarmId }
            val previousAlarms = oldAlarms.associateBy { it.id }
            val newIds = alarmIds

            oldAlarms.forEach { dao.delete(it) }
            dao.deleteAllAdjustments()
            dao.deleteAllLinks()

            val restored = alarms.map { alarm ->
                val oldRevision = maxOf(
                    previousAlarms[alarm.id]?.revision ?: 0L,
                    previousOutbox[alarm.id]?.revision ?: 0L
                )
                alarm.toEntity().copy(revision = oldRevision + 1L)
            }
            restored.forEach { dao.insert(it) }
            adjustments.forEach { dao.insertAdjustment(it.toEntity()) }
            links.forEach { dao.insertLink(it.toEntity()) }

            oldAlarms.filter { it.id !in newIds }.forEach { old ->
                val revision = maxOf(old.revision, previousOutbox[old.id]?.revision ?: 0L) + 1L
                dao.putOutbox(
                    SyncOutboxEntity(
                        alarmId = old.id,
                        revision = revision,
                        deleted = true,
                        coverageUntil = coverageBoundary(),
                        syncStatus = "PENDING",
                        payload = "[]"
                    )
                )
            }
            restored.forEach { dao.putOutbox(outboxFor(it, deleted = false)) }
            oldAlarms.map { it.id }
        }
        if (live) replacedIds.forEach { AlarmScheduler.cancel(context, it) }
        refresh()
        enqueueSync()
    }

    suspend fun deleteAlarm(id: Int) {
        database.withTransaction {
            val alarm = dao.getAlarmById(id) ?: return@withTransaction
            val revision = alarm.revision + 1
            dao.delete(alarm)
            dao.deleteAlarmAdjustments(id)
            dao.deleteAlarmLinks(id)
            dao.putOutbox(SyncOutboxEntity(id, revision, true, coverageBoundary(), "PENDING"))
        }
        if (live) AlarmScheduler.cancel(context, id)
        enqueueSync()
    }

    suspend fun setEnabled(id: Int, enabled: Boolean) {
        holidays.load()
        database.withTransaction {
            val current = dao.getAlarmById(id) ?: throw IllegalArgumentException("闹钟不存在：$id")
            val updated = current.copy(isEnabled = enabled, revision = current.revision + 1)
            dao.update(updated)
            dao.putOutbox(outboxFor(updated, deleted = false))
        }
        refresh()
        enqueueSync()
    }

    /** 日期调整预览复用实际调度计算，不修改闹钟、系统定时或待同步快照。 */
    suspend fun previewAdjustment(adjustment: DateAdjustment): AlarmPlan {
        validateAdjustment(adjustment)
        val calendar = holidays.load()
        return database.withTransaction {
            val alarm = dao.getAlarmById(adjustment.alarmId)
                ?: throw IllegalArgumentException("闹钟不存在：${adjustment.alarmId}")
            val adjustments = dao.adjustments(alarm.id).filter { it.id != adjustment.id }.map { it.toModel() }
            adjustments.firstOrNull { it.overlaps(adjustment) }?.let { throw DateAdjustmentConflictException(it) }
            val updated = adjustments + adjustment
            val entities = dao.links(alarm.id)
            val links = entities.map { it.toModel() }
            val now = System.currentTimeMillis()
            val next = ScheduleCalculator.next(alarm.toData(), updated, calendar)
            AlarmPlan(
                alarm = alarm.toData(),
                adjustments = updated,
                links = links,
                nextAt = next.nextAt,
                nextBaseDate = next.baseDate,
                problem = next.problem,
                syncStatus = "PREVIEW",
                linkNextAt = nextLinkedExecutions(
                    instances(alarm, entities, updated, calendar, now, coverageBoundary()), links, now
                )
            )
        }
    }

    suspend fun saveAdjustment(adjustment: DateAdjustment) {
        holidays.load()
        validateAdjustment(adjustment)
        database.withTransaction {
            val alarm = dao.getAlarmById(adjustment.alarmId) ?: throw IllegalArgumentException("闹钟不存在：${adjustment.alarmId}")
            val existing = if (adjustment.id == 0L) null else dao.adjustment(adjustment.id)
            require(adjustment.id == 0L || existing?.alarmId == adjustment.alarmId) {
                "要修改的日期调整不存在或不属于该闹钟"
            }
            val conflict = dao.adjustments(adjustment.alarmId)
                .firstOrNull { it.id != adjustment.id && it.toModel().overlaps(adjustment) }
            if (conflict != null) {
                throw DateAdjustmentConflictException(conflict.toModel())
            }
            val value = adjustment.toEntity()
            if (adjustment.id == 0L) dao.insertAdjustment(value) else dao.updateAdjustment(value)
            markChanged(alarm)
        }
        refresh()
        enqueueSync()
    }

    suspend fun deleteAdjustment(id: Long) {
        holidays.load()
        val alarmId = database.withTransaction {
            val adjustment = dao.adjustment(id) ?: return@withTransaction null
            val alarm = dao.getAlarmById(adjustment.alarmId)
            dao.deleteAdjustment(id)
            alarm?.let { markChanged(it) }
            adjustment.alarmId
        } ?: return
        refresh()
        enqueueSync()
    }

    suspend fun saveLink(link: AlarmLink) {
        holidays.load()
        database.withTransaction {
            val alarm = dao.getAlarmById(link.alarmId) ?: throw IllegalArgumentException("闹钟不存在：${link.alarmId}")
            val old = if (link.id == 0L) null else dao.link(link.id)
            require(link.id == 0L || old?.alarmId == link.alarmId) {
                "要修改的家居关联不存在或不属于该闹钟"
            }
            validateLink(link)
            if (link.id == 0L) dao.insertLink(link.toEntity()) else dao.updateLink(link.toEntity())
            markChanged(alarm)
        }
        refresh()
        enqueueSync()
    }

    suspend fun deleteLink(id: Long) {
        holidays.load()
        val found = database.withTransaction {
            val link = dao.link(id) ?: return@withTransaction null
            val alarm = dao.getAlarmById(link.alarmId)
            dao.deleteLink(id)
            alarm?.let { markChanged(it) }
            link.alarmId
        } ?: return
        refresh()
        enqueueSync()
    }

    suspend fun refresh() {
        if (!live) return
        val calendar = holidays.load()
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val alarms = dao.getAllAlarmsDirect()
        var syncChanged = false
        alarms.forEach { alarm ->
            val alarmAdjustments = dao.adjustments(alarm.id).map { it.toModel() }
            val result = ScheduleCalculator.next(alarm.toData(), alarmAdjustments, calendar, zone = zone)
            val nextAt = result.nextAt
            if (nextAt == null) {
                AlarmScheduler.cancel(context, alarm.id)
                if (alarm.isEnabled && alarm.rule == AlarmRule.ONCE.name && result.problem == null) {
                    val onceDate = alarm.oneShotDate?.let(LocalDate::parse)
                        ?: alarm.timeInMillis.let { java.time.Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }
                    val paused = alarmAdjustments.any {
                        it.mode == AdjustmentMode.PAUSE &&
                            onceDate >= parseDate(it.startDate) && onceDate <= parseDate(it.endDate)
                    }
                    if (!paused || onceDate.isBefore(today)) {
                        syncChanged = disableExpiredOnce(alarm) || syncChanged
                    }
                }
            } else {
                AlarmScheduler.schedule(context, alarm.id, nextAt)
            }
        }
        if (syncChanged) enqueueSync()
    }
    suspend fun alarmForTrigger(alarmId: Int, expectedAt: Long): AlarmData? {
        val alarm = dao.getAlarmById(alarmId) ?: return null
        if (!alarm.isEnabled) return null
        if (expectedAt >= 0L) {
            val calendar = holidays.load()
            val calculated = ScheduleCalculator.next(
                alarm.toData(),
                dao.adjustments(alarmId).map { it.toModel() },
                calendar,
                nowMillis = expectedAt - 1L
            )
            if (calculated.nextAt != expectedAt) return null
        }
        return alarm.toData()
    }

    suspend fun refreshHolidays() {
        val fresh = holidays.fetch()
        val changed = database.withTransaction {
            val years = fresh.map { it.year }.toSet()
            val old = years.associateWith { year -> dao.holidayDays(year).map { it.date to it.type }.toSet() }
            val updated = years.associateWith { year ->
                fresh.filter { it.year == year }.map { it.date to it.type }.toSet()
            }
            years.forEach { year ->
                if (old[year] != updated[year]) {
                    dao.deleteHolidayYear(year)
                    dao.putHolidayDays(fresh.filter { it.year == year })
                }
            }
            val calendarChanged = years.any { old[it] != updated[it] }
            if (calendarChanged) {
                dao.getAllAlarmsDirect().forEach { alarm ->
                    if (!alarm.isEnabled) return@forEach
                    val revised = alarm.copy(revision = alarm.revision + 1L)
                    dao.update(revised)
                    dao.putOutbox(outboxFor(revised, deleted = false))
                }
            }
            calendarChanged
        }
        refresh()
        if (changed) enqueueSync()
    }

    suspend fun snapshots(): List<PendingSnapshot> =
        dao.allOutbox().asSequence()
            .filter { it.syncStatus != "SYNCED" }
            .map { item ->
                PendingSnapshot(
                    item.alarmId,
                    item.revision,
                    item.deleted,
                    item.coverageUntil,
                    decodeInstances(item.payload)
                )
            }.toList()

    suspend fun acknowledge(alarmId: Int, revision: Long, coverageUntil: Long) {
        val outbox = dao.outbox(alarmId) ?: return
        if (outbox.revision == revision && coverageUntil >= outbox.coverageUntil) {
            dao.acknowledgeOutbox(alarmId, revision, coverageUntil)
        }
    }

    suspend fun syncFailed(alarmId: Int, message: String) {
        dao.failOutbox(alarmId, message)
    }

    suspend fun refreshSyncSnapshots(force: Boolean = false) {
        holidays.load()
        val now = System.currentTimeMillis()
        val end = now + 30L * 24 * 60 * 60 * 1000
        val refreshBefore = now + 29L * 24 * 60 * 60 * 1000
        database.withTransaction {
            dao.getAllAlarmsDirect().forEach { alarm ->
                val current = dao.outbox(alarm.id)
                // 自然结束的单次闹钟可能仍有延后执行的家居任务，保持已发布快照。
                if (!alarm.isEnabled && current != null) return@forEach
                if (!force && current != null && current.coverageUntil >= refreshBefore) return@forEach
                val revised = alarm.copy(revision = alarm.revision + 1L)
                dao.update(revised)
                dao.putOutbox(outboxFor(revised, deleted = false, coverageUntil = end))
            }
        }
    }

    suspend fun onAlarmTriggered(id: Int) {
        holidays.load()
        database.withTransaction {
            val alarm = dao.getAlarmById(id) ?: return@withTransaction
            if (alarm.rule == AlarmRule.ONCE.name && alarm.isEnabled) {
                // 响铃完成不是用户取消，不能撤销该次响铃之后的关联任务。
                dao.update(alarm.copy(isEnabled = false))
            }
        }
        refresh()
        if (context.getSystemService(android.os.UserManager::class.java).isUserUnlocked) {
            AndroidReminders.alarms(context).refreshLocalStatus()
        }
        enqueueSync()
    }

    private suspend fun disableExpiredOnce(alarm: AlarmEntity): Boolean =
        database.withTransaction {
            val current = dao.getAlarmById(alarm.id) ?: return@withTransaction false
            if (!current.isEnabled || current.rule != AlarmRule.ONCE.name || current.revision != alarm.revision) return@withTransaction false
            dao.update(current.copy(isEnabled = false))
            true
        }

    private fun validateAlarm(alarm: AlarmData) {
        require(alarm.id >= 0) { "闹钟 ID 无效" }
        require(alarm.days.size == 7) { "每周重复必须包含 7 个星期日历项" }
        require(alarm.timeMinute in 0..1439) { "闹钟时间必须在一天之内" }
        alarm.oneShotDate?.let(::parseDate)
    }

    private fun validateAdjustment(adjustment: DateAdjustment) {
        require(adjustment.id >= 0L) { "日期调整 ID 无效" }
        val start = parseDate(adjustment.startDate)
        val end = parseDate(adjustment.endDate)
        require(!end.isBefore(start)) { "调整结束日期不能早于开始日期" }
        when (adjustment.mode) {
            AdjustmentMode.PAUSE -> require(adjustment.value == 0) { "暂停调整不接受数值" }
            AdjustmentMode.SHIFT -> require(adjustment.value in -1439..1439) { "时间偏移必须在 -1439 至 1439 分钟之间" }
            AdjustmentMode.TIME -> require(adjustment.value in 0..1439) { "指定时间必须在 0 至 1439 分钟之间" }
            AdjustmentMode.INCLUDE, AdjustmentMode.SKIP -> require(start == end && adjustment.value == 0) { "响铃日例外只能设置一天" }
        }
    }

    private fun validateLink(link: AlarmLink) {
        require(link.id >= 0L) { "家居关联 ID 无效" }
        require(link.entityId.isNotBlank()) { "脚本实体不能为空" }
        require(link.offsetMinutes in -1439..1439) { "联动时间偏移必须在 -1439 至 1439 分钟之间" }
    }

    private suspend fun markChanged(alarm: AlarmEntity) {
        val changed = alarm.copy(revision = alarm.revision + 1L)
        dao.update(changed)
        dao.putOutbox(outboxFor(changed, deleted = false))
    }

    private suspend fun outboxFor(
        alarm: AlarmEntity,
        deleted: Boolean,
        coverageUntil: Long = coverageBoundary()
    ): SyncOutboxEntity {
        val payload = if (deleted) "[]" else {
            val calendar = dao.holidayDaysForScheduling().toCalendar()
            val adjustments = dao.adjustments(alarm.id).map { it.toModel() }
            val links = dao.links(alarm.id)
            encodeInstances(instances(alarm, links, adjustments, calendar, System.currentTimeMillis(), coverageUntil))
        }
        return SyncOutboxEntity(
            alarm.id, alarm.revision, deleted, coverageUntil, "PENDING",
            errorMessage = null, payload = payload
        )
    }

    private fun instances(
        alarm: AlarmEntity,
        links: List<AlarmLinkEntity>,
        adjustments: List<DateAdjustment>,
        calendar: HolidayCalendar,
        from: Long,
        until: Long
    ): List<PendingInstance> {
        if (!alarm.isEnabled || links.isEmpty()) return emptyList()
        val zone = ZoneId.systemDefault()
        val firstDate = java.time.Instant.ofEpochMilli(from).atZone(zone).toLocalDate().minusDays(2)
        val lastDate = java.time.Instant.ofEpochMilli(until).atZone(zone).toLocalDate().plusDays(2)
        val result = ArrayList<PendingInstance>()
        val alarmData = alarm.toData()
        var date = firstDate
        while (!date.isAfter(lastDate)) {
            val alarmAt = ScheduleCalculator.instanceAt(alarmData, date, adjustments, calendar, zone)
            if (alarmAt != null) {
                links.forEach { link ->
                    val executionAt = alarmAt + link.offsetMinutes * 60_000L
                    if (alarmAt < until && executionAt >= from && executionAt < until) {
                        result += PendingInstance(alarmAt, link.entityId, link.offsetMinutes)
                    }
                }
            }
            date = date.plusDays(1)
        }
        return result.sortedBy { it.atUtc + it.offsetMinutes * 60_000L }
    }

    private fun encodeInstances(instances: List<PendingInstance>): String {
        val array = JSONArray()
        instances.forEach { item ->
            array.put(
                JSONObject()
                    .put("atUtc", item.atUtc)
                    .put("entityId", item.entityId)
                    .put("offsetMinutes", item.offsetMinutes)
            )
        }
        return array.toString()
    }

    private fun decodeInstances(payload: String): List<PendingInstance> {
        val array = JSONArray(payload)
        return List(array.length()) { index ->
            val item = array.getJSONObject(index)
            PendingInstance(
                item.getLong("atUtc"),
                item.getString("entityId"),
                item.getInt("offsetMinutes")
            )
        }
    }

    private fun coverageBoundary(): Long = System.currentTimeMillis() + 30L * 24 * 60 * 60 * 1000

    private fun enqueueSync() { if (live) AndroidReminders.enqueueSync(context) }

    private fun parseDate(value: String): LocalDate = try {
        LocalDate.parse(value)
    } catch (error: Exception) {
        throw IllegalArgumentException("日期格式必须为 YYYY-MM-DD：$value", error)
    }




    companion object {
        @Volatile private var instance: AlarmCoordinator? = null

        fun get(context: Context): AlarmCoordinator = instance ?: synchronized(this) {
            instance ?: AlarmCoordinator(context, AlarmDatabase.getDatabase(context), live = true).also { instance = it }
        }

        internal fun sandbox(context: Context): AlarmCoordinator = AlarmCoordinator(
            context, Room.inMemoryDatabaseBuilder(context.applicationContext, AlarmDatabase::class.java).build(), live = false
        )
    }
}

class DateAdjustmentConflictException(val conflict: DateAdjustment) :
    IllegalArgumentException("调整日期与已有区间 ${conflict.startDate} 至 ${conflict.endDate} 重叠")

private fun DateAdjustmentEntity.toModel() = DateAdjustment(id, alarmId, startDate, endDate, AdjustmentMode.valueOf(mode), value)
private fun DateAdjustment.toEntity() = DateAdjustmentEntity(id, alarmId, startDate, endDate, mode.name, value)
private fun AlarmLinkEntity.toModel() = AlarmLink(id, alarmId, entityId, name, offsetMinutes)
private fun List<com.meenbeese.chronos.db.HolidayDayEntity>.toCalendar() = HolidayCalendar(
    years = map { it.year }.toSet(),
    workdays = filter { it.type == "WORKDAY" }.map { LocalDate.parse(it.date) }.toSet(),
    holidays = filter { it.type == "HOLIDAY" }.map { LocalDate.parse(it.date) }.toSet()
)
private fun AlarmLink.toEntity() = AlarmLinkEntity(id, alarmId, entityId, name, offsetMinutes)

package com.meenbeese.chronos.db

import android.content.Context
import androidx.room.withTransaction
import arrow.core.Either
import arrow.core.raise.either
import com.meenbeese.chronos.alarm.AdjustmentMode
import com.meenbeese.chronos.alarm.AlarmCoordinator
import com.meenbeese.chronos.alarm.AlarmLink
import com.meenbeese.chronos.alarm.AlarmRule
import com.meenbeese.chronos.alarm.DateAdjustment
import com.meenbeese.chronos.data.AlarmData
import com.meenbeese.chronos.data.SoundData
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Calendar
import java.util.TimeZone
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class AlarmSerdes {
    private val jsonFormatter = Json { prettyPrint = false; encodeDefaults = true; ignoreUnknownKeys = true }

    suspend fun importAlarmDataFromJson(
        context: Context,
        json: String
    ): Either<Throwable, Int> = either {
        val backup = Either.catch { decodeBackup(json) }.bind()
        try {
            AlarmCoordinator.get(context).replaceFromBackup(
                backup.alarms,
                backup.adjustments,
                backup.links
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            raise(error)
        }
        backup.alarms.size
    }

    suspend fun exportAlarmDataAsJson(
        context: Context
    ): Either<Throwable, Pair<String, Int>> = either {
        val db = AlarmDatabase.getDatabase(context)
        val document = db.withTransaction {
            val dao = db.alarmDao()
            val alarms = dao.getAllAlarmsDirect()
            AlarmBackupDocument(
                formatVersion = BACKUP_VERSION,
                alarms = alarms.map { it.toBackup() },
                adjustments = alarms.flatMap { dao.adjustments(it.id) }.map { it.toBackup() },
                links = alarms.flatMap { dao.links(it.id) }.map { it.toBackup() }
            )
        }
        val json = Either.catch { jsonFormatter.encodeToString(document) }.bind()
        json to document.alarms.size
    }

    private fun decodeBackup(json: String): DecodedAlarmBackup {
        val root = jsonFormatter.parseToJsonElement(json)
        if (root is JsonArray) return decodeLegacyAlarmList(root)

        val document = jsonFormatter.decodeFromJsonElement<AlarmBackupDocument>(root)
        require(document.formatVersion == BACKUP_VERSION) {
            "不支持的闹钟备份版本：${document.formatVersion}"
        }
        val now = LocalDateTime.now(ZoneId.systemDefault())
        val alarms = document.alarms.map { alarm ->
            require(alarm.timeMinute in 0..1439) { "备份中的闹钟时间必须在一天之内" }
            val rule = AlarmRule.valueOf(alarm.rule)
            require(rule != AlarmRule.ONCE || alarm.oneShotDate != null) {
                "备份中的一次性闹钟 ${alarm.id} 缺少日期"
            }
            alarm.toModel(rule, now)
        }
        return DecodedAlarmBackup(
            alarms,
            document.adjustments.map { it.toModel() },
            document.links.map { it.toModel() }
        )
    }

    private fun decodeLegacyAlarmList(root: JsonArray): DecodedAlarmBackup {
        val entities = jsonFormatter.decodeFromJsonElement<List<AlarmEntity>>(root)
        require(root.size == entities.size) { "旧版闹钟备份格式无效" }
        val zone = ZoneId.systemDefault()
        val now = LocalDateTime.now(zone)
        val alarms = entities.mapIndexed { index, entity ->
            val fields = root[index].jsonObject
            val local = Instant.ofEpochMilli(entity.timeInMillis).atZone(zone)
            val minute = fields["timeMinute"]?.let { value ->
                if (value == JsonNull) null else value.jsonPrimitive.int
            } ?: local.hour * 60 + local.minute
            require(minute in 0..1439) { "旧版备份中的闹钟时间必须在一天之内" }
            val rule = fields["rule"]?.let { value ->
                if (value == JsonNull) null else AlarmRule.valueOf(value.jsonPrimitive.content)
            } ?: if (entity.days.any { it }) AlarmRule.WEEKLY else AlarmRule.ONCE
            val storedDate = fields["oneShotDate"]?.let { value ->
                if (value == JsonNull) null else value.jsonPrimitive.content
            }
            val oneShotDate = if (rule == AlarmRule.ONCE) {
                storedDate ?: nextOnceDate(minute, now)
            } else null
            AlarmData(
                id = entity.id,
                name = entity.name,
                time = Calendar.getInstance(TimeZone.getTimeZone(zone.id)).apply {
                    timeInMillis = entity.timeInMillis
                    set(Calendar.HOUR_OF_DAY, minute / 60)
                    set(Calendar.MINUTE, minute % 60)
                    set(Calendar.SECOND, 0)
                    set(Calendar.MILLISECOND, 0)
                },
                isEnabled = entity.isEnabled,
                days = entity.days.toMutableList(),
                isVibrate = entity.isVibrate,
                sound = decodeSound(entity.sound),
                rule = rule,
                oneShotDate = oneShotDate
            )
        }
        return DecodedAlarmBackup(alarms, emptyList(), emptyList())
    }

    private fun BackupAlarm.toModel(rule: AlarmRule, now: LocalDateTime) = AlarmData(
        id = id,
        name = name,
        time = Calendar.getInstance(TimeZone.getTimeZone(ZoneId.systemDefault().id)).apply {
            timeInMillis = this@toModel.timeInMillis
            set(Calendar.HOUR_OF_DAY, timeMinute / 60)
            set(Calendar.MINUTE, timeMinute % 60)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        },
        isEnabled = isEnabled,
        days = days.toMutableList(),
        isVibrate = isVibrate,
        sound = decodeSound(sound),
        rule = rule,
        oneShotDate = if (rule == AlarmRule.ONCE) oneShotDate ?: nextOnceDate(timeMinute, now) else null
    )

    private fun decodeSound(encoded: String?): SoundData? {
        if (encoded == null) return null
        return SoundData.decode(encoded)
            ?: throw IllegalArgumentException("备份中的闹钟铃声数据无效")
    }
    private fun nextOnceDate(minute: Int, now: LocalDateTime): String {
        val candidate = now.toLocalDate().atTime(minute / 60, minute % 60)
        return (if (candidate.isAfter(now)) candidate.toLocalDate() else candidate.toLocalDate().plusDays(1)).toString()
    }

    private fun AlarmEntity.toBackup() = BackupAlarm(
        id = id,
        name = name,
        timeInMillis = timeInMillis,
        isEnabled = isEnabled,
        days = days,
        isVibrate = isVibrate,
        sound = sound,
        rule = rule,
        oneShotDate = oneShotDate,
        timeMinute = timeMinute
    )

    private fun DateAdjustmentEntity.toBackup() = BackupAdjustment(id, alarmId, startDate, endDate, mode, value)
    private fun AlarmLinkEntity.toBackup() = BackupLink(id, alarmId, entityId, name, offsetMinutes)
    private fun BackupAdjustment.toModel() = DateAdjustment(id, alarmId, startDate, endDate, AdjustmentMode.valueOf(mode), value)
    private fun BackupLink.toModel() = AlarmLink(id, alarmId, entityId, name, offsetMinutes)

    private data class DecodedAlarmBackup(
        val alarms: List<AlarmData>,
        val adjustments: List<DateAdjustment>,
        val links: List<AlarmLink>
    )

    @Serializable
    private data class AlarmBackupDocument(
        val formatVersion: Int,
        val alarms: List<BackupAlarm>,
        val adjustments: List<BackupAdjustment>,
        val links: List<BackupLink>
    )

    @Serializable
    private data class BackupAlarm(
        val id: Int,
        val name: String?,
        val timeInMillis: Long,
        val isEnabled: Boolean,
        val days: List<Boolean>,
        val isVibrate: Boolean,
        val sound: String?,
        val rule: String,
        val oneShotDate: String?,
        val timeMinute: Int
    )

    @Serializable
    private data class BackupAdjustment(
        val id: Long,
        val alarmId: Int,
        val startDate: String,
        val endDate: String,
        val mode: String,
        val value: Int
    )

    @Serializable
    private data class BackupLink(
        val id: Long,
        val alarmId: Int,
        val entityId: String,
        val name: String,
        val offsetMinutes: Int
    )

    private companion object {
        const val BACKUP_VERSION = 1
    }
}

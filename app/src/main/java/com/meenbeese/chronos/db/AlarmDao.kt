package com.meenbeese.chronos.db

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface AlarmDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(alarm: AlarmEntity): Long
    @Update suspend fun update(alarm: AlarmEntity)
    @Delete suspend fun delete(alarm: AlarmEntity)
    @Query("SELECT * FROM alarms WHERE id = :id") suspend fun getAlarmById(id: Int): AlarmEntity?
    @Query("SELECT * FROM alarms ORDER BY timeInMillis ASC") suspend fun getAllAlarmsDirect(): List<AlarmEntity>
    @Query("SELECT id FROM alarms WHERE rule = 'ONCE' AND isEnabled = 0") suspend fun disabledOnceIds(): List<Int>
    @Query("SELECT * FROM alarms ORDER BY timeInMillis ASC") fun observeAlarms(): Flow<List<AlarmEntity>>

    @Insert(onConflict = OnConflictStrategy.ABORT) suspend fun insertAdjustment(value: DateAdjustmentEntity): Long
    @Update suspend fun updateAdjustment(value: DateAdjustmentEntity)
    @Query("DELETE FROM alarm_overrides WHERE id = :id") suspend fun deleteAdjustment(id: Long)
    @Query("SELECT * FROM alarm_overrides WHERE id = :id") suspend fun adjustment(id: Long): DateAdjustmentEntity?
    @Query("SELECT * FROM alarm_overrides WHERE alarmId = :alarmId ORDER BY startDate") suspend fun adjustments(alarmId: Int): List<DateAdjustmentEntity>
    @Query("SELECT * FROM alarm_overrides ORDER BY alarmId, startDate") fun observeAdjustments(): Flow<List<DateAdjustmentEntity>>
    @Query("DELETE FROM alarm_overrides WHERE alarmId = :alarmId") suspend fun deleteAlarmAdjustments(alarmId: Int)
    @Query("DELETE FROM alarm_overrides") suspend fun deleteAllAdjustments()

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertLink(value: AlarmLinkEntity): Long
    @Update suspend fun updateLink(value: AlarmLinkEntity)
    @Query("DELETE FROM alarm_links WHERE id = :id") suspend fun deleteLink(id: Long)
    @Query("SELECT * FROM alarm_links WHERE id = :id") suspend fun link(id: Long): AlarmLinkEntity?
    @Query("SELECT * FROM alarm_links WHERE alarmId = :alarmId ORDER BY id") suspend fun links(alarmId: Int): List<AlarmLinkEntity>
    @Query("SELECT * FROM alarm_links ORDER BY alarmId, id") fun observeLinks(): Flow<List<AlarmLinkEntity>>
    @Query("SELECT * FROM sync_outbox ORDER BY alarmId") fun observeOutbox(): Flow<List<SyncOutboxEntity>>

    @Query("DELETE FROM alarm_links WHERE alarmId = :alarmId") suspend fun deleteAlarmLinks(alarmId: Int)
    @Query("DELETE FROM alarm_links") suspend fun deleteAllLinks()

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putOutbox(value: SyncOutboxEntity)
    @Query("SELECT * FROM sync_outbox WHERE alarmId = :alarmId") suspend fun outbox(alarmId: Int): SyncOutboxEntity?
    @Query("SELECT * FROM sync_outbox ORDER BY alarmId") suspend fun allOutbox(): List<SyncOutboxEntity>
    @Query("UPDATE sync_outbox SET syncStatus = 'SYNCED', errorMessage = NULL, coverageUntil = :coverageUntil WHERE alarmId = :alarmId AND revision = :revision") suspend fun acknowledgeOutbox(alarmId: Int, revision: Long, coverageUntil: Long): Int
    @Query("UPDATE sync_outbox SET syncStatus = 'FAILED', errorMessage = :message WHERE alarmId = :alarmId") suspend fun failOutbox(alarmId: Int, message: String)

    @Query("SELECT * FROM holiday_days WHERE year = :year") suspend fun holidayDays(year: Int): List<HolidayDayEntity>
    @Query("SELECT * FROM holiday_days") suspend fun holidayDaysForScheduling(): List<HolidayDayEntity>
    @Query("SELECT * FROM holiday_days") fun observeHolidayDays(): Flow<List<HolidayDayEntity>>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putHolidayDays(days: List<HolidayDayEntity>)
    @Query("DELETE FROM holiday_days WHERE year = :year") suspend fun deleteHolidayYear(year: Int)

    @Query("SELECT * FROM alarm_replicas") suspend fun replicas(): List<AlarmReplicaEntity>
    @Query("SELECT * FROM alarm_replicas WHERE id=:id") suspend fun replica(id: String): AlarmReplicaEntity?
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putReplica(value: AlarmReplicaEntity)
    @Query("DELETE FROM alarm_replicas") suspend fun clearReplicas()
}

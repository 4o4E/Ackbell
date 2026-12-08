package com.meenbeese.chronos.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "alarm_overrides", indices = [Index(value = ["alarmId", "startDate", "endDate"], unique = true)])
data class DateAdjustmentEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val alarmId: Int,
    val startDate: String,
    val endDate: String,
    val mode: String,
    val value: Int
)

@Entity(tableName = "alarm_links", indices = [Index(value = ["alarmId", "entityId"], unique = true)])
data class AlarmLinkEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val alarmId: Int,
    val entityId: String,
    val name: String,
    val offsetMinutes: Int
)

@Entity(tableName = "sync_outbox")
data class SyncOutboxEntity(
    @PrimaryKey val alarmId: Int,
    val revision: Long,
    val deleted: Boolean,
    val coverageUntil: Long,
    val syncStatus: String,
    val errorMessage: String? = null,
    val payload: String = "[]"
)

@Entity(tableName = "holiday_days", primaryKeys = ["date"])
data class HolidayDayEntity(
    val date: String,
    val year: Int,
    val type: String,
    val sourceVersion: String
)

@Entity(tableName = "alarm_replicas", indices = [Index(value = ["localId"], unique = true)])
data class AlarmReplicaEntity(
    @PrimaryKey val id: String,
    val localId: Int?,
    val revision: Long,
    val pending: String? = null,
    val conflict: Boolean = false
)

package com.meenbeese.chronos.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

import kotlinx.serialization.Serializable

@Serializable
@Entity(tableName = "alarms")
data class AlarmEntity(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val name: String?,
    val timeInMillis: Long,
    val isEnabled: Boolean,
    val days: List<Boolean>,
    val isVibrate: Boolean,
    val sound: String?,
    @ColumnInfo(defaultValue = "'ONCE'") val rule: String = "ONCE",
    val oneShotDate: String? = null,
    @ColumnInfo(defaultValue = "0") val timeMinute: Int = 0,
    @ColumnInfo(defaultValue = "0") val revision: Long = 0
)

package com.meenbeese.chronos.alarm

import com.meenbeese.chronos.data.AlarmData

/** 每条闹钟只允许一种基础重复规则。 */
enum class AlarmRule { ONCE, WEEKLY, CHINA_WORKDAY }

enum class AdjustmentMode { PAUSE, SHIFT, TIME, INCLUDE, SKIP }

data class DateAdjustment(
    val id: Long = 0,
    val alarmId: Int,
    val startDate: String,
    val endDate: String,
    val mode: AdjustmentMode,
    val value: Int = 0
)

data class AlarmLink(
    val id: Long = 0,
    val alarmId: Int,
    val entityId: String,
    val name: String,
    val offsetMinutes: Int
)

data class AlarmPlan(
    val alarm: AlarmData,
    val adjustments: List<DateAdjustment>,
    val links: List<AlarmLink>,
    val nextAt: Long?,
    val nextBaseDate: String?,
    val problem: String?,
    val syncStatus: String,
    val linkNextAt: Map<String, Long>
)

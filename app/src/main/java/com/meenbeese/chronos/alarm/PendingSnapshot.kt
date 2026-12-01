package com.meenbeese.chronos.alarm

data class PendingSnapshot(
    val alarmId: Int,
    val revision: Long,
    val deleted: Boolean,
    val coverageUntil: Long,
    val instances: List<PendingInstance>
)

data class PendingInstance(val atUtc: Long, val entityId: String, val offsetMinutes: Int)

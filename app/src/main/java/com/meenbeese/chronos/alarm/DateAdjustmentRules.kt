package com.meenbeese.chronos.alarm

import java.time.LocalDate

/** 调整区间首尾均包含，因此共用端点也属于冲突。 */
internal fun DateAdjustment.overlaps(other: DateAdjustment): Boolean =
    !LocalDate.parse(endDate).isBefore(LocalDate.parse(other.startDate)) &&
        !LocalDate.parse(startDate).isAfter(LocalDate.parse(other.endDate))

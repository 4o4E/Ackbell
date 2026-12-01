package com.meenbeese.chronos.data

import android.os.Parcelable
import com.meenbeese.chronos.alarm.AlarmRule
import com.meenbeese.chronos.db.AlarmEntity
import kotlinx.parcelize.Parcelize
import java.util.Calendar

@Parcelize
class AlarmData(
    var id: Int,
    var name: String? = null,
    var time: Calendar = Calendar.getInstance(),
    var isEnabled: Boolean = true,
    var days: MutableList<Boolean> = MutableList(7) { false },
    var isVibrate: Boolean = true,
    var sound: SoundData? = null,
    var rule: AlarmRule = if (days.any { it }) AlarmRule.WEEKLY else AlarmRule.ONCE,
    var oneShotDate: String? = null
) : Parcelable {
    val timeMinute: Int
        get() = time.get(Calendar.HOUR_OF_DAY) * 60 + time.get(Calendar.MINUTE)


}

fun AlarmData.toEntity(): AlarmEntity {
    val minuteOfDay = time.get(Calendar.HOUR_OF_DAY) * 60 + time.get(Calendar.MINUTE)
    val storedOneShotDate = if (rule == AlarmRule.ONCE) {
        oneShotDate ?: java.time.Instant.ofEpochMilli(time.timeInMillis)
            .atZone(java.time.ZoneId.systemDefault()).toLocalDate().toString()
    } else null
    return AlarmEntity(
        id = id,
        name = name,
        timeInMillis = time.timeInMillis,
        isEnabled = isEnabled,
        days = days,
        isVibrate = isVibrate,
        sound = sound?.encode(),
        rule = rule.name,
        oneShotDate = storedOneShotDate,
        timeMinute = minuteOfDay
    )
}

fun AlarmEntity.toData(): AlarmData {
    val calendar = Calendar.getInstance().apply {
        timeInMillis = this@toData.timeInMillis
        set(Calendar.HOUR_OF_DAY, timeMinute / 60)
        set(Calendar.MINUTE, timeMinute % 60)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }
    return AlarmData(
        id = id,
        name = name,
        time = calendar,
        isEnabled = isEnabled,
        days = days.toMutableList(),
        isVibrate = isVibrate,
        sound = sound?.let(SoundData::decode),
        rule = AlarmRule.valueOf(rule),
        oneShotDate = oneShotDate
    )
}

package chronos.reminders

import kotlinx.serialization.Serializable
import kotlinx.coroutines.flow.StateFlow

@Serializable enum class AlarmRepeat { ONCE, WEEKLY, CHINA_WORKDAY }
@Serializable enum class AlarmChange { PAUSE, SHIFT, TIME, INCLUDE, SKIP }
@Serializable data class AlarmAdjustment(val start: String, val end: String, val mode: AlarmChange, val value: Int = 0)

val AlarmChange.isCalendarException: Boolean get() = this == AlarmChange.INCLUDE || this == AlarmChange.SKIP
@Serializable data class HomeAction(val id: String, val name: String)
@Serializable data class AlarmAction(val action: HomeAction, val offset: Int)
@Serializable data class AlarmSound(val id: String, val name: String)
@Serializable data class AlarmDevice(val id: String, val name: String, val sounds: List<AlarmSound>)

@Serializable data class AlarmRuleData(
    val id: String,
    val executor: String,
    val title: String,
    val minute: Int,
    val repeat: AlarmRepeat,
    val date: String? = null,
    val days: Set<Int> = emptySet(),
    val enabled: Boolean = true,
    val vibrate: Boolean = true,
    val sound: AlarmSound? = null,
    val adjustments: List<AlarmAdjustment> = emptyList(),
    val actions: List<AlarmAction> = emptyList()
)

@Serializable data class AlarmRecord(
    val rule: AlarmRuleData,
    val revision: Long,
    val holder: String,
    val epoch: Long = 1,
    val deleted: Boolean = false,
    val applied: Long? = null,
    val nextAt: Long? = null,
    val failure: String? = null,
    val consumed: Boolean = false,
    val houseVersion: Long? = null,
    val houseError: String? = null
)

@Serializable data class AlarmWrite(val rule: AlarmRuleData, val revision: Long, val deleted: Boolean = false)
@Serializable data class AlarmWriteReply(val record: AlarmRecord, val conflict: Boolean = false)
@Serializable data class AlarmSyncRequest(val cursor: Long)
@Serializable data class AlarmSyncReply(val cursor: Long, val records: List<AlarmRecord>, val devices: List<AlarmDevice>, val actions: List<HomeAction>, val homeEnabled: Boolean)
@Serializable data class AlarmRegistration(val device: AlarmDevice, val credential: String)
@Serializable enum class AlarmReceiptKind { APPLIED, FAILED, REVOKED, CONSUMED }
@Serializable data class HomeOccurrence(val alarmAt: Long, val actionId: String)
@Serializable data class AlarmReceipt(
    val deviceId: String, val credential: String, val alarmId: String, val revision: Long, val epoch: Long,
    val kind: AlarmReceiptKind, val nextAt: Long? = null, val error: String? = null,
    val coverage: Long = 0, val instances: List<HomeOccurrence> = emptyList()
)

data class AlarmPreview(val nextAt: Long?, val baseDate: String? = null, val problem: String? = null)
data class AlarmDraft(val rule: AlarmRuleData, val revision: Long, val conflict: Boolean = false, val deleted: Boolean = false)
data class AlarmView(
    val records: List<AlarmRecord> = emptyList(), val devices: List<AlarmDevice> = emptyList(),
    val actions: List<HomeAction> = emptyList(), val drafts: Map<String, AlarmDraft> = emptyMap(),
    val localDevice: AlarmDevice? = null, val homeEnabled: Boolean = false, val error: String? = null
)

interface SharedAlarmControl {
    val alarms: StateFlow<AlarmView>
    suspend fun syncAlarms()
    suspend fun saveAlarm(write: AlarmWrite)
    suspend fun resolveAlarm(id: String, keepLocal: Boolean)
    suspend fun previewAlarm(rule: AlarmRuleData): AlarmPreview
}

const val DEFAULT_ALARM_SOUND = "default"

package chronos.reminders.server

import chronos.reminders.*
import java.nio.file.Path
import kotlin.test.*
import org.junit.jupiter.api.io.TempDir

class AlarmServiceTest {
    @TempDir lateinit var temp: Path
    private val path get() = temp.resolve("rules.sqlite")
    private val now = 1_800_000_000_000L
    private val a = "phone"
    private val b = "tablet"
    private fun secret(device: String) = device.repeat(8)
    private val sound = AlarmSound(DEFAULT_ALARM_SOUND, "默认")
    private val rule = AlarmRuleData("wake", a, "起床", 520, AlarmRepeat.WEEKLY, days = setOf(1), sound = sound)
    private fun AlarmService.registerBoth() {
        for (id in listOf(a, b)) register(AlarmRegistration(AlarmDevice(id, id, listOf(sound)), secret(id)))
    }
    private fun receipt(record: AlarmRecord, kind: AlarmReceiptKind, device: String = record.holder, at: Long? = now + 120_000) =
        AlarmReceipt(device, secret(device), record.rule.id, record.revision, record.epoch, kind, at, coverage = now + 360_000)

    @Test fun oldDeviceMustReleaseBeforeNewDeviceAppliesAndAckCannotBeForged() {
        val second = AlarmService(path, now = { now }).use { service ->
            service.registerBoth()
            val first = service.write(AlarmWrite(rule, 0)).record
            val ready = service.report(receipt(first, AlarmReceiptKind.APPLIED))
            val seen = service.sync(AlarmSyncRequest(0)).cursor
            val pending = service.write(AlarmWrite(rule.copy(executor = b), ready.revision)).record
            assertEquals(a, pending.holder)
            assertEquals(ready.nextAt, pending.nextAt)
            assertEquals(listOf(pending), service.sync(AlarmSyncRequest(seen)).records)
            assertFailsWith<ServerException> { service.report(receipt(pending, AlarmReceiptKind.APPLIED, b)) }
            assertFailsWith<ServerException> { service.report(receipt(pending, AlarmReceiptKind.REVOKED).copy(credential = "unrelated".repeat(6))) }
            service.report(receipt(pending, AlarmReceiptKind.REVOKED))
        }
        AlarmService(path, now = { now }).use { recovered ->
            val remaining = recovered.sync(AlarmSyncRequest(0)).records.single()
            assertEquals(second, remaining)
            assertEquals(b, remaining.holder)
            assertNull(remaining.applied)
            val active = recovered.report(receipt(remaining, AlarmReceiptKind.APPLIED))
            assertEquals(active.revision, active.applied)
            assertFailsWith<ServerException> { recovered.report(receipt(remaining, AlarmReceiptKind.REVOKED, a)) }
        }
    }

    @Test fun weeklyExceptionsSurviveSyncAndCannotOverlapARangeAdjustment() {
        AlarmService(path, now = { now }).use { service ->
            service.registerBoth()
            val changes = listOf(
                AlarmAdjustment("2027-01-18", "2027-01-18", AlarmChange.SKIP),
                AlarmAdjustment("2027-01-19", "2027-01-19", AlarmChange.INCLUDE)
            )
            val inserted = service.write(AlarmWrite(rule.copy(adjustments = changes), 0)).record
            assertEquals(changes, service.sync(AlarmSyncRequest(0)).records.single().rule.adjustments)
            assertFailsWith<RequestInvalid> {
                val collision = AlarmAdjustment("2027-01-19", "2027-01-21", AlarmChange.PAUSE)
                service.write(AlarmWrite(rule.copy(adjustments = changes + collision), inserted.revision))
            }
        }
    }

    @Test fun racingEditsAndDeviceFailuresKeepTheLastAppliedTime() {
        AlarmService(path, now = { now }).use { service ->
            service.registerBoth()
            val first = service.write(AlarmWrite(rule, 0)).record
            val ready = service.report(receipt(first, AlarmReceiptKind.APPLIED))
            val pc = service.write(AlarmWrite(rule.copy(minute = 530), ready.revision)).record
            val phone = service.write(AlarmWrite(rule.copy(minute = 510), ready.revision))
            assertTrue(phone.conflict)
            assertEquals(pc, phone.record)
            val failed = service.report(receipt(pc, AlarmReceiptKind.FAILED).copy(error = "精确闹钟权限不足"))
            assertEquals("精确闹钟权限不足", failed.failure)
            assertEquals(ready.revision, failed.applied)
            assertEquals(ready.nextAt, failed.nextAt)
            assertFailsWith<RequestInvalid> {
                val overlapping = listOf(AlarmAdjustment("2026-12-05", "2026-12-10", AlarmChange.PAUSE), AlarmAdjustment("2026-12-10", "2026-12-12", AlarmChange.SHIFT, 10))
                service.write(AlarmWrite(rule.copy(adjustments = overlapping), pc.revision))
            }
        }
    }

    @Test fun deletingAnOfflineUnpublishedAlarmDoesNotBlockFutureUploadsOrReviveIt() {
        AlarmService(path, now = { now }).use { service ->
            service.registerBoth()
            val delete = AlarmWrite(rule, 0, deleted = true)
            val removed = service.write(delete).record
            assertTrue(removed.deleted)
            assertEquals(removed, service.write(delete).record)
            assertTrue(service.write(AlarmWrite(rule, 0)).conflict)
            assertFalse(service.write(AlarmWrite(rule.copy(id = "work"), 0)).record.deleted)
        }
    }

    @Test fun offlineOnceCanFinishBeforeItsFirstReceiptAndCannotBeRevivedByAnOldReceipt() {
        AlarmService(path, now = { now }).use { service ->
            service.registerBoth()
            val once = rule.copy(repeat = AlarmRepeat.ONCE, date = "2027-01-15")
            val saved = service.write(AlarmWrite(once, 0)).record
            val finished = service.report(receipt(saved, AlarmReceiptKind.CONSUMED))
            assertTrue(finished.consumed)
            assertEquals(saved.revision, finished.applied)
            assertNull(finished.nextAt)
            assertEquals(finished, service.report(receipt(saved, AlarmReceiptKind.APPLIED)))
            assertEquals(finished, service.sync(AlarmSyncRequest(0)).records.single())
        }
    }

    @Test fun houseDispatchFollowsAcknowledgedVersionWithNoReplayOrExpiredCatchUp() {
        var time = now
        val action = HomeAction("script.wake_pc", "开电脑")
        val linked = rule.copy(actions = listOf(AlarmAction(action, -1)))
        val home = HomeConfig("http://ha.example", "unused", listOf(action))
        val calls = ArrayList<String>()
        fun open() = AlarmService(path, home, { time }, { _, id -> calls += id }, autoDispatch = false)
        open().use { service ->
            service.registerBoth()
            val first = service.write(AlarmWrite(linked, 0)).record
            val original = receipt(first, AlarmReceiptKind.APPLIED).copy(instances = listOf(HomeOccurrence(now + 120_000, action.id)))
            service.report(original)
            val later = service.write(AlarmWrite(linked.copy(minute = 530), 1)).record
            assertEquals(1L, later.houseVersion)
            val ack = receipt(later, AlarmReceiptKind.APPLIED).copy(instances = listOf(HomeOccurrence(now + 180_000, action.id), HomeOccurrence(now + 240_000, action.id)))
            service.report(ack)
            service.report(ack)
            time = now + 60_000
            service.dispatchDue(); assertEquals(emptyList(), calls)
            time = now + 120_000
            service.dispatchDue(); service.dispatchDue()
            assertEquals(listOf(action.id), calls)
        }
        time = now + 181_000
        open().use { service -> service.dispatchDue(); assertEquals(listOf(action.id), calls) }
    }
}

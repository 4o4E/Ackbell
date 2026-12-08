package com.meenbeese.chronos.alarm

import android.os.ParcelFileDescriptor
import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import chronos.reminders.AlarmAdjustment
import chronos.reminders.AlarmChange
import chronos.reminders.AlarmRepeat
import chronos.reminders.AlarmRuleData
import chronos.reminders.AlarmWrite
import chronos.reminders.Connection
import chronos.reminders.ReminderClient
import chronos.reminders.ReminderDatabase
import chronos.reminders.SecretStore
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AndroidAlarmControlTest {
    @Test fun localCreationMoveAndCancellationUseTheAndroidSchedulerWithoutABackend() = runBlocking {
        val instrument = InstrumentationRegistry.getInstrumentation()
        val context = instrument.targetContext
        val zone = ZoneId.systemDefault()
        val next = LocalDateTime.now(zone).plusHours(2).withSecond(0).withNano(0)
        val packageName = context.packageName
        val db = Room.inMemoryDatabaseBuilder<ReminderDatabase>(context).setDriver(BundledSQLiteDriver())
            .setQueryCoroutineContext(Dispatchers.IO).build()
        fun scheduledTimes() = ParcelFileDescriptor.AutoCloseInputStream(instrument.uiAutomation.executeShellCommand("dumpsys alarm"))
            .bufferedReader().useLines { lines ->
                lines.takeWhile { it.trim() != "Removal history:" }.zipWithNext().mapNotNull { (header, tag) ->
                    if (tag.trim().startsWith("tag=*walarm*:$packageName/") && "AlarmReceiver" in tag)
                        Regex("origWhen (\\d+)").find(header)?.groupValues?.get(1)?.toLong() else null
                }.toSet()
            }
        val secrets = object : SecretStore {
            override fun get(): Connection? = null
            override fun set(connection: Connection) = error("测试不应保存后端凭证")
        }
        val reminders = ReminderClient(db, secrets, "离线验收")
        val control = AndroidAlarmControl(context, reminders)
        val rule = AlarmRuleData(UUID.randomUUID().toString(), reminders.loadIdentity().id, "离线时间调整验收", next.hour * 60 + next.minute,
            AlarmRepeat.ONCE, next.toLocalDate().toString())
        try {
            control.load()
            control.saveAlarm(AlarmWrite(rule, 0))
            val original = next.atZone(zone).toInstant().toEpochMilli()
            assertTrue(original in scheduledTimes())
            val date = next.toLocalDate().toString()
            val edited = rule.copy(adjustments = listOf(AlarmAdjustment(date, date, AlarmChange.SHIFT, 10)))
            control.saveAlarm(AlarmWrite(edited, 0))
            val at = next.plusMinutes(10).atZone(zone).toInstant().toEpochMilli()
            assertEquals(at, control.previewAlarm(control.alarms.value.drafts.getValue(rule.id).rule).nextAt)
            val afterMove = scheduledTimes()
            assertTrue(at in afterMove)
            assertFalse(original in afterMove)
            control.saveAlarm(AlarmWrite(edited, 0, deleted = true))
            assertFalse(at in scheduledTimes())
        } finally {
            control.saveAlarm(AlarmWrite(rule, 0, deleted = true))
            db.close()
        }
    }
}

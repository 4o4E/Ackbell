package com.meenbeese.chronos.db

import android.database.Cursor
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AlarmDatabaseMigrationTest {
    private val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        AlarmDatabase::class.java,
        emptyList(),
        FrameworkSQLiteOpenHelperFactory()
    )

    @Test
    fun v1OnceAndWeeklyRowsKeepLegacySettingsAndGetV2RuleFields() {
        val zone = ZoneId.systemDefault()
        val target = LocalDateTime.now(zone).plusHours(2).withMinute(31).withSecond(0).withNano(0)
        val onceAt = target.minusDays(1).atZone(zone).toInstant().toEpochMilli()
        val weeklyAt = Instant.parse("2026-10-28T07:15:00Z").toEpochMilli()
        helper.createDatabase(TEST_DATABASE, 1).apply {
            execSQL(
                "INSERT INTO alarms (id,name,timeInMillis,isEnabled,days,isVibrate,sound) VALUES (1,'one',?,1,'0,0,0,0,0,0,0',0,'legacy-sound')",
                arrayOf(onceAt)
            )
            execSQL(
                "INSERT INTO alarms (id,name,timeInMillis,isEnabled,days,isVibrate,sound) VALUES (2,'weekly',?,1,'0,1,0,0,0,0,0',1,NULL)",
                arrayOf(weeklyAt)
            )
            close()
        }

        val migrated = helper.runMigrationsAndValidate(
            TEST_DATABASE,
            2,
            true,
            AlarmDatabase.MIGRATION_1_2
        )
        migrated.query("SELECT id,name,timeInMillis,isEnabled,days,isVibrate,sound,rule,oneShotDate,timeMinute,revision FROM alarms ORDER BY id").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertLegacyRow(cursor, onceAt, 1, "one", "ONCE", 0, "legacy-sound", target.toLocalDate().toString())
            assertTrue(cursor.moveToNext())
            assertLegacyRow(cursor, weeklyAt, 2, "weekly", "WEEKLY", 1, null, null)
            assertFalse(cursor.moveToNext())
        }
        migrated.close()
    }

    @Test fun v2RuleKeepsItsLocalKeyAndScheduleWhenAddingReplicaStorage() {
        val name = "alarm-replica-migration"
        helper.createDatabase(name, 2).use { db ->
            db.execSQL("INSERT INTO alarms(id,name,timeInMillis,isEnabled,days,isVibrate,sound,rule,oneShotDate,timeMinute,revision) VALUES(13,'wake',1800000000000,1,'0,1,0,0,0,0,0',1,'device-tone','WEEKLY',NULL,520,7)")
            db.execSQL("INSERT INTO alarm_overrides(alarmId,startDate,endDate,mode,value) VALUES(13,'2026-12-05','2026-12-06','SHIFT',10)")
            db.execSQL("INSERT INTO alarm_links(alarmId,entityId,name,offsetMinutes) VALUES(13,'script.wake','启动电脑',-5)")
        }
        helper.runMigrationsAndValidate(name, 3, true, AlarmDatabase.MIGRATION_2_3).use { db ->
            db.query("SELECT a.id,a.sound,o.value,l.offsetMinutes FROM alarms a JOIN alarm_overrides o ON a.id=o.alarmId JOIN alarm_links l ON a.id=l.alarmId").use {
                assertTrue(it.moveToFirst())
                assertEquals(13, it.getInt(0))
                assertEquals("device-tone", it.getString(1))
                assertEquals(10, it.getInt(2))
                assertEquals(-5, it.getInt(3))
            }
            db.query("SELECT id FROM alarm_replicas").use { assertFalse(it.moveToFirst()) }
        }
    }

    private fun assertLegacyRow(
        cursor: Cursor,
        time: Long,
        id: Int,
        name: String,
        rule: String,
        vibrate: Int,
        sound: String?,
        expectedOneShotDate: String?
    ) {
        assertEquals(id, cursor.getInt(cursor.getColumnIndexOrThrow("id")))
        assertEquals(name, cursor.getString(cursor.getColumnIndexOrThrow("name")))
        assertEquals(time, cursor.getLong(cursor.getColumnIndexOrThrow("timeInMillis")))
        assertEquals(1, cursor.getInt(cursor.getColumnIndexOrThrow("isEnabled")))
        assertEquals(if (rule == "ONCE") "0,0,0,0,0,0,0" else "0,1,0,0,0,0,0", cursor.getString(cursor.getColumnIndexOrThrow("days")))
        assertEquals(vibrate, cursor.getInt(cursor.getColumnIndexOrThrow("isVibrate")))
        if (sound == null) assertTrue(cursor.isNull(cursor.getColumnIndexOrThrow("sound")))
        else assertEquals(sound, cursor.getString(cursor.getColumnIndexOrThrow("sound")))
        assertEquals(rule, cursor.getString(cursor.getColumnIndexOrThrow("rule")))
        val local = Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault())
        if (rule == "ONCE") {
            val storedDate = cursor.getString(cursor.getColumnIndexOrThrow("oneShotDate"))
            assertEquals(expectedOneShotDate, storedDate)
            assertTrue(Instant.ofEpochMilli(time).isBefore(Instant.now()))
            val nextAt = LocalDate.parse(storedDate).atTime(local.hour, local.minute)
                .atZone(ZoneId.systemDefault()).toInstant()
            assertTrue(nextAt.isAfter(Instant.now()))
        } else {
            assertTrue(cursor.isNull(cursor.getColumnIndexOrThrow("oneShotDate")))
        }
        assertEquals(local.hour * 60 + local.minute, cursor.getInt(cursor.getColumnIndexOrThrow("timeMinute")))
        assertEquals(1L, cursor.getLong(cursor.getColumnIndexOrThrow("revision")))
    }

    companion object {
        private const val TEST_DATABASE = "alarm-migration-test"
    }
}

package com.meenbeese.chronos.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Database(
    entities = [
        AlarmEntity::class,
        DateAdjustmentEntity::class,
        AlarmLinkEntity::class,
        SyncOutboxEntity::class,
        HolidayDayEntity::class,
        AlarmReplicaEntity::class
    ],
    version = 3,
    exportSchema = true
)
@TypeConverters(Converters::class)
abstract class AlarmDatabase : RoomDatabase() {
    abstract fun alarmDao(): AlarmDao

    companion object {
        private const val DATABASE_NAME = "alarm_database"

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE alarms ADD COLUMN rule TEXT NOT NULL DEFAULT 'ONCE'")
                db.execSQL("ALTER TABLE alarms ADD COLUMN oneShotDate TEXT")
                db.execSQL("ALTER TABLE alarms ADD COLUMN timeMinute INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE alarms ADD COLUMN revision INTEGER NOT NULL DEFAULT 0")
                val now = LocalDateTime.now(ZoneId.systemDefault())

                db.query("SELECT id, timeInMillis, days FROM alarms").use { cursor ->
                    val idColumn = cursor.getColumnIndexOrThrow("id")
                    val timeColumn = cursor.getColumnIndexOrThrow("timeInMillis")
                    val daysColumn = cursor.getColumnIndexOrThrow("days")
                    while (cursor.moveToNext()) {
                        val id = cursor.getInt(idColumn)
                        val millis = cursor.getLong(timeColumn)
                        val days = cursor.getString(daysColumn).split(',').any { it == "1" }
                        val local = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault())
                        val rule = if (days) "WEEKLY" else "ONCE"
                        val candidate = now.toLocalDate().atTime(local.hour, local.minute)
                        val oneShotDate = if (days) null else
                            (if (candidate.isAfter(now)) candidate.toLocalDate() else candidate.toLocalDate().plusDays(1))
                                .format(DateTimeFormatter.ISO_LOCAL_DATE)
                        db.execSQL(
                            "UPDATE alarms SET rule = ?, oneShotDate = ?, timeMinute = ? WHERE id = ?",
                            arrayOf(rule, oneShotDate, local.hour * 60 + local.minute, id)
                        )
                    }
                }

                db.execSQL("CREATE TABLE IF NOT EXISTS alarm_overrides (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, alarmId INTEGER NOT NULL, startDate TEXT NOT NULL, endDate TEXT NOT NULL, mode TEXT NOT NULL, value INTEGER NOT NULL)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_alarm_overrides_alarmId_startDate_endDate ON alarm_overrides(alarmId, startDate, endDate)")
                db.execSQL("CREATE TABLE IF NOT EXISTS alarm_links (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, alarmId INTEGER NOT NULL, entityId TEXT NOT NULL, name TEXT NOT NULL, offsetMinutes INTEGER NOT NULL)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_alarm_links_alarmId_entityId ON alarm_links(alarmId, entityId)")
                db.execSQL("CREATE TABLE IF NOT EXISTS sync_outbox (alarmId INTEGER NOT NULL PRIMARY KEY, revision INTEGER NOT NULL, deleted INTEGER NOT NULL, coverageUntil INTEGER NOT NULL, syncStatus TEXT NOT NULL, errorMessage TEXT, payload TEXT NOT NULL)")
                db.execSQL("CREATE TABLE IF NOT EXISTS holiday_days (date TEXT NOT NULL PRIMARY KEY, year INTEGER NOT NULL, type TEXT NOT NULL, sourceVersion TEXT NOT NULL)")
                db.execSQL("UPDATE alarms SET revision = 1")
                db.execSQL("INSERT INTO sync_outbox (alarmId,revision,deleted,coverageUntil,syncStatus,errorMessage,payload) SELECT id,revision,0,0,'PENDING',NULL,'[]' FROM alarms")
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS alarm_replicas (id TEXT NOT NULL PRIMARY KEY, localId INTEGER, revision INTEGER NOT NULL, pending TEXT, conflict INTEGER NOT NULL)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_alarm_replicas_localId ON alarm_replicas(localId)")
            }
        }

        @Volatile
        private var INSTANCE: AlarmDatabase? = null

        fun getDatabase(context: Context): AlarmDatabase {
            return INSTANCE ?: synchronized(this) {
                val appContext = context.applicationContext
                val deviceContext = appContext.createDeviceProtectedStorageContext()
                if (!deviceContext.databaseList().contains(DATABASE_NAME) &&
                    appContext.databaseList().contains(DATABASE_NAME)
                ) {
                    deviceContext.moveDatabaseFrom(appContext, DATABASE_NAME)
                }

                val instance = Room.databaseBuilder(
                    deviceContext,
                    AlarmDatabase::class.java,
                    DATABASE_NAME
                ).addMigrations(MIGRATION_1_2, MIGRATION_2_3).build()
                INSTANCE = instance
                instance
            }
        }
    }
}

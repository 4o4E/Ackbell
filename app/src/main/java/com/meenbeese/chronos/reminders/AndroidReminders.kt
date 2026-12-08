package com.meenbeese.chronos.reminders

import android.app.*
import android.content.*
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.room.Room
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.work.*
import com.meenbeese.chronos.alarm.AndroidAlarmControl
import com.meenbeese.chronos.activities.MainActivity
import chronos.reminders.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.TimeUnit
import java.io.IOException

object AndroidReminders {
    private const val CH="chronos_reminders"
    private const val TAG="reminder/"
    private val rendering=Mutex()
    private var singleton:ReminderClient?=null
    private var alarmSingleton: AndroidAlarmControl? = null
    @Synchronized internal fun alarms(ctx: Context): AndroidAlarmControl =
        alarmSingleton ?: AndroidAlarmControl(ctx.applicationContext, client(ctx)).also { alarmSingleton = it }
    @Synchronized fun client(ctx:Context):ReminderClient {
        singleton?.let { return it }; val c=ctx.applicationContext
        val db=Room.databaseBuilder<ReminderDatabase>(c,c.noBackupFilesDir.resolve("reminder-cache.db").absolutePath)
            .setDriver(BundledSQLiteDriver()).setQueryCoroutineContext(Dispatchers.IO).build()
        val store=object:SecretStore {
            private val prefs by lazy { EncryptedSharedPreferences.create(c,"reminder_connection",MasterKey.Builder(c).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM) }
            override fun get()=prefs.getString("endpoint",null)?.let { Connection(it,requireNotNull(prefs.getString("token",null))) }
            override fun set(connection:Connection) { check(prefs.edit().putString("endpoint",connection.endpoint).putString("token",connection.token).commit()) { "无法保存连接" }; periodic(c) }
        }
        return ReminderClient(db,store,Build.MODEL,onChanged={ enqueueLocal(c) },onPending={ enqueueSync(c) }).also { singleton=it }
    }
    private fun constraints()=Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
    private fun periodic(c:Context) { WorkManager.getInstance(c).enqueueUniquePeriodicWork("reminder-periodic",ExistingPeriodicWorkPolicy.KEEP,PeriodicWorkRequestBuilder<ReminderSyncWorker>(15,TimeUnit.MINUTES).setConstraints(constraints()).build()) }
    fun resumeSync(c:Context) { periodic(c); enqueueSync(c) }
    fun enqueueSync(c:Context) {
        if (!c.getSystemService(android.os.UserManager::class.java).isUserUnlocked) return
        WorkManager.getInstance(c).enqueueUniqueWork("reminder-upload",ExistingWorkPolicy.APPEND_OR_REPLACE,OneTimeWorkRequestBuilder<ReminderSyncWorker>().setConstraints(constraints()).build())
    }
    fun enqueueLocal(c:Context) { WorkManager.getInstance(c).enqueueUniqueWork("reminder-render",ExistingWorkPolicy.APPEND_OR_REPLACE,OneTimeWorkRequestBuilder<ReminderLocalWorker>().build()) }
    private fun intent(c:Context,i:Item,action:String):PendingIntent {
        val dest=if(action=="detail") MainActivity::class.java else ReminderReceiver::class.java
        val intent=Intent(c,dest).setAction(action).setData(Uri.Builder().scheme("chronos-reminder").authority("record").appendPath(i.ruleId).appendPath(i.at.toString()).appendPath(i.generation.toString()).build())
        val flags=PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        return if(action=="detail") PendingIntent.getActivity(c,0,intent,flags) else PendingIntent.getBroadcast(c,0,intent,flags)
    }
    suspend fun reconcile(c:Context,restored:String?=null)=rendering.withLock {
        val client=client(c); client.tick(); val nm=c.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH,"待处理提醒",NotificationManager.IMPORTANCE_DEFAULT))
        val active=nm.activeNotifications.filter { it.tag?.startsWith(TAG)==true }.associateBy { it.tag!! }
        val wanted=client.visible().associateBy { "$TAG${it.ruleId}/${it.at}" }
        for(tag in active.keys-wanted.keys) nm.cancel(tag,1)
        if(nm.areNotificationsEnabled()) for((tag,i) in wanted) {
            val extras = active[tag]?.notification?.extras
            if (extras?.getLong("chronos-generation", -1) == i.generation && extras.getBoolean("ackbell-record-route") && tag != restored) continue
            val n=NotificationCompat.Builder(c,CH).setSmallIcon(android.R.drawable.ic_popup_reminder).setContentTitle(i.title).setContentText(i.body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(i.body)).setWhen(i.at).setShowWhen(true).setAutoCancel(false)
                .setContentIntent(intent(c,i,"detail")).setDeleteIntent(intent(c,i,"dismiss"))
                .addAction(0,"已读",intent(c,i,"read")).setOnlyAlertOnce(true).setSilent(tag==restored)
                .addExtras(android.os.Bundle().apply { putLong("chronos-generation", i.generation); putBoolean("ackbell-record-route", true) }).build()
            nm.notify(tag,1,n)
        }
        val am=c.getSystemService(AlarmManager::class.java)
        val alarm=PendingIntent.getBroadcast(c,0,Intent(c,ReminderReceiver::class.java).setAction("due"),PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val next=client.nextWake(); if(next==null) am.cancel(alarm) else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,next,alarm)
    }
}

class ReminderSyncWorker(c:Context,p:WorkerParameters):CoroutineWorker(c,p) {
    override suspend fun doWork():Result = try {
        AndroidReminders.client(applicationContext).sync()
        AndroidReminders.alarms(applicationContext).syncAlarms()
        Result.success()
    } catch(e:IOException) { Result.retry() } catch(e:IllegalStateException) { Result.failure() }
}
class ReminderLocalWorker(c:Context,p:WorkerParameters):CoroutineWorker(c,p) {
    override suspend fun doWork():Result { AndroidReminders.reconcile(applicationContext); return Result.success() }
}
class ReminderReceiver:BroadcastReceiver() {
    override fun onReceive(context:Context,intent:Intent) {
        val c=context.applicationContext; val action=intent.action
        if(action!="read" && action!="dismiss" && action!="due") { AndroidReminders.enqueueLocal(c); return }
        val pending=goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val p=intent.data?.pathSegments
                if(action=="read" && p?.size==3) {
                    val client=AndroidReminders.client(c); val item=client.find(p[0],p[1].toLong()); if(item?.generation==p[2].toLong()) client.mark(item,true)
                }
                AndroidReminders.reconcile(c,if(action=="dismiss" && p?.size==3) "reminder/${p[0]}/${p[1]}" else null)
            } finally { pending.finish() }
        }
    }
}

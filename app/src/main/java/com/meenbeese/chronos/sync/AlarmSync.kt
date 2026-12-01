package com.meenbeese.chronos.sync

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.meenbeese.chronos.alarm.AlarmCoordinator
import com.meenbeese.chronos.alarm.PendingSnapshot
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.Instant
import java.util.UUID
import java.util.concurrent.TimeUnit

/** 真实WorkManager同步；网络错误保留outbox并重试，不参与本地闹钟注册。 */
object AlarmSync {
    private const val PERIODIC = "chronos-ha-periodic-sync"
    private const val IMMEDIATE = "chronos-ha-sync"

    fun enqueue(context: Context) {
        val app = context.applicationContext
        if (!app.getSystemService(android.os.UserManager::class.java).isUserUnlocked) return
        if (HaConnection.load(app) == null) return
        val manager = WorkManager.getInstance(app)
        val network = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
        manager.enqueueUniquePeriodicWork(
            PERIODIC, ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<AlarmSyncWorker>(24, TimeUnit.HOURS)
                .setConstraints(network).build()
        )
        manager.enqueueUniqueWork(
            IMMEDIATE, ExistingWorkPolicy.REPLACE,
            OneTimeWorkRequestBuilder<AlarmSyncWorker>().setConstraints(network).build()
        )
    }

    suspend fun syncNow(context: Context) {
        AlarmSyncWorker.runSync(context.applicationContext)
    }
}

class AlarmSyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = try {
        runSync(applicationContext)
        Result.success()
    } catch (error: CancellationException) {
        throw error
    } catch (error: HaAuthenticationException) {
        SyncFailureNotifier.show(applicationContext, error.message ?: "Home Assistant认证失败")
        Result.failure()
    } catch (error: IllegalArgumentException) {
        Result.failure()
    } catch (error: Exception) {
        Result.retry()
    }

    companion object {
        private val syncMutex = Mutex()

        suspend fun runSync(context: Context) = syncMutex.withLock {
            val settings = HaConnection.load(context) ?: return@withLock
            val coordinator = AlarmCoordinator.get(context)
            coordinator.refreshSyncSnapshots()
            val snapshots = coordinator.snapshots()
            val installationPrefs = context.getSharedPreferences("chronos_installation", Context.MODE_PRIVATE)
            val installationId = installationPrefs.getString("id", null) ?: UUID.randomUUID().toString().also {
                check(installationPrefs.edit().putString("id", it).commit()) {
                    "无法持久化同步安装标识"
                }
            }
            snapshots.forEach { snapshot ->
                try {
                    val acknowledgement = postSnapshot(settings, installationId, snapshot)
                    if (acknowledgement.first) {
                        coordinator.acknowledge(snapshot.alarmId, snapshot.revision, acknowledgement.second)
                    } else {
                        // HA已记录更高版本：不以旧响应确认本地版本，保留pending并重试最新快照。
                        throw IllegalStateException("Home Assistant持有更新的安排版本")
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: HaAuthenticationException) {
                    coordinator.syncFailed(snapshot.alarmId, error.message ?: "认证失败")
                    throw error
                } catch (error: HaHttpException) {
                    coordinator.syncFailed(snapshot.alarmId, error.message ?: "Home Assistant请求失败")
                    if (error.statusCode in 400..499) throw IllegalArgumentException("Home Assistant拒绝同步（HTTP ${error.statusCode}）", error)
                    throw error
                } catch (error: Exception) {
                    coordinator.syncFailed(snapshot.alarmId, error.message ?: "同步失败")
                    throw error
                }
            }
        }

        private suspend fun postSnapshot(settings: HaSettings, installId: String, snapshot: PendingSnapshot): Pair<Boolean, Long> = withContext(Dispatchers.IO) {
            val instances = JSONArray()
            snapshot.instances.forEach { instance ->
                instances.put(JSONObject().put("at_utc", Instant.ofEpochMilli(instance.atUtc).toString())
                    .put("entity_id", instance.entityId).put("offset_minutes", instance.offsetMinutes))
            }
            val request = JSONObject().put("installation_id", installId).put("alarm_id", snapshot.alarmId)
                .put("revision", snapshot.revision).put("deleted", snapshot.deleted)
                .put("coverage_until", Instant.ofEpochMilli(snapshot.coverageUntil).toString())
                .put("instances", instances)
            val connection = HaConnection.open(settings, "/api/chronos_alarm/snapshots", "POST")
            try {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                connection.outputStream.use { it.write(request.toString().toByteArray(Charsets.UTF_8)) }
                val response = JSONObject(HaConnection.response(connection))
                val revision = response.getLong("revision")
                val accepted = response.getBoolean("accepted") && revision == snapshot.revision
                val coverage = Instant.parse(response.getString("coverage_until")).toEpochMilli()
                if (accepted && !snapshot.deleted && coverage < snapshot.coverageUntil) {
                    throw IllegalStateException("Home Assistant确认覆盖期短于提交范围")
                }
                accepted to coverage
            } finally { connection.disconnect() }
        }
    }
}

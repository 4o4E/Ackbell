package chronos.reminders.server

import chronos.reminders.*
import io.ktor.http.HttpStatusCode
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.security.MessageDigest
import java.sql.DriverManager
import java.time.Duration
import java.time.DateTimeException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.io.path.createDirectories
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal data class HomeConfig(val endpoint: String, val token: String, val actions: List<HomeAction>) {
    companion object {
        fun read(env: Map<String, String>): HomeConfig? {
            val endpoint = env["CHRONOS_HA_URL"]?.trim().orEmpty()
            if (endpoint.isEmpty()) return null
            val uri = URI(endpoint)
            require(uri.scheme in setOf("http", "https") && uri.host != null && uri.userInfo == null && uri.rawQuery == null && uri.rawFragment == null) { "CHRONOS_HA_URL must be a service root" }
            val token = env["CHRONOS_HA_TOKEN"].orEmpty()
            require(token.isNotBlank()) { "CHRONOS_HA_TOKEN is required" }
            require(env["CHRONOS_HA_LEGACY_CLEARED"] == "true") { "Cancel legacy HA schedules before enabling backend dispatch" }
            val ids = env["CHRONOS_HA_ACTIONS"].orEmpty().split(',').map(String::trim).filter(String::isNotBlank).distinct()
            require(ids.isNotEmpty() && ids.all { it.matches(Regex("script\\.[a-z0-9_]+")) }) { "CHRONOS_HA_ACTIONS must list allowed script entities" }
            return HomeConfig(endpoint.trimEnd('/'), token, ids.map { HomeAction(it, it.substringAfter('.').replace('_', ' ')) })
        }
    }
}

internal class AlarmService(
    path: java.nio.file.Path, private val home: HomeConfig? = null,
    private val now: () -> Long = System::currentTimeMillis,
    private val invoke: (HomeConfig, String) -> Unit = ::invokeHome,
    autoDispatch: Boolean = true
) : AutoCloseable {
    private val db = DriverManager.getConnection("jdbc:sqlite:${path.toAbsolutePath().also { it.parent.createDirectories() }}")
    private val worker = if (home != null && autoDispatch) Executors.newSingleThreadScheduledExecutor() else null
    private val actions = home?.actions.orEmpty().associateBy(HomeAction::id)

    init {
        db.createStatement().use { s ->
            s.execute("PRAGMA busy_timeout=5000")
            s.execute("PRAGMA journal_mode=WAL")
            s.execute("CREATE TABLE IF NOT EXISTS alarm_devices(id TEXT PRIMARY KEY, secret BLOB NOT NULL, payload TEXT NOT NULL)")
            s.execute("CREATE TABLE IF NOT EXISTS alarm_rules(id TEXT PRIMARY KEY, cursor INTEGER NOT NULL UNIQUE, coverage INTEGER NOT NULL, payload TEXT NOT NULL)")
            s.execute("CREATE TABLE IF NOT EXISTS alarm_jobs(rule_id TEXT NOT NULL, alarm_at INTEGER NOT NULL, action TEXT NOT NULL, due INTEGER NOT NULL, status TEXT NOT NULL, PRIMARY KEY(rule_id,alarm_at,action))")
            s.execute("CREATE INDEX IF NOT EXISTS alarm_jobs_due ON alarm_jobs(status,due)")
        }
        if (home != null) {
            change("UPDATE alarm_jobs SET status='UNKNOWN' WHERE status='CLAIMED'")
            change("UPDATE alarm_jobs SET status='EXPIRED' WHERE status='PENDING' AND due<=?", now())
            worker?.scheduleWithFixedDelay({
                try { dispatchDue() } catch (failure: Exception) {
                    System.err.println("Ackbell alarm dispatch failed: ${failure.javaClass.simpleName}")
                }
            }, 0, 1, TimeUnit.SECONDS)
        }
    }

    fun register(request: AlarmRegistration) = tx {
        val d = request.device
        requireRequest(isAlarmKey(d.id) && d.name.isNotBlank() && d.name.length <= 120 && d.sounds.size <= 1024 &&
            d.sounds.all { isAlarmKey(it.id) && it.name.isNotBlank() && it.name.length <= 250 } && d.sounds.distinctBy { it.id }.size == d.sounds.size && d.sounds.any { it.id == DEFAULT_ALARM_SOUND }) { "闹钟设备资料无效" }
        val digest = digest(request.credential)
        val old = query("SELECT secret FROM alarm_devices WHERE id=?", d.id) { it.getBytes(1) }.singleOrNull()
        if (old != null && !MessageDigest.isEqual(old, digest)) forbidden()
        change("INSERT INTO alarm_devices VALUES(?,?,?) ON CONFLICT(id) DO UPDATE SET payload=excluded.payload", d.id, digest, ServerJson.encodeToString(d))
    }

    fun sync(request: AlarmSyncRequest): AlarmSyncReply = tx {
        val latest = cursor()
        requireRequest(request.cursor in 0..latest) { "闹钟游标无效" }
        val rules = query("SELECT payload FROM alarm_rules WHERE cursor>? ORDER BY cursor", request.cursor) { decodeRecord(it.getString(1)) }
        AlarmSyncReply(latest, rules, devices(), actions.values.toList(), home != null)
    }

    fun write(request: AlarmWrite): AlarmWriteReply = tx {
        val old = current(request.rule.id)
        if (old != null && old.revision == request.revision + 1 && old.deleted == request.deleted &&
            (request.deleted || old.rule == request.rule)) return@tx AlarmWriteReply(old)
        if (old != null && old.revision != request.revision) return@tx AlarmWriteReply(old, conflict = true)
        requireRequest(old != null || request.revision == 0L) { "闹钟不存在" }
        requireRequest(old?.deleted != true) { "这条闹钟已删除，请新建规则" }
        val rule = if (request.deleted) old?.rule ?: request.rule else request.rule
        if (old == null && request.deleted) requireRequest(isAlarmKey(rule.id) && devices().any { it.id == rule.executor }) { "待删除的闹钟标识或执行设备无效" }
        if (!request.deleted) {
            try { validateAlarmRule(rule) } catch (e: IllegalArgumentException) { throw RequestInvalid(e.message ?: "闹钟无效") }
            catch (_: DateTimeException) { throw RequestInvalid("闹钟日期无效") }
            val target = devices().firstOrNull { it.id == rule.executor } ?: throw RequestInvalid("请选择已登记的 Android 执行设备")
            requireRequest(rule.sound == null || target.sounds.any { it.id == rule.sound?.id }) { "执行设备不支持所选铃声" }
            // Existing associations may be kept while the deployment is still preparing HA cutover.
            val oldIds = old?.rule?.actions.orEmpty().map { it.action.id }.toSet()
            requireRequest(rule.actions.all { it.action.id in actions || it.action.id in oldIds || home == null && old == null }) { "只能添加允许列表中的家居动作" }
        }
        if (old != null && old.holder != old.rule.executor && rule.executor != old.rule.executor && rule.executor != old.holder) {
            throw ServerException(HttpStatusCode.Conflict, "正在交接执行设备，请等待旧设备撤销")
        }
        if (old != null && !request.deleted && old.rule == rule && !old.consumed) return@tx AlarmWriteReply(old)
        val record = if (old == null) AlarmRecord(rule, 1, rule.executor, deleted = request.deleted) else old.copy(
            rule = rule, revision = Math.incrementExact(old.revision), deleted = request.deleted, failure = null,
            consumed = false, epoch = if (old.rule.executor != rule.executor) Math.incrementExact(old.epoch) else old.epoch
        )
        put(record, coverage(rule.id))
        AlarmWriteReply(record)
    }

    fun report(receipt: AlarmReceipt): AlarmRecord = tx {
        val expected = query("SELECT secret FROM alarm_devices WHERE id=?", receipt.deviceId) { it.getBytes(1) }.singleOrNull()
        if (expected == null || !MessageDigest.isEqual(expected, digest(receipt.credential))) forbidden()
        val record = current(receipt.alarmId) ?: throw RequestInvalid("闹钟不存在")
        if (record.revision != receipt.revision || record.epoch != receipt.epoch || record.holder != receipt.deviceId) {
            throw ServerException(HttpStatusCode.Conflict, "闹钟版本或执行设备已变化")
        }
        val oldCoverage = coverage(record.rule.id)
        val updated = when (receipt.kind) {
            AlarmReceiptKind.REVOKED -> {
                requireRequest(record.holder != record.rule.executor) { "该闹钟无需交接" }
                cancelJobs(record.rule.id)
                record.copy(holder = record.rule.executor, applied = null, nextAt = null, failure = null, houseVersion = null)
            }
            AlarmReceiptKind.FAILED -> record.copy(failure = receipt.error?.take(250) ?: "设备未应用闹钟")
            AlarmReceiptKind.CONSUMED -> {
                requireRequest(record.rule.repeat == AlarmRepeat.ONCE && record.rule.enabled && !record.deleted &&
                    record.holder == record.rule.executor) { "当前规则不是待执行的一次性闹钟" }
                if (record.applied != record.revision) cancelJobs(record.rule.id)
                record.copy(consumed = true, applied = record.revision, nextAt = null, failure = null)
            }
            AlarmReceiptKind.APPLIED -> {
                requireRequest(record.holder == record.rule.executor) { "旧设备须先取消闹钟" }
                val whenNow = now()
                if (record.applied == record.revision && (record.consumed ||
                    record.failure == null && record.nextAt == receipt.nextAt && oldCoverage >= whenNow + 29 * 86_400_000L &&
                    (home == null || record.houseVersion == record.revision))) return@tx record
                requireRequest(receipt.coverage in whenNow..(whenNow + 32 * 86_400_000L) && receipt.instances.size <= 2500) { "确认覆盖期或实例无效" }
                requireRequest(!record.deleted && record.rule.enabled || receipt.nextAt == null && receipt.instances.isEmpty()) { "停用规则不能包含待执行安排" }
                val offsets = record.rule.actions.associate { it.action.id to it.offset }
                cancelJobs(record.rule.id)
                if (home != null) for (item in receipt.instances) {
                    val offset = offsets[item.actionId] ?: throw RequestInvalid("回执引用未关联任务")
                    requireRequest(item.alarmAt in (whenNow - 86_400_000L)..receipt.coverage) { "家居任务超出确认范围" }
                    val due = item.alarmAt + offset * 60_000L
                    if (due > whenNow && due < receipt.coverage && item.actionId in actions) change(
                        "INSERT OR IGNORE INTO alarm_jobs VALUES(?,?,?,?,'PENDING')", record.rule.id, item.alarmAt, item.actionId, due
                    )
                }
                record.copy(applied = record.revision, nextAt = receipt.nextAt, failure = null,
                    houseVersion = record.revision.takeIf { home != null }, houseError = null)
            }
        }
        if (updated != record || receipt.kind == AlarmReceiptKind.APPLIED) put(updated, when (receipt.kind) {
            AlarmReceiptKind.REVOKED -> 0L
            AlarmReceiptKind.APPLIED -> receipt.coverage
            else -> oldCoverage
        })
        updated
    }

    fun dispatchDue() {
        val config = home ?: return
        tx {
            val currentTime = now()
            val jobs = query("SELECT rule_id,alarm_at,action,due FROM alarm_jobs WHERE status='PENDING' AND due<=? ORDER BY due LIMIT 64", currentTime) {
                Job(it.getString(1), it.getLong(2), it.getString(3), it.getLong(4))
            }
            for (job in jobs) {
                // Persist the claim before contacting HA. After an unknown outcome, never retry the same occurrence.
                val eligible = job.due >= currentTime - 5_000 && job.action in actions && coverage(job.rule) > currentTime
                setJob(job, if (eligible) "CLAIMED" else "EXPIRED")
            }
            jobs.filter { it.due >= currentTime - 5_000 && it.action in actions && coverage(it.rule) > currentTime }
        }.forEach { job ->
            try {
                invoke(config, job.action)
                tx { setJob(job, "DONE") }
            } catch (_: Exception) {
                tx {
                    setJob(job, "UNKNOWN")
                    current(job.rule)?.let { put(it.copy(houseError = "家居动作执行结果不明：${job.action}"), coverage(job.rule)) }
                }
            }
        }
    }

    private data class Job(val rule: String, val alarm: Long, val action: String, val due: Long)
    private fun setJob(job: Job, status: String) = change("UPDATE alarm_jobs SET status=? WHERE rule_id=? AND alarm_at=? AND action=?", status, job.rule, job.alarm, job.action)
    private fun cancelJobs(id: String) = change("DELETE FROM alarm_jobs WHERE rule_id=? AND status='PENDING'", id)
    private fun decodeRecord(value: String): AlarmRecord = ServerJson.decodeFromString(value)
    private fun current(id: String) = query("SELECT payload FROM alarm_rules WHERE id=?", id) { decodeRecord(it.getString(1)) }.singleOrNull()
    private fun coverage(id: String) = query("SELECT coverage FROM alarm_rules WHERE id=?", id) { it.getLong(1) }.singleOrNull() ?: 0L
    private fun cursor() = query("SELECT COALESCE(MAX(cursor),0) FROM alarm_rules") { it.getLong(1) }.single()
    private fun devices() = query("SELECT payload FROM alarm_devices ORDER BY id") { ServerJson.decodeFromString<AlarmDevice>(it.getString(1)) }
    private fun put(value: AlarmRecord, coverage: Long) = change(
        "INSERT INTO alarm_rules VALUES(?,?,?,?) ON CONFLICT(id) DO UPDATE SET cursor=excluded.cursor,coverage=excluded.coverage,payload=excluded.payload",
        value.rule.id, Math.incrementExact(cursor()), coverage, ServerJson.encodeToString(value)
    )
    private fun digest(value: String): ByteArray {
        requireRequest(value.length in 32..128) { "设备凭证无效" }
        return MessageDigest.getInstance("SHA-256").digest(value.toByteArray())
    }
    private fun forbidden(): Nothing = throw ServerException(HttpStatusCode.Forbidden, "设备凭证不匹配")
    private inline fun requireRequest(ok: Boolean, message: () -> String) { if (!ok) throw RequestInvalid(message()) }
    private fun change(sql: String, vararg args: Any): Int = db.prepareStatement(sql).use { stmt ->
        args.forEachIndexed { i, value -> stmt.setObject(i + 1, value) }; stmt.executeUpdate()
    }
    private fun <T> query(sql: String, vararg args: Any, map: (java.sql.ResultSet) -> T): List<T> = db.prepareStatement(sql).use { stmt ->
        args.forEachIndexed { i, value -> stmt.setObject(i + 1, value) }
        stmt.executeQuery().use { rows -> buildList { while (rows.next()) add(map(rows)) } }
    }
    @Synchronized private fun <T> tx(action: () -> T): T {
        db.autoCommit = false
        try { return action().also { db.commit() } } catch (failure: Throwable) {
            db.rollback(); throw failure
        } finally { db.autoCommit = true }
    }
    override fun close() {
        worker?.shutdownNow()
        worker?.awaitTermination(10, TimeUnit.SECONDS)
        synchronized(this) { db.close() }
    }
}

private val homeHttp = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build()
private fun invokeHome(config: HomeConfig, action: String) {
    val payload = buildJsonObject { put("entity_id", action) }.toString()
    val request = HttpRequest.newBuilder(URI("${config.endpoint}/api/services/script/turn_on"))
        .timeout(Duration.ofSeconds(8)).header("Authorization", "Bearer ${config.token}")
        .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(payload)).build()
    check(homeHttp.send(request, HttpResponse.BodyHandlers.discarding()).statusCode() in 200..299)
}

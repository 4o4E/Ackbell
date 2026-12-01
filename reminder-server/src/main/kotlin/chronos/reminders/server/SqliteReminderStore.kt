package chronos.reminders.server

import chronos.reminders.Action
import chronos.reminders.Device
import chronos.reminders.Item
import chronos.reminders.Rule
import chronos.reminders.OccurrenceId
import chronos.reminders.SyncReply
import chronos.reminders.SyncRequest
import chronos.reminders.applyAction
import chronos.reminders.occurrences
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.sql.Connection
import java.sql.DriverManager
import java.sql.ResultSet
import java.util.Base64
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

internal data class RuleRevision(
    val rowId: Long,
    val rule: Rule,
    val activeFrom: Long,
    val activeUntil: Long?,
    val afterExclusive: Long
)

internal class SqliteReminderStore(
    private val path: Path,
    private val json: Json
) : AutoCloseable {
    private val connection: Connection

    init {
        Files.createDirectories(path.parent)
        val location = path.toAbsolutePath().toString().replace('\\', '/')
        connection = DriverManager.getConnection("jdbc:sqlite:$location")
        connection.createStatement().use { statement ->
            statement.execute("PRAGMA journal_mode=WAL")
            statement.execute("PRAGMA foreign_keys=ON")
            statement.execute("PRAGMA busy_timeout=5000")
        }
        createSchema()
    }

    @Synchronized
    fun currentConfig(): ReminderConfig? = read { connection ->
        if (readMeta(connection, "initialized") != "1") return@read null
        loadConfig(connection)
    }
    @Synchronized
    fun latestCursor(): Long = read(::currentCursor)

    @Synchronized
    fun initializeConfig(config: ReminderConfig, now: Long) = transaction { connection ->
        if (readMeta(connection, "initialized") == "1") return@transaction
        replaceCurrentConfig(connection, config)
        putMeta(connection, "config_version", config.version.toString())
        putMeta(connection, "initialized", "1")
        config.rules.forEach { rule ->
            val activeFrom = minOf(now, rule.at)
            insertRuleRevision(connection, config.version, rule, activeFrom)
        }
    }

    @Synchronized
    fun publishConfig(config: ReminderConfig, effectiveAt: Long): Boolean = transaction { connection ->
        val old = loadConfig(connection)
            ?: throw IllegalStateException("Reminder configuration was not initialized")
        if (config.version <= old.version) throw IllegalArgumentException("Configuration version must increase")
        val oldRules = old.rules.associateBy { it.id }
        val newRules = config.rules.associateBy { it.id }
        val changedRuleIds = (oldRules.keys + newRules.keys).filter { oldRules[it] != newRules[it] }
        val devicesChanged = old.devices != config.devices
        if (changedRuleIds.isEmpty() && !devicesChanged) return@transaction false

        changedRuleIds.forEach { ruleId ->
            connection.prepareStatement(
                "UPDATE rule_revisions SET active_until = ? WHERE rule_id = ? AND active_until IS NULL"
            ).use { statement ->
                statement.setLong(1, effectiveAt)
                statement.setString(2, ruleId)
                statement.executeUpdate()
            }
            val rule = newRules[ruleId] ?: return@forEach
            val firstOccurrence = rule.interval == 0L && !hasRuleHistory(connection, ruleId)
            val activeFrom = if (firstOccurrence) minOf(effectiveAt, rule.at) else effectiveAt
            insertRuleRevision(connection, config.version, rule, activeFrom)
        }
        updateCurrentConfig(connection, old, config, changedRuleIds, devicesChanged)
        putMeta(connection, "config_version", config.version.toString())
        appendChange(connection, "CONFIG")
        if (devicesChanged) appendChange(connection, "DEVICES")
        true
    }

    @Synchronized
    fun sync(request: SyncRequest, now: Long, maxGeneratedItems: Int): SyncReply = transaction { connection ->
        val config = loadConfig(connection)
            ?: throw IllegalStateException("Reminder configuration was not initialized")
        val highWaterBefore = currentCursor(connection)
        if (request.cursor < 0 || request.cursor > highWaterBefore) {
            throw RequestInvalid("游标无效；服务器当前游标为 $highWaterBefore")
        }
        if (config.devices.none { it.id == request.device.id }) {
            throw RequestInvalid("设备尚未注册")
        }

        materializeDue(connection, now, maxGeneratedItems)
        val rejected = linkedSetOf<Pair<String, Long>>()
        val acceptedClientKeys = linkedSetOf<Pair<String, Long>>()
        request.items.distinctBy { it.ruleId to it.at }.forEach { reported ->
            val key = reported.ruleId to reported.at
            if (reported.at > now || findRevisionForOccurrence(connection, reported.ruleId, reported.at) == null) {
                rejected += key
            } else {
                materializeItem(connection, reported.ruleId, reported.at)
                acceptedClientKeys += key
            }
        }

        val actionResults = LinkedHashMap<Pair<String, Long>, Item>()
        request.actions.forEach { action ->
            val key = action.ruleId to action.at
            if (action.at > now) {
                rejected += key
                return@forEach
            }
            val hash = actionHash(action)
            val previousHash = actionHashForId(connection, action.id)
            if (previousHash != null && previousHash != hash) throw IdempotencyConflict()
            var current = findItem(connection, action.ruleId, action.at)
            if (current == null && findRevisionForOccurrence(connection, action.ruleId, action.at) != null) {
                current = materializeItem(connection, action.ruleId, action.at)
            }
            if (current == null) {
                rejected += key
                return@forEach
            }
            if (previousHash == null) {
                if (action.generation == current.generation && action.read != current.read) {
                    current = applyAction(current, action)
                    updateItem(connection, current)
                    appendChange(connection, "ITEM", current.ruleId, current.at)
                }
                recordAction(connection, action, hash, now)
            }
            actionResults[key] = current
        }


        val cursor = currentCursor(connection)
        val changes = changesAfter(connection, request.cursor)
        val changedKeys = if (request.cursor == 0L) {
            allItemKeys(connection)
        } else {
            changes.asSequence().filter { it.kind == "ITEM" }
                .mapNotNull { change -> change.ruleId?.let { id -> change.at?.let { id to it } } }
                .toSet()
        }
        val replyItems = LinkedHashMap<Pair<String, Long>, Item>()
        changedKeys.forEach { key -> findItem(connection, key.first, key.second)?.let { replyItems[key] = it } }
        acceptedClientKeys.forEach { key ->
            findItem(connection, key.first, key.second)?.let { replyItems[key] = it }
        }
        actionResults.forEach { (key, item) -> replyItems[key] = item }

        SyncReply(
            cursor = cursor,
            configVersion = config.version,
            rules = if (request.cursor == 0L || changes.any { it.kind == "CONFIG" }) config.rules else null,
            devices = if (request.cursor == 0L || changes.any { it.kind == "DEVICES" }) config.devices else null,
            items = replyItems.values.sortedWith(compareBy<Item> { it.at }.thenBy { it.ruleId }),
            rejected = rejected.map { OccurrenceId(it.first, it.second) }
        )
    }


    @Synchronized
    fun <T> transaction(block: (Connection) -> T): T {
        connection.autoCommit = false
        try {
            val value = block(connection)
            connection.commit()
            return value
        } catch (error: Throwable) {
            connection.rollback()
            throw error
        } finally {
            connection.autoCommit = true
        }
    }

    @Synchronized
    private fun <T> read(block: (Connection) -> T): T = block(connection)

    @Synchronized
    private fun createSchema() {
        val schemaVersion = connection.createStatement().use { statement ->
            statement.executeQuery("PRAGMA user_version").use { result -> result.next(); result.getInt(1) }
        }
        require(schemaVersion <= SCHEMA_VERSION) { "Reminder database schema $schemaVersion is newer than supported" }
        connection.createStatement().use { statement ->
            statement.execute("""
                CREATE TABLE IF NOT EXISTS server_meta (
                    key TEXT NOT NULL PRIMARY KEY,
                    value TEXT NOT NULL
                )
            """.trimIndent())
            statement.execute("""
                CREATE TABLE IF NOT EXISTS devices (
                    id TEXT NOT NULL PRIMARY KEY,
                    name TEXT NOT NULL
                )
            """.trimIndent())
            statement.execute("""
                CREATE TABLE IF NOT EXISTS current_rules (
                    id TEXT NOT NULL PRIMARY KEY,
                    payload TEXT NOT NULL
                )
            """.trimIndent())
            statement.execute("""
                CREATE TABLE IF NOT EXISTS rule_revisions (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    config_version INTEGER NOT NULL,
                    rule_id TEXT NOT NULL,
                    rule_json TEXT NOT NULL,
                    active_from INTEGER NOT NULL,
                    active_until INTEGER
                )
            """.trimIndent())
            statement.execute("CREATE INDEX IF NOT EXISTS rule_revisions_rule_time ON rule_revisions(rule_id, active_from, active_until)")
            statement.execute("""
                CREATE TABLE IF NOT EXISTS rule_scans (
                    rule_version_id INTEGER NOT NULL PRIMARY KEY REFERENCES rule_revisions(id) ON DELETE CASCADE,
                    after_at INTEGER NOT NULL
                )
            """.trimIndent())
            statement.execute("""
                CREATE TABLE IF NOT EXISTS items (
                    rule_id TEXT NOT NULL,
                    at INTEGER NOT NULL,
                    title TEXT NOT NULL,
                    body TEXT NOT NULL,
                    targets_json TEXT NOT NULL,
                    read INTEGER NOT NULL,
                    generation INTEGER NOT NULL,
                    created_at INTEGER NOT NULL,
                    PRIMARY KEY(rule_id, at)
                )
            """.trimIndent())
            statement.execute("CREATE INDEX IF NOT EXISTS items_at ON items(at, rule_id)")
            statement.execute("""
                CREATE TABLE IF NOT EXISTS actions (
                    id TEXT NOT NULL PRIMARY KEY,
                    request_hash TEXT NOT NULL,
                    rule_id TEXT NOT NULL,
                    at INTEGER NOT NULL,
                    processed_at INTEGER NOT NULL
                )
            """.trimIndent())
            statement.execute("""
                CREATE TABLE IF NOT EXISTS change_log (
                    seq INTEGER PRIMARY KEY AUTOINCREMENT,
                    kind TEXT NOT NULL,
                    rule_id TEXT,
                    at INTEGER,
                    created_at INTEGER NOT NULL DEFAULT (unixepoch('subsec') * 1000)
                )
            """.trimIndent())
            statement.execute("CREATE INDEX IF NOT EXISTS change_log_kind_seq ON change_log(kind, seq)")
            statement.execute("PRAGMA user_version=$SCHEMA_VERSION")
        }
    }

    private fun replaceCurrentConfig(connection: Connection, config: ReminderConfig) {
        connection.createStatement().use { statement ->
            statement.executeUpdate("DELETE FROM devices")
            statement.executeUpdate("DELETE FROM current_rules")
        }
        connection.prepareStatement("INSERT INTO devices(id, name) VALUES(?, ?)").use { statement ->
            config.devices.forEach { device ->
                statement.setString(1, device.id)
                statement.setString(2, device.name)
                statement.addBatch()
            }
            statement.executeBatch()
        }
        connection.prepareStatement("INSERT INTO current_rules(id, payload) VALUES(?, ?)").use { statement ->
            config.rules.forEach { rule ->
                statement.setString(1, rule.id)
                statement.setString(2, json.encodeToString(rule))
                statement.addBatch()
            }
            statement.executeBatch()
        }
    }
    private fun updateCurrentConfig(
        connection: Connection,
        old: ReminderConfig,
        updated: ReminderConfig,
        changedRuleIds: List<String>,
        devicesChanged: Boolean
    ) {
        if (devicesChanged) {
            val oldDevices = old.devices.associateBy { it.id }
            val newDevices = updated.devices.associateBy { it.id }
            (oldDevices.keys + newDevices.keys).filter { oldDevices[it] != newDevices[it] }.forEach { id ->
                val device = newDevices[id]
                if (device == null) {
                    connection.prepareStatement("DELETE FROM devices WHERE id = ?").use { statement ->
                        statement.setString(1, id)
                        statement.executeUpdate()
                    }
                } else {
                    connection.prepareStatement(
                        "INSERT INTO devices(id, name) VALUES(?, ?) " +
                            "ON CONFLICT(id) DO UPDATE SET name = excluded.name"
                    ).use { statement ->
                        statement.setString(1, device.id)
                        statement.setString(2, device.name)
                        statement.executeUpdate()
                    }
                }
            }
        }

        val newRules = updated.rules.associateBy { it.id }
        changedRuleIds.forEach { id ->
            val rule = newRules[id]
            if (rule == null) {
                connection.prepareStatement("DELETE FROM current_rules WHERE id = ?").use { statement ->
                    statement.setString(1, id)
                    statement.executeUpdate()
                }
            } else {
                connection.prepareStatement(
                    "INSERT INTO current_rules(id, payload) VALUES(?, ?) " +
                        "ON CONFLICT(id) DO UPDATE SET payload = excluded.payload"
                ).use { statement ->
                    statement.setString(1, rule.id)
                    statement.setString(2, json.encodeToString(rule))
                    statement.executeUpdate()
                }
            }
        }
    }

    private fun loadConfig(connection: Connection): ReminderConfig? {
        if (readMeta(connection, "initialized") != "1") return null
        val version = readMeta(connection, "config_version")?.toLongOrNull()
            ?: throw IllegalStateException("Stored configuration version is missing")
        val devices = connection.createStatement().use { statement ->
            statement.executeQuery("SELECT id, name FROM devices ORDER BY id").use { result ->
                buildList { while (result.next()) add(Device(result.getString(1), result.getString(2))) }
            }
        }
        val rules = connection.createStatement().use { statement ->
            statement.executeQuery("SELECT payload FROM current_rules ORDER BY id").use { result ->
                buildList { while (result.next()) add(json.decodeFromString<Rule>(result.getString(1))) }
            }
        }
        return ReminderConfig(version, devices, rules)
    }


    private fun insertRuleRevision(connection: Connection, version: Long, rule: Rule, activeFrom: Long) {
        val start = maxOf(rule.at, activeFrom)
        val after = start - 1L
        connection.prepareStatement(
            "INSERT INTO rule_revisions(config_version, rule_id, rule_json, active_from) VALUES(?, ?, ?, ?)"
        ).use { statement ->
            statement.setLong(1, version)
            statement.setString(2, rule.id)
            statement.setString(3, json.encodeToString(rule))
            statement.setLong(4, activeFrom)
            statement.executeUpdate()
        }
        connection.prepareStatement(
            "INSERT INTO rule_scans(rule_version_id, after_at) VALUES(last_insert_rowid(), ?)"
        ).use { statement ->
            statement.setLong(1, after)
            statement.executeUpdate()
        }
    }
    private fun hasRuleHistory(connection: Connection, ruleId: String): Boolean =
        connection.prepareStatement("SELECT 1 FROM rule_revisions WHERE rule_id = ? LIMIT 1").use { statement ->
            statement.setString(1, ruleId)
            statement.executeQuery().use { it.next() }
        }


    private fun materializeDue(connection: Connection, now: Long, maxGeneratedItems: Int) {
        var generated = 0
        val revisions = connection.prepareStatement(
            "SELECT r.id, r.rule_json, r.active_from, r.active_until, s.after_at " +
                "FROM rule_revisions r JOIN rule_scans s ON s.rule_version_id = r.id " +
                "WHERE s.after_at < ? AND (r.active_until IS NULL OR s.after_at < r.active_until - 1) " +
                "ORDER BY r.active_from, r.id"
        ).use { statement ->
            statement.setLong(1, now)
            statement.executeQuery().use { result ->
                buildList {
                    while (result.next()) {
                        add(
                            RuleRevision(
                                result.getLong("id"),
                                json.decodeFromString(result.getString("rule_json")),
                                result.getLong("active_from"),
                                result.getLong("active_until").takeUnless { result.wasNull() },
                                result.getLong("after_at")
                            )
                        )
                    }
                }
            }
        }
        for (revision in revisions) {
            val stop = minOf(now, (revision.activeUntil ?: Long.MAX_VALUE) - 1L)
            if (stop <= revision.afterExclusive) continue
            var scannedUntil = revision.afterExclusive
            if (revision.rule.enabled) {
                val iterator = occurrences(revision.rule, revision.afterExclusive, stop).iterator()
                while (iterator.hasNext()) {
                    val at = iterator.next()
                    if (generated >= maxGeneratedItems) {
                        setScanCursor(connection, revision.rowId, scannedUntil)
                        return
                    }
                    materializeItem(connection, revision.rule.id, at, revision.rule)
                    scannedUntil = at
                    generated++
                }
            }
            setScanCursor(connection, revision.rowId, stop)
        }
    }

    private fun materializeItem(connection: Connection, ruleId: String, at: Long, knownRule: Rule? = null): Item {
        findItem(connection, ruleId, at)?.let { return it }
        val rule = knownRule ?: findRevisionForOccurrence(connection, ruleId, at)?.rule
            ?: throw RequestInvalid("上报项与服务器规则不匹配")
        connection.prepareStatement(
            "INSERT OR IGNORE INTO items(rule_id, at, title, body, targets_json, read, generation, created_at) " +
                "VALUES(?, ?, ?, ?, ?, 0, 0, ?)"
        ).use { statement ->
            statement.setString(1, rule.id)
            statement.setLong(2, at)
            statement.setString(3, rule.title)
            statement.setString(4, rule.body)
            statement.setString(5, json.encodeToString(rule.targets))
            statement.setLong(6, System.currentTimeMillis())
            if (statement.executeUpdate() > 0) appendChange(connection, "ITEM", rule.id, at)
        }
        return findItem(connection, ruleId, at) ?: throw IllegalStateException("Could not materialize reminder item")
    }

    private fun findRevisionForOccurrence(connection: Connection, ruleId: String, at: Long): RuleRevision? =
        connection.prepareStatement(
            "SELECT r.id, r.rule_json, r.active_from, r.active_until, s.after_at " +
                "FROM rule_revisions r JOIN rule_scans s ON s.rule_version_id = r.id " +
                "WHERE r.rule_id = ? AND r.active_from <= ? AND (r.active_until IS NULL OR ? < r.active_until) " +
                "ORDER BY r.active_from DESC LIMIT 1"
        ).use { statement ->
            statement.setString(1, ruleId)
            statement.setLong(2, at)
            statement.setLong(3, at)
            statement.executeQuery().use { result ->
                if (!result.next()) return@use null
                val rule = json.decodeFromString<Rule>(result.getString("rule_json"))
                if (!rule.enabled || occurrences(rule, at - 1L, at).none { it == at }) return@use null
                RuleRevision(
                    result.getLong("id"),
                    rule,
                    result.getLong("active_from"),
                    result.getLong("active_until").takeUnless { result.wasNull() },
                    result.getLong("after_at")
                )
            }
        }

    private fun updateItem(connection: Connection, item: Item) {
        connection.prepareStatement("UPDATE items SET read = ?, generation = ? WHERE rule_id = ? AND at = ?").use { statement ->
            statement.setInt(1, if (item.read) 1 else 0)
            statement.setLong(2, item.generation)
            statement.setString(3, item.ruleId)
            statement.setLong(4, item.at)
            check(statement.executeUpdate() == 1) { "Reminder item disappeared during action" }
        }
    }

    private fun findItem(connection: Connection, ruleId: String, at: Long): Item? =
        connection.prepareStatement(
            "SELECT rule_id, at, title, body, targets_json, read, generation FROM items WHERE rule_id = ? AND at = ?"
        ).use { statement ->
            statement.setString(1, ruleId)
            statement.setLong(2, at)
            statement.executeQuery().use { result -> if (result.next()) result.toItem() else null }
        }

    private fun ResultSet.toItem() = Item(
        ruleId = getString("rule_id"),
        at = getLong("at"),
        title = getString("title"),
        body = getString("body"),
        targets = json.decodeFromString(getString("targets_json")),
        read = getInt("read") != 0,
        generation = getLong("generation")
    )

    private fun allItemKeys(connection: Connection): Set<Pair<String, Long>> =
        connection.createStatement().use { statement ->
            statement.executeQuery("SELECT rule_id, at FROM items").use { result ->
                buildSet { while (result.next()) add(result.getString(1) to result.getLong(2)) }
            }
        }

    private data class Change(val kind: String, val ruleId: String?, val at: Long?)

    private fun changesAfter(connection: Connection, cursor: Long): List<Change> =
        connection.prepareStatement("SELECT kind, rule_id, at FROM change_log WHERE seq > ? ORDER BY seq").use { statement ->
            statement.setLong(1, cursor)
            statement.executeQuery().use { result ->
                buildList {
                    while (result.next()) {
                        add(
                            Change(
                                result.getString("kind"),
                                result.getString("rule_id"),
                                result.getLong("at").takeUnless { result.wasNull() }
                            )
                        )
                    }
                }
            }
        }

    private fun appendChange(connection: Connection, kind: String, ruleId: String? = null, at: Long? = null) {
        connection.prepareStatement("INSERT INTO change_log(kind, rule_id, at) VALUES(?, ?, ?)").use { statement ->
            statement.setString(1, kind)
            if (ruleId == null) statement.setNull(2, java.sql.Types.VARCHAR) else statement.setString(2, ruleId)
            if (at == null) statement.setNull(3, java.sql.Types.BIGINT) else statement.setLong(3, at)
            statement.executeUpdate()
        }
    }

    private fun currentCursor(connection: Connection): Long =
        connection.createStatement().use { statement ->
            statement.executeQuery("SELECT COALESCE(MAX(seq), 0) FROM change_log").use { result -> result.next(); result.getLong(1) }
        }

    private fun setScanCursor(connection: Connection, revisionId: Long, afterAt: Long) {
        connection.prepareStatement("UPDATE rule_scans SET after_at = ? WHERE rule_version_id = ?").use { statement ->
            statement.setLong(1, afterAt)
            statement.setLong(2, revisionId)
            statement.executeUpdate()
        }
    }

    private fun actionHash(action: Action): String = Base64.getEncoder().encodeToString(
        MessageDigest.getInstance("SHA-256").digest(json.encodeToString(action).toByteArray(Charsets.UTF_8))
    )

    private fun actionHashForId(connection: Connection, id: String): String? =
        connection.prepareStatement("SELECT request_hash FROM actions WHERE id = ?").use { statement ->
            statement.setString(1, id)
            statement.executeQuery().use { result -> if (result.next()) result.getString(1) else null }
        }

    private fun recordAction(connection: Connection, action: Action, hash: String, now: Long) {
        connection.prepareStatement(
            "INSERT INTO actions(id, request_hash, rule_id, at, processed_at) VALUES(?, ?, ?, ?, ?)"
        ).use { statement ->
            statement.setString(1, action.id)
            statement.setString(2, hash)
            statement.setString(3, action.ruleId)
            statement.setLong(4, action.at)
            statement.setLong(5, now)
            statement.executeUpdate()
        }
    }

    private fun readMeta(connection: Connection, key: String): String? =
        connection.prepareStatement("SELECT value FROM server_meta WHERE key = ?").use { statement ->
            statement.setString(1, key)
            statement.executeQuery().use { result -> if (result.next()) result.getString(1) else null }
        }

    private fun putMeta(connection: Connection, key: String, value: String) {
        connection.prepareStatement("INSERT INTO server_meta(key, value) VALUES(?, ?) ON CONFLICT(key) DO UPDATE SET value = excluded.value").use { statement ->
            statement.setString(1, key)
            statement.setString(2, value)
            statement.executeUpdate()
        }
    }

    override fun close() {
        synchronized(this) {
            connection.close()
        }
    }

    companion object {
        private const val SCHEMA_VERSION = 1
    }
}

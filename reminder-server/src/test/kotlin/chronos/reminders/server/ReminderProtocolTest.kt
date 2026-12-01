package chronos.reminders.server

import chronos.reminders.Action
import chronos.reminders.Device
import chronos.reminders.Item
import chronos.reminders.Rule
import chronos.reminders.SaveRules
import chronos.reminders.SyncReply
import chronos.reminders.SyncRequest
import io.ktor.client.HttpClient
import io.ktor.client.request.bearerAuth
import io.ktor.http.contentType
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.testApplication
import java.nio.file.Files
import java.nio.file.Path
import java.sql.DriverManager
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ReminderProtocolTest {
    private val token = "test-token-not-for-production"

    @Test
    fun `due history is global authoritative and action generations survive restart`() = runBlocking {
        val directory = Files.createTempDirectory("reminder-restart")
        val clock = AtomicLong(1_800_000_000_000L)
        val target = Device("target-device", "Target")
        var cursor = 0L
        val rule = Rule("daily", "Authoritative", "server body", clock.get(), 60_000L, setOf(target.id))

        withServer(directory, clock) { client ->
            val registered = sync(client, target, cursor, now = clock.get())
            assertEquals(HttpStatusCode.OK, registered.status)
            val initial = decodeReply(registered.bodyAsText())
            cursor = initial.cursor
            assertEquals(listOf(target), initial.devices)
        }

        withServer(directory, clock) { client ->
            val saved = saveRules(client, SaveRules(1L, listOf(rule)))
            assertEquals(HttpStatusCode.NoContent, saved.status)
        }

        val observer = Device("observer", "Observer")
        var authoritativeItem: Item? = null
        withServer(directory, clock) { client ->
            val response = sync(
                client,
                observer,
                cursor,
                now = clock.get(),
                items = listOf(Item(rule.id, rule.at, "forged", "forged", setOf(observer.id), read = true, generation = 44))
            )
            assertEquals(HttpStatusCode.OK, response.status)
            val reply = decodeReply(response.bodyAsText())
            cursor = reply.cursor
            authoritativeItem = reply.items.single { it.ruleId == rule.id && it.at == rule.at }
            assertEquals("Authoritative", authoritativeItem?.title)
            assertEquals("server body", authoritativeItem?.body)
            assertEquals(setOf(target.id), authoritativeItem?.targets)
            assertFalse(authoritativeItem!!.read)
            assertEquals(0L, authoritativeItem!!.generation)
        }

        val firstAction = Action("mark-read", rule.id, rule.at, 0L, true)
        withServer(directory, clock) { client ->
            val reply = decodeReply(sync(client, observer, cursor, clock.get(), actions = listOf(firstAction)).bodyAsText())
            val changed = reply.items.single { it.ruleId == rule.id && it.at == rule.at }
            assertTrue(changed.read)
            assertEquals(1L, changed.generation)
            cursor = reply.cursor
        }

        // Each request constructs a new service over the same files, exercising process-restart persistence.
        withServer(directory, clock) { client ->
            val staleRetry = decodeReply(sync(client, observer, cursor, clock.get(), actions = listOf(firstAction)).bodyAsText())
            val current = staleRetry.items.single { it.ruleId == rule.id && it.at == rule.at }
            assertTrue(current.read)
            assertEquals(1L, current.generation)
            cursor = staleRetry.cursor
        }
        withServer(directory, clock) { client ->
            val staleDifferentId = Action("old-generation", rule.id, rule.at, 0L, false)
            val stale = decodeReply(sync(client, observer, cursor, clock.get(), actions = listOf(staleDifferentId)).bodyAsText())
            val current = stale.items.single { it.ruleId == rule.id && it.at == rule.at }
            assertTrue(current.read)
            assertEquals(1L, current.generation)
            cursor = stale.cursor
        }
        withServer(directory, clock) { client ->
            val reopen = Action("reopen", rule.id, rule.at, 1L, false)
            val reply = decodeReply(sync(client, observer, cursor, clock.get(), actions = listOf(reopen)).bodyAsText())
            val current = reply.items.single { it.ruleId == rule.id && it.at == rule.at }
            assertFalse(current.read)
            assertEquals(2L, current.generation)
        }
        assertNotNull(authoritativeItem)
        deleteTree(directory)
    }

    @Test
    fun `new past one shot is materialized while future action is rejected without early history`() = runBlocking {
        val directory = Files.createTempDirectory("reminder-boundaries")
        val clock = AtomicLong(1_810_000_000_000L)
        val device = Device("phone", "Phone")
        var cursor = 0L
        withServer(directory, clock) { client ->
            cursor = decodeReply(sync(client, device, 0L, clock.get()).bodyAsText()).cursor
        }
        val past = Rule("past-once", "Late arrival", "body", clock.get() - 1L, 0L, setOf(device.id))
        val future = Rule("future-once", "Not yet", "body", clock.get() + 60_000L, 0L, setOf(device.id))
        withServer(directory, clock) { client ->
            assertEquals(HttpStatusCode.NoContent, saveRules(client, SaveRules(1L, listOf(past, future))).status)
        }
        withServer(directory, clock) { client ->
            val reply = decodeReply(sync(client, device, cursor, clock.get()).bodyAsText())
            assertTrue(reply.items.any { it.ruleId == past.id && it.at == past.at })
            assertFalse(reply.items.any { it.ruleId == future.id })
            assertTrue(reply.rejected.isEmpty())
            cursor = reply.cursor
        }
        withServer(directory, clock) { client ->
            val earlyAction = Action("future-action", future.id, future.at, 0L, true)
            val reply = decodeReply(sync(client, device, cursor, clock.get(), actions = listOf(earlyAction)).bodyAsText())
            assertTrue(reply.rejected.any { it.ruleId == future.id && it.at == future.at })
            assertFalse(reply.items.any { it.ruleId == future.id })
        }
        clock.addAndGet(60_001L)
        withServer(directory, clock) { client ->
            val reply = decodeReply(sync(client, device, cursor, clock.get()).bodyAsText())
            assertTrue(reply.items.any { it.ruleId == future.id && it.at == future.at })
        }
        deleteTree(directory)
    }

    @Test
    fun `manual YAML edits publish atomically and invalid files do not publish`() = runBlocking {
        val directory = Files.createTempDirectory("reminder-yaml")
        val clock = AtomicLong(1_820_000_000_000L)
        val device = Device("tablet", "Tablet")
        var cursor = 0L
        withServer(directory, clock) { client ->
            cursor = decodeReply(sync(client, device, 0L, clock.get()).bodyAsText()).cursor
        }
        val yaml = directory.resolve("reminders.yaml")
        Files.writeString(
            yaml,
            """version: 1
               |devices:
               |  - id: tablet
               |    name: Tablet
               |rules:
               |  - id: external
               |    title: External edit
               |    body: body
               |    at: ${clock.get() + 100_000L}
               |    targets: [tablet]
               |""".trimMargin()
        )
        withServer(directory, clock) { client ->
            val reply = decodeReply(sync(client, device, cursor, clock.get()).bodyAsText())
            assertEquals("external", reply.rules?.single()?.id)
            assertEquals(2L, reply.configVersion)
            cursor = reply.cursor
        }
        val committedBytes = Files.readAllBytes(yaml)
        Files.writeString(yaml, "version: [broken\n")
        withServer(directory, clock) { client ->
            val response = sync(client, device, cursor, clock.get())
            assertEquals(HttpStatusCode.UnprocessableEntity, response.status)
        }
        DriverManager.getConnection("jdbc:sqlite:${directory.resolve("reminders.sqlite").toString().replace('\\', '/')}").use { connection ->
            connection.prepareStatement("SELECT id FROM current_rules ORDER BY id").use { statement ->
                statement.executeQuery().use { result ->
                    assertTrue(result.next())
                    assertEquals("external", result.getString(1))
                    assertFalse(result.next())
                }
            }
            connection.createStatement().use { statement ->
                statement.executeQuery("SELECT value FROM server_meta WHERE key = 'config_version'").use { result ->
                    assertTrue(result.next())
                    assertEquals("2", result.getString(1))
                }
            }
        }
        Files.write(yaml, committedBytes)
        deleteTree(directory)
    }

    @Test
    fun `request authentication size cursor conflict and action idempotency are enforced`() = runBlocking {
        val directory = Files.createTempDirectory("reminder-validation")
        val clock = AtomicLong(1_830_000_000_000L)
        val device = Device("device", "Device")
        withServer(directory, clock) { client ->
            val noAuth = client.get("/healthz")
            assertEquals(HttpStatusCode.OK, noAuth.status)
            val unauthorized = client.post("/api/sync") {
                contentType(ContentType.Application.Json)
                setBody("{}")
            }
            assertEquals(HttpStatusCode.Unauthorized, unauthorized.status)
            val tooLarge = client.post("/api/sync") {
                bearerAuth(token)
                contentType(ContentType.Application.Json)
                setBody(" ".repeat(1_048_577))
            }
            assertEquals(HttpStatusCode.PayloadTooLarge, tooLarge.status)
            assertEquals(HttpStatusCode.NoContent, saveRules(client, SaveRules(0L, emptyList())).status)
            val registered = decodeReply(sync(client, device, 0L, clock.get()).bodyAsText())
            val orphan = Item("deleted", clock.get() - 10L, "old", "old", setOf(device.id))
            val orphanAction = Action("orphan", orphan.ruleId, orphan.at, 0L, true)
            val orphanReply = decodeReply(
                sync(client, device, registered.cursor, clock.get(), items = listOf(orphan), actions = listOf(orphanAction)).bodyAsText()
            )
            assertEquals(listOf(chronos.reminders.OccurrenceId(orphan.ruleId, orphan.at)), orphanReply.rejected)
            val itemRule = Rule("item", "Item", "", clock.get() - 1L, 0L, setOf(device.id))
            assertEquals(HttpStatusCode.Conflict, saveRules(client, SaveRules(0L, listOf(itemRule))).status)
            assertEquals(HttpStatusCode.NoContent, saveRules(client, SaveRules(1L, listOf(itemRule))).status)
            val materialized = decodeReply(sync(client, device, registered.cursor, clock.get()).bodyAsText())
            assertEquals(HttpStatusCode.BadRequest, sync(client, device, materialized.cursor + 1, clock.get()).status)
            val action = Action("same-id", itemRule.id, itemRule.at, 0L, true)
            assertEquals(HttpStatusCode.OK, sync(client, device, materialized.cursor, clock.get(), actions = listOf(action)).status)
            val reused = sync(
                client,
                device,
                materialized.cursor,
                clock.get(),
                actions = listOf(action.copy(read = false))
            )
            assertEquals(HttpStatusCode.Conflict, reused.status)
        }
        deleteTree(directory)
    }

    @Test
    fun `editing one rule does not rewrite unrelated rule revisions`() = runBlocking {
        val directory = Files.createTempDirectory("reminder-revisions")
        val clock = AtomicLong(1_840_000_000_000L)
        val device = Device("device", "Device")
        withServer(directory, clock) { client -> sync(client, device, 0L, clock.get()) }
        val first = Rule("first", "First", "", clock.get() + 10_000L, 0L, setOf(device.id))
        val second = Rule("second", "Second", "", clock.get() + 20_000L, 0L, setOf(device.id))
        withServer(directory, clock) { client -> saveRules(client, SaveRules(1L, listOf(first, second))) }
        val changed = first.copy(title = "Changed")
        withServer(directory, clock) { client -> saveRules(client, SaveRules(2L, listOf(changed, second))) }
        DriverManager.getConnection("jdbc:sqlite:${directory.resolve("reminders.sqlite").toString().replace('\\', '/')}").use { connection ->
            connection.prepareStatement("SELECT COUNT(*) FROM rule_revisions WHERE rule_id = ?").use { statement ->
                statement.setString(1, second.id)
                statement.executeQuery().use { result -> result.next(); assertEquals(1, result.getInt(1)) }
            }
            connection.prepareStatement("SELECT COUNT(*) FROM rule_revisions WHERE rule_id = ?").use { statement ->
                statement.setString(1, first.id)
                statement.executeQuery().use { result -> result.next(); assertEquals(2, result.getInt(1)) }
            }
        }
        deleteTree(directory)
    }

    private suspend fun sync(
        client: HttpClient,
        device: Device,
        cursor: Long,
        now: Long,
        items: List<Item> = emptyList(),
        actions: List<Action> = emptyList()
    ) = client.post("/api/sync") {
        bearerAuth(token)
        contentType(ContentType.Application.Json)
        setBody(ServerJson.encodeToString(SyncRequest(device, cursor, items, actions)))
    }

    private suspend fun saveRules(client: HttpClient, request: SaveRules) = client.put("/api/rules") {
        bearerAuth(token)
        contentType(ContentType.Application.Json)
        setBody(ServerJson.encodeToString(request))
    }

    private suspend fun withServer(directory: Path, clock: AtomicLong, block: suspend (HttpClient) -> Unit) {
        val service = ReminderService(config(directory), clock::get)
        try {
            testApplication {
                application { reminderHttp(service, token) }
                val client = createClient { expectSuccess = false }
                block(client)
            }
        } finally {
            service.close()
        }
    }

    private fun config(directory: Path) = ServerConfig(
        token = token,
        host = "127.0.0.1",
        port = 0,
        yamlPath = directory.resolve("reminders.yaml"),
        databasePath = directory.resolve("reminders.sqlite")
    )

    private fun decodeReply(body: String): SyncReply = ServerJson.decodeFromString(body)

    private fun deleteTree(directory: Path) {
        if (!Files.exists(directory)) return
        Files.walk(directory).use { paths -> paths.sorted(Comparator.reverseOrder<Path>()).forEach { Files.deleteIfExists(it) } }
    }

}

package chronos.reminders.server

import chronos.reminders.*
import com.sun.net.httpserver.HttpServer
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import java.net.InetSocketAddress
import java.nio.file.Path
import java.util.concurrent.LinkedBlockingQueue
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.*
import org.junit.jupiter.api.io.TempDir

class AlarmHttpTest {
    @TempDir lateinit var temp: Path

    @Test fun dispatchUsesOnlyTheAppliedVersionAndTheBackendHaCredential() {
        val home = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val delivered = LinkedBlockingQueue<Triple<String, String, String>>()
        home.createContext("/api/services/script/turn_on") { call ->
            call.use {
                delivered.add(Triple(call.requestMethod, call.requestHeaders.getFirst("Authorization"), call.requestBody.bufferedReader().readText()))
                call.sendResponseHeaders(204, -1)
            }
        }
        home.start()
        try {
            val data = ServerConfig("test-api-token", "127.0.0.1", 8080, temp.resolve("rules.yaml"), temp.resolve("alarms.sqlite"))
            val env = mapOf("CHRONOS_HA_URL" to "http://127.0.0.1:${home.address.port}", "CHRONOS_HA_TOKEN" to "test-home-token",
                "CHRONOS_HA_ACTIONS" to "script.wake_pc")
            assertFailsWith<IllegalArgumentException> { HomeConfig.read(env) }
            val config = requireNotNull(HomeConfig.read(env + ("CHRONOS_HA_LEGACY_CLEARED" to "true")))
            val start = 1_800_000_000_000L
            var clock = start
            ReminderService(data, now = { clock }).use { reminders ->
                AlarmService(data.databasePath, config, { clock }, autoDispatch = false).use { alarms ->
                    testApplication {
                        application { reminderHttp(reminders, data.token, alarms = alarms) }
                        suspend fun send(route: String, payload: String, token: String = data.token) = client.post("/api/alarms/$route") {
                            bearerAuth(token); contentType(ContentType.Application.Json); setBody(payload)
                        }
                        val sound = AlarmSound(DEFAULT_ALARM_SOUND, "设备默认铃声")
                        val secret = "pad-secret-".repeat(4)
                        val register = ServerJson.encodeToString(AlarmRegistration(AlarmDevice("pad", "平板", listOf(sound)), secret))
                        assertEquals(HttpStatusCode.Unauthorized, send("register", register, "wrong-api-token").status)
                        assertEquals(HttpStatusCode.NoContent, send("register", register).status)
                        val action = config.actions.single()
                        val rule = AlarmRuleData("wake", "pad", "起床", 520, AlarmRepeat.CHINA_WORKDAY, actions = listOf(AlarmAction(action, -1)))
                        suspend fun save(next: AlarmRuleData, revision: Long): AlarmRecord {
                            val reply = send("write", ServerJson.encodeToString(AlarmWrite(next, revision)))
                            assertEquals(HttpStatusCode.OK, reply.status)
                            return ServerJson.decodeFromString<AlarmWriteReply>(reply.bodyAsText()).record
                        }
                        suspend fun apply(record: AlarmRecord, at: Long) = send("report", ServerJson.encodeToString(
                            AlarmReceipt("pad", secret, rule.id, record.revision, record.epoch, AlarmReceiptKind.APPLIED, at,
                                coverage = start + 180_000, instances = listOf(HomeOccurrence(at, action.id)))
                        ))
                        val original = save(rule, 0)
                        val moved = save(rule.copy(minute = 530), original.revision)
                        assertEquals(HttpStatusCode.Conflict, apply(original, start + 90_000).status)
                        clock = start + 30_000
                        alarms.dispatchDue()
                        assertTrue(delivered.isEmpty())
                        assertEquals(HttpStatusCode.OK, apply(moved, start + 120_000).status)
                        clock = start + 60_000
                        alarms.dispatchDue(); alarms.dispatchDue()
                        val (method, auth, body) = assertNotNull(delivered.poll())
                        assertEquals("POST", method)
                        assertEquals("Bearer test-home-token", auth)
                        assertEquals(action.id, ServerJson.parseToJsonElement(body).jsonObject.getValue("entity_id").jsonPrimitive.content)
                        assertTrue(delivered.isEmpty())
                    }
                }
            }
        } finally { home.stop(0) }
    }
}

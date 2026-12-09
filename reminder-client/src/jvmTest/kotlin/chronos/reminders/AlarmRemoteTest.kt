package chronos.reminders

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.concurrent.LinkedBlockingQueue
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals

class AlarmRemoteTest {
    @Test
    fun savesTheFetchedRulesAndResumesFromTheOfflineCache() = runBlocking {
        val phone = AlarmDevice("phone", "手机", listOf(AlarmSound(DEFAULT_ALARM_SOUND, "默认")))
        val action = HomeAction("script.wake_pc", "打开电脑")
        val rule = AlarmRuleData("wake", phone.id, "起床", 520, AlarmRepeat.WEEKLY, days = setOf(1),
            actions = listOf(AlarmAction(action, -10)))
        val record = AlarmRecord(rule, 2, phone.id, applied = 2, nextAt = 1_800_000_000_000)
        val requests = LinkedBlockingQueue<AlarmSyncRequest>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/api/alarms/sync") { exchange ->
            exchange.use {
                val request = wire.decodeFromString(AlarmSyncRequest.serializer(), it.requestBody.bufferedReader().readText())
                requests.add(request)
                val reply = AlarmSyncReply(4, if (request.cursor == 0L) listOf(record) else emptyList(), listOf(phone), listOf(action), true)
                val body = wire.encodeToString(AlarmSyncReply.serializer(), reply).encodeToByteArray()
                it.sendResponseHeaders(200, body.size.toLong())
                it.responseBody.write(body)
            }
        }
        server.start()
        try {
            var connection: Connection? = Connection("http://127.0.0.1:${server.address.port}", "test-token")
            val online = connection
            var stored: String? = null
            fun remote() = AlarmRemote({ connection }, { stored }, { stored = it })
            val first = remote()
            first.syncAlarms()
            assertEquals(listOf(record), first.alarms.value.records)

            connection = null
            val reopened = remote()
            reopened.loadAlarms()
            assertEquals(AlarmView(listOf(record), listOf(phone), listOf(action), homeEnabled = true), reopened.alarms.value)

            connection = online
            reopened.syncAlarms()
            assertEquals(listOf(0L, 4L), requests.map { it.cursor })
            assertEquals(listOf(record), reopened.alarms.value.records)
        } finally {
            server.stop(0)
        }
    }
}

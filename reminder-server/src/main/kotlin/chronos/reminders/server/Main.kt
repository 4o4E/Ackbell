package chronos.reminders.server

import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty

fun main() {
    val config = ServerConfig.fromEnvironment()
    val service = ReminderService(config)
    val alarms = AlarmService(config.databasePath, HomeConfig.read(System.getenv()))
    Runtime.getRuntime().addShutdownHook(Thread { alarms.close(); service.close() })
    embeddedServer(Netty, host = config.host, port = config.port) {
        reminderHttp(service, config.token, alarms = alarms)
    }.start(wait = true)
}

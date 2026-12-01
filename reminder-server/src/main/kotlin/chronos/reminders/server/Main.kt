package chronos.reminders.server

import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty

fun main() {
    val config = ServerConfig.fromEnvironment()
    val service = ReminderService(config)
    Runtime.getRuntime().addShutdownHook(Thread { service.close() })
    embeddedServer(Netty, host = config.host, port = config.port) {
        reminderHttp(service, config.token)
    }.start(wait = true)
}

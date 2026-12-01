package chronos.reminders.server

import java.nio.file.Path

internal data class ServerConfig(
    val token: String,
    val host: String,
    val port: Int,
    val yamlPath: Path,
    val databasePath: Path
) {
    companion object {
        fun fromEnvironment(environment: Map<String, String> = System.getenv()): ServerConfig {
            val token = environment["CHRONOS_TOKEN"]
                ?.takeIf { it.isNotBlank() }
                ?: error("CHRONOS_TOKEN must contain the Bearer API token")
            val dataDirectory = Path.of(environment["CHRONOS_DATA_DIR"] ?: "./reminder-data")
                .toAbsolutePath().normalize()
            val host = environment["CHRONOS_HOST"] ?: "0.0.0.0"
            val port = environment["CHRONOS_PORT"]?.let {
                it.toIntOrNull() ?: error("CHRONOS_PORT must be an integer")
            } ?: 8080
            require(port in 1..65535) { "CHRONOS_PORT must be between 1 and 65535" }
            val yamlPath = Path.of(environment["CHRONOS_REMINDER_CONFIG"] ?: dataDirectory.resolve("reminders.yaml").toString())
                .toAbsolutePath().normalize()
            val databasePath = Path.of(environment["CHRONOS_REMINDER_DB"] ?: dataDirectory.resolve("reminders.sqlite").toString())
                .toAbsolutePath().normalize()
            require(yamlPath != databasePath) { "Configuration and SQLite database paths must be different" }
            return ServerConfig(token, host, port, yamlPath, databasePath)
        }
    }
}

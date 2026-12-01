package chronos.reminders.server

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

internal val ServerJson = Json {
    encodeDefaults = true
    ignoreUnknownKeys = false
}

@Serializable
internal data class ErrorReply(val error: String)

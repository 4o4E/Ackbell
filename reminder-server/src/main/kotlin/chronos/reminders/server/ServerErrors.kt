package chronos.reminders.server

import io.ktor.http.HttpStatusCode

internal open class ServerException(
    val status: HttpStatusCode,
    message: String
) : RuntimeException(message)

internal class InvalidConfig(message: String, cause: Throwable? = null) :
    ServerException(HttpStatusCode.UnprocessableEntity, message) {
    init {
        if (cause != null) initCause(cause)
    }
}

internal class ConfigConflict(val currentVersion: Long) :
    ServerException(HttpStatusCode.Conflict, "规则版本冲突；当前版本为 $currentVersion")

internal class RequestTooLarge :
    ServerException(HttpStatusCode.PayloadTooLarge, "请求体超过 1048576 字节")

internal class RequestInvalid(message: String) :
    ServerException(HttpStatusCode.BadRequest, message)

internal class IdempotencyConflict :
    ServerException(HttpStatusCode.Conflict, "操作 ID 已用于不同请求")

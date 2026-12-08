package chronos.reminders.server

import chronos.reminders.SaveRules
import chronos.reminders.SyncRequest
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.call
import io.ktor.server.application.install
import io.ktor.server.auth.Authentication
import io.ktor.server.auth.UserIdPrincipal
import io.ktor.server.auth.authenticate
import io.ktor.server.auth.bearer
import io.ktor.server.plugins.statuspages.StatusPages
import io.ktor.server.request.contentType
import io.ktor.server.request.receiveChannel
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import io.ktor.server.routing.routing
import io.ktor.utils.io.readAvailable
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import kotlinx.serialization.SerializationException
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString

internal fun Application.reminderHttp(service: ReminderService, token: String, maxRequestBytes: Int = MAX_REQUEST_BYTES, alarms: AlarmService? = null) {
    install(StatusPages) {
        exception<ServerException> { call, cause ->
            call.respondJson(cause.status, ErrorReply(cause.message ?: "请求无效"))
        }
        exception<Throwable> { call, _ ->
            call.respondJson(HttpStatusCode.InternalServerError, ErrorReply("服务器内部错误"))
        }
    }
    install(Authentication) {
        bearer("reminder-token") {
            authenticate { credential ->
                val expected = token.toByteArray(Charsets.UTF_8)
                val supplied = credential.token.toByteArray(Charsets.UTF_8)
                if (MessageDigest.isEqual(expected, supplied)) UserIdPrincipal("chronos-api") else null
            }
        }
    }
    routing {
        get("/healthz") { call.respondText("ok") }
        authenticate("reminder-token") {
            post("/api/sync") {
                val request = call.decodeJson<SyncRequest>(maxRequestBytes)
                val reply = service.sync(request)
                call.respondBytes(
                    ServerJson.encodeToString(reply).toByteArray(Charsets.UTF_8),
                    ContentType.Application.Json,
                    HttpStatusCode.OK
                )
            }
            put("/api/rules") {
                val request = call.decodeJson<SaveRules>(maxRequestBytes)
                service.saveRules(request)
                call.respond(HttpStatusCode.NoContent)
            }
            if (alarms != null) {
                post("/api/alarms/register") {
                    alarms.register(call.decodeJson(maxRequestBytes))
                    call.respond(HttpStatusCode.NoContent)
                }
                post("/api/alarms/sync") { call.respondJson(HttpStatusCode.OK, alarms.sync(call.decodeJson(maxRequestBytes))) }
                post("/api/alarms/write") { call.respondJson(HttpStatusCode.OK, alarms.write(call.decodeJson(maxRequestBytes))) }
                post("/api/alarms/report") { call.respondJson(HttpStatusCode.OK, alarms.report(call.decodeJson(maxRequestBytes))) }
            }
        }
    }
}

private suspend inline fun <reified T> ApplicationCall.respondJson(status: HttpStatusCode, value: T) {
    respondBytes(
        ServerJson.encodeToString(value).toByteArray(Charsets.UTF_8),
        ContentType.Application.Json,
        status
    )
}

private suspend inline fun <reified T> ApplicationCall.decodeJson(maxRequestBytes: Int): T {
    if (!request.contentType().match(ContentType.Application.Json)) {
        throw RequestInvalid("Content-Type 必须是 application/json")
    }
    request.headers["Content-Length"]?.let { rawLength ->
        val length = rawLength.toLongOrNull() ?: throw RequestInvalid("Content-Length 无效")
        if (length > maxRequestBytes) throw RequestTooLarge()
        if (length < 0) throw RequestInvalid("Content-Length 无效")
    }
    val output = ByteArrayOutputStream(minOf(maxRequestBytes, 16 * 1024))
    val buffer = ByteArray(8192)
    val channel = receiveChannel()
    while (true) {
        val count = channel.readAvailable(buffer, 0, buffer.size)
        if (count == -1) break
        if (count == 0) continue
        if (output.size() > maxRequestBytes - count) throw RequestTooLarge()
        output.write(buffer, 0, count)
    }
    val body = try {
        Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(output.toByteArray()))
            .toString()
    } catch (_: CharacterCodingException) {
        throw RequestInvalid("请求体必须是有效 UTF-8")
    }
    return try {
        ServerJson.decodeFromString<T>(body)
    } catch (_: SerializationException) {
        throw RequestInvalid("请求 JSON 格式或字段无效")
    }
}

private const val MAX_REQUEST_BYTES = 1_048_576

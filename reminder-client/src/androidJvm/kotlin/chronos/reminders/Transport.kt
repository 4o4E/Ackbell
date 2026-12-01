package chronos.reminders

import java.net.HttpURLConnection
import java.net.URI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

internal val wire=Json { encodeDefaults=true; ignoreUnknownKeys=true }
data class Connection(val endpoint:String,val token:String)
interface SecretStore { fun get():Connection?; fun set(connection:Connection) }
internal fun endpoint(value:String):String {
    val uri=URI(value.trim().trimEnd('/')); require(uri.scheme in setOf("https","http") && !uri.host.isNullOrBlank() && uri.userInfo==null && uri.rawQuery==null && uri.rawFragment==null) { "请输入直接访问的 HTTP 或 HTTPS 服务地址" }
    return uri.toString()
}
internal suspend fun exchange(c:Connection,method:String,path:String,body:String):String=withContext(Dispatchers.IO) {
    val h=URI(c.endpoint+path).toURL().openConnection() as HttpURLConnection
    try {
        h.instanceFollowRedirects=false; h.connectTimeout=8000; h.readTimeout=15000; h.requestMethod=method; h.doOutput=true
        h.setRequestProperty("Authorization","Bearer ${c.token}"); h.setRequestProperty("Content-Type","application/json; charset=utf-8")
        h.outputStream.bufferedWriter(Charsets.UTF_8).use { it.write(body) }
        val code=h.responseCode
        check(code in 200..299) { when(code) { 409 -> "规则已被其他编辑修改，请刷新后重新编辑"; 401,403 -> "服务拒绝认证，请核对令牌"; else -> "请求未完成：HTTP $code ${h.errorStream?.bufferedReader()?.use{it.readText().take(256)}.orEmpty()}" } }
        h.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
    } finally { h.disconnect() }
}

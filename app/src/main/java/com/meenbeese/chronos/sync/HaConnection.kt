package com.meenbeese.chronos.sync

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL

/** HA认证资料只保存在Android Keystore保护的偏好存储中，不写入Room或日志。 */
data class HaSettings(val baseUrl: String, val token: String)
data class HaScript(val entityId: String, val name: String)

object HaConnection {
    private const val PREFS = "ha_connection_keystore"
    private const val BASE_URL = "base_url"
    private const val TOKEN = "token"

    private fun preferences(context: Context) = EncryptedSharedPreferences.create(
        context,
        PREFS,
        MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
    )

    fun load(context: Context): HaSettings? {
        val prefs = preferences(context)
        val base = prefs.getString(BASE_URL, null) ?: return null
        val token = prefs.getString(TOKEN, null) ?: return null
        return HaSettings(base, token)
    }

    fun save(context: Context, settings: HaSettings) {
        val normalized = settings.baseUrl.trim().trimEnd('/')
        require(normalized.startsWith("https://", ignoreCase = true) ||
            normalized.startsWith("http://", ignoreCase = true)) {
            "Home Assistant地址必须使用http或https URL"
        }
        require(settings.token.isNotBlank()) { "HA长期访问令牌不能为空" }
        preferences(context).edit().putString(BASE_URL, normalized).putString(TOKEN, settings.token).apply()
    }

    fun clear(context: Context) { preferences(context).edit().clear().apply() }

    suspend fun scripts(context: Context): List<HaScript> = withContext(Dispatchers.IO) {
        val settings = load(context) ?: throw HaAuthenticationException("尚未配置Home Assistant")
        val connection = open(settings, "/api/chronos_alarm/scripts", "GET")
        try {
            val json = JSONArray(response(connection))
            (0 until json.length()).map { index ->
                val item = json.getJSONObject(index)
                HaScript(item.getString("entity_id"), item.getString("name"))
            }
        } finally { connection.disconnect() }
    }

    internal fun open(settings: HaSettings, path: String, method: String): HttpURLConnection {
        val connection = URL(settings.baseUrl + path).openConnection() as HttpURLConnection
        connection.instanceFollowRedirects = false
        connection.requestMethod = method
        connection.connectTimeout = 15_000
        connection.readTimeout = 20_000
        connection.setRequestProperty("Authorization", "Bearer ${settings.token}")
        connection.setRequestProperty("Accept", "application/json")
        return connection
    }


    internal fun response(connection: HttpURLConnection): String {
        val code = connection.responseCode
        if (code == 401 || code == 403) throw HaAuthenticationException("Home Assistant认证失败，请更新令牌")
        val stream = if (code in 200..299) connection.inputStream else connection.errorStream
        val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
        if (code !in 200..299) throw HaHttpException(code, "Home Assistant请求失败（HTTP $code）")
        return body
    }
}

class HaAuthenticationException(message: String) : Exception(message)
class HaHttpException(val statusCode: Int, message: String) : Exception(message)

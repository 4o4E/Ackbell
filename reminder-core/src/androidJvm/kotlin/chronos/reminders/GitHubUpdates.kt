package chronos.reminders

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

private const val releaseBase = "https://github.com/4o4E/Ackbell/releases"
private const val releaseApi = "https://api.github.com/repos/4o4E/Ackbell/releases/latest"
private const val maxAssetSize = 512L * 1024 * 1024
private val versionPattern = Regex("(0|[1-9][0-9]{0,5})\\.(0|[1-9][0-9]?)\\.(0|[1-9][0-9]?)")
private val digestPattern = Regex("sha256:[0-9a-f]{64}")
private val githubAssetHosts = setOf("github.com", "release-assets.githubusercontent.com", "objects.githubusercontent.com")
private val releaseJson = Json { ignoreUnknownKeys = true }

enum class ReleasePlatform(internal val suffix: String) { Android(".apk"), Windows("-windows-x64.zip") }

class ReleaseAsset internal constructor(val version: String, internal val url: String, internal val size: Long, internal val sha256: String)

object GitHubUpdates {
    const val releasesPage = releaseBase

    suspend fun check(current: String, platform: ReleasePlatform): ReleaseAsset? = withContext(Dispatchers.IO) {
        request(releaseApi, setOf("api.github.com"), allowNotFound = true) { stream ->
            val metadata = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val count = stream.read(buffer)
                if (count < 0) break
                check(metadata.size() + count <= 512 * 1024) { "GitHub 发布信息过大" }
                metadata.write(buffer, 0, count)
            }
            selectUpdate(current, platform, metadata.toString("UTF-8"))
        }
    }

    suspend fun download(asset: ReleaseAsset, destination: Path, onProgress: (Int) -> Unit) = withContext(Dispatchers.IO) {
        val coroutine = currentCoroutineContext()
        var complete = false
        try {
            Files.newOutputStream(destination).use { target ->
                request(asset.url, githubAssetHosts) { source ->
                    copyVerified(asset, source, target) { percent -> coroutine.ensureActive(); onProgress(percent) }
                }
            }
            complete = true
        } finally {
            if (!complete) Files.deleteIfExists(destination)
        }
    }
}

@Serializable
private data class GitHubRelease(val tag_name: String, val draft: Boolean, val prerelease: Boolean, val assets: List<GitHubAsset>)

@Serializable
private data class GitHubAsset(val name: String, val browser_download_url: String, val size: Long, val digest: String? = null)

internal fun selectUpdate(current: String, platform: ReleasePlatform, json: String): ReleaseAsset? {
    val release = releaseJson.decodeFromString<GitHubRelease>(json)
    fun rank(version: String): Long? = versionPattern.matchEntire(version)?.destructured?.let { (major, minor, patch) ->
        major.toLong() * 10_000 + minor.toInt() * 100 + patch.toInt()
    }
    val installed = requireNotNull(rank(current))
    val available = release.tag_name.takeIf { it.startsWith('v') }?.drop(1) ?: return null
    if (release.draft || release.prerelease || (rank(available) ?: return null) <= installed) return null
    val name = "Ackbell-${release.tag_name}${platform.suffix}"
    val url = "$releaseBase/download/${release.tag_name}/$name"
    val asset = release.assets.singleOrNull { it.name == name && it.browser_download_url == url }
        ?: error("GitHub 发布缺少适用于此设备的更新包")
    val digest = asset.digest
    check(digest != null && digestPattern.matches(digest) && asset.size in 1..maxAssetSize) { "GitHub 更新包缺少有效校验信息" }
    return ReleaseAsset(available, url, asset.size, digest.removePrefix("sha256:"))
}

internal fun copyVerified(asset: ReleaseAsset, source: InputStream, destination: OutputStream, progress: (Int) -> Unit) {
    val sha = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(64 * 1024)
    var written = 0L
    var lastPercent = -1
    while (true) {
        val count = source.read(buffer)
        if (count < 0) break
        written += count
        check(written <= asset.size) { "下载大小与 GitHub 发布不一致" }
        sha.update(buffer, 0, count)
        destination.write(buffer, 0, count)
        val percent = (written * 100 / asset.size).toInt()
        if (percent != lastPercent) { lastPercent = percent; progress(percent) }
    }
    check(written == asset.size && sha.digest().joinToString("") { "%02x".format(it) } == asset.sha256) { "更新包验证失败，请重新下载" }
}

private fun <T> request(address: String, allowedHosts: Set<String>, allowNotFound: Boolean = false, consume: (InputStream) -> T): T? {
    var url = URL(address)
    repeat(5) {
        check(url.protocol == "https" && url.host in allowedHosts && url.userInfo == null && url.port in listOf(-1, 443)) { "GitHub 返回了不受信任的下载地址" }
        val connection = url.openConnection() as HttpURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            connection.setRequestProperty("User-Agent", "Ackbell-Update")
            when (val code = connection.responseCode) {
                200 -> return connection.inputStream.use(consume)
                301, 302, 303, 307, 308 -> url = URL(url, checkNotNull(connection.getHeaderField("Location")))
                404 -> if (allowNotFound) return null else error("GitHub 更新包不存在")
                403, 429 -> error("GitHub 暂时限制了请求，请稍后再试")
                else -> error("GitHub 更新请求失败（HTTP $code）")
            }
        } finally { connection.disconnect() }
    }
    error("GitHub 返回了过多跳转")
}

package chronos.reminders.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalUriHandler
import chronos.reminders.GitHubUpdates
import chronos.reminders.ReleaseAsset
import chronos.reminders.ReleasePlatform
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@Composable
fun rememberAppUpdate(version: String, platform: ReleasePlatform): AppUpdate {
    val scope = rememberCoroutineScope()
    return remember(version, platform, scope) { AppUpdate(version, platform, scope) }
}

class AppUpdate internal constructor(private val version: String, private val platform: ReleasePlatform, private val scope: CoroutineScope) {
    private var available by mutableStateOf<ReleaseAsset?>(null)
    private var busy by mutableStateOf<String?>(null)
    private var message by mutableStateOf<String?>(null)

    @Composable
    fun Rows(install: suspend (ReleaseAsset, (Int) -> Unit) -> Unit) {
        val uriHandler = LocalUriHandler.current
        SettingDivider()
        SettingRow("检查更新", enabled = busy == null, description = busy ?: message ?: "从 GitHub Releases 获取正式版本",
            onClick = { run("正在检查更新…") {
                available = null
                available = GitHubUpdates.check(version, platform)
                if (available == null) message = "已是最新版本"
            } })
        available?.let { asset ->
            SettingDivider()
            SettingRow("一键更新 · ${asset.version}", enabled = busy == null, onClick = {
                run("正在准备更新…") { install(asset) { progress -> busy = "正在下载更新 · $progress%" } }
            })
        }
        SettingDivider()
        SettingRow("查看 GitHub 发布", onClick = { uriHandler.openUri(GitHubUpdates.releasesPage) })
    }

    private fun run(status: String, operation: suspend () -> Unit) {
        if (busy != null) return
        busy = status
        message = null
        scope.launch {
            try { operation() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { message = "更新未完成：${error.message ?: error.javaClass.simpleName}" }
            finally { busy = null }
        }
    }
}

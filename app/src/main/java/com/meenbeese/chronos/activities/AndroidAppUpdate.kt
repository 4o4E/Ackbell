package com.meenbeese.chronos.activities

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.core.content.FileProvider
import chronos.reminders.GitHubUpdates
import chronos.reminders.ReleaseAsset
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.runtime.mutableStateOf

class UpdateFileProvider : FileProvider()

@Composable
internal fun rememberAndroidInstaller(activity: Activity): suspend (ReleaseAsset, (Int) -> Unit) -> Unit {
    val permissionResult = remember { mutableStateOf<CompletableDeferred<Unit>?>(null) }
    val manageInstall = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        permissionResult.value?.complete(Unit)
    }
    return { asset, progress ->
        val packages = activity.packageManager
        if (!packages.canRequestPackageInstalls()) {
            val pending = CompletableDeferred<Unit>()
            permissionResult.value = pending
            try {
                manageInstall.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.fromParts("package", activity.packageName, null)))
                pending.await()
            } finally { permissionResult.value = null }
            check(packages.canRequestPackageInstalls()) { "请允许 Ackbell 安装更新后重试" }
        }
        val apk = withContext(Dispatchers.IO) {
            val directory = activity.cacheDir.resolve("updates").toPath()
            Files.createDirectories(directory)
            val part = Files.createTempFile(directory, "ackbell-", ".part")
            try {
                GitHubUpdates.download(asset, part, progress)
                val file = directory.resolve("Ackbell.apk")
                Files.move(part, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                file.toFile()
            } finally { Files.deleteIfExists(part) }
        }
        val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.updates", apk)
        activity.startActivity(Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
    }
}

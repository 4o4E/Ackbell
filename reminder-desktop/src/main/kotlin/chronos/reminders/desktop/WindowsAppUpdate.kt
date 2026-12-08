package chronos.reminders.desktop

import chronos.reminders.GitHubUpdates
import chronos.reminders.ReleaseAsset
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.util.zip.ZipFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

private val imageFiles = listOf("Ackbell.exe", "app/Ackbell.cfg", "runtime/bin/server/jvm.dll")

internal fun isPackagedInstall(root: Path): Boolean = imageFiles.all { Files.isRegularFile(root.resolve(it)) }

internal suspend fun prepareWindowsUpdate(launcher: Path, asset: ReleaseAsset, progress: (Int) -> Unit) = withContext(Dispatchers.IO) {
    val root = launcher.parent
    check(isPackagedInstall(root)) { "请在免安装正式版中使用一键更新" }
    // 与安装目录同一卷，应用文件可用重命名替换；用户数据目录不参与更新。
    val stage = Files.createTempDirectory(root, ".ackbell-update-")
    var handedOff = false
    try {
        val archive = stage.resolve("update.zip")
        GitHubUpdates.download(asset, archive, progress)
        unpackWindowsUpdate(archive, stage.resolve("next"))
        Files.delete(archive)
        currentCoroutineContext().ensureActive()
        val bridge = extractWindowsBridge()
        ProcessBuilder(bridge.absolutePath, "--apply-update", ProcessHandle.current().pid().toString(), root.toString(), stage.toString())
            .directory(bridge.parentFile).redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        handedOff = true
    } finally {
        if (!handedOff) stage.toFile().deleteRecursively()
    }
}

internal fun unpackWindowsUpdate(archive: Path, destination: Path) {
    var extracted = 0L
    val buffer = ByteArray(64 * 1024)
    val imageRoots = setOf("Ackbell.exe", "app", "runtime")
    ZipFile(archive.toFile()).use { zip ->
        for (entry in zip.entries()) {
            val parts = entry.name.removeSuffix("/").split('/')
            check(parts.first() == "Ackbell" && parts.none { it.isEmpty() || it == "." || it == ".." || ':' in it || '\\' in it }) { "Windows 更新包的目录结构无效" }
            if (parts.size == 1) continue
            check(parts[1] in imageRoots) { "Windows 更新包包含未知文件" }
            val target = destination.resolve(parts.drop(1).joinToString("/"))
            if (entry.isDirectory) Files.createDirectories(target) else {
                Files.createDirectories(target.parent)
                Files.newOutputStream(target, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE).use { output ->
                    zip.getInputStream(entry).use { input ->
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            extracted += count
                            check(extracted <= 1024L * 1024 * 1024) { "Windows 更新解压超出大小限制" }
                            output.write(buffer, 0, count)
                        }
                    }
                }
            }
        }
    }
    check(isPackagedInstall(destination)) { "Windows 更新包不完整" }
}

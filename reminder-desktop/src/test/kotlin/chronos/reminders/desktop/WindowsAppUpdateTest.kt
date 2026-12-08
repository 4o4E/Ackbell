package chronos.reminders.desktop

import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

class WindowsAppUpdateTest {
    @Test fun stagesTheLauncherAndBundledRuntimeWithoutChangingTheInstalledApp() = inTemp { root ->
        val existing = root.resolve("Ackbell.exe")
        Files.writeString(existing, "installed")
        val zip = createZip(root, "Ackbell/Ackbell.exe", "Ackbell/app/Ackbell.cfg", "Ackbell/runtime/bin/server/jvm.dll")
        val staged = root.resolve("staged")
        unpackWindowsUpdate(zip, staged)
        assertEquals("installed", Files.readString(existing))
        assertEquals("Ackbell/Ackbell.exe", Files.readString(staged.resolve("Ackbell.exe")))
        assertEquals("Ackbell/runtime/bin/server/jvm.dll", Files.readString(staged.resolve("runtime/bin/server/jvm.dll")))
    }

    @Test fun rejectsPartialImagesAndEntriesOutsideTheStagingDirectory() = inTemp { root ->
        val staged = root.resolve("staged")
        assertFailsWith<IllegalStateException> { unpackWindowsUpdate(createZip(root, "Ackbell/Ackbell.exe"), staged) }
        assertFailsWith<IllegalStateException> { unpackWindowsUpdate(createZip(root, "Ackbell/app/../../escaped"), staged) }
        assertFalse(Files.exists(root.resolve("escaped")))
    }

    private fun inTemp(test: (Path) -> Unit) {
        val temp = Files.createTempDirectory("ackbell-stage-test-")
        try { test(temp) } finally { temp.toFile().deleteRecursively() }
    }

    private fun createZip(root: Path, vararg files: String): Path = Files.createTempFile(root, "release", ".zip").also { file ->
        ZipOutputStream(Files.newOutputStream(file)).use { zip ->
            files.forEach { name ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(name.encodeToByteArray())
                zip.closeEntry()
            }
        }
    }
}

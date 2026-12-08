package chronos.reminders

import java.io.ByteArrayOutputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class GitHubUpdatesTest {
    private val payload = "abc".encodeToByteArray()
    private val digest = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
    private val windows = "Ackbell-v1.10.0-windows-x64.zip"
    private val android = "Ackbell-v1.10.0.apk"

    @Test fun selectsPlatformAssetOnlyForANewerStableRelease() {
        val metadata = release(asset(windows), asset(android))
        assertNull(selectUpdate("1.10.0", ReleasePlatform.Android, metadata))
        assertNull(selectUpdate("2.0.0", ReleasePlatform.Windows, metadata))
        assertNull(selectUpdate("1.9.2", ReleasePlatform.Windows, release(asset(windows), prerelease = true)))
        assertEquals(android, assertNotNull(selectUpdate("1.9.2", ReleasePlatform.Android, metadata)).url.substringAfterLast('/'))
        assertEquals(windows, assertNotNull(selectUpdate("1.9.2", ReleasePlatform.Windows, metadata)).url.substringAfterLast('/'))
    }

    @Test fun missingPlatformUnrelatedUrlAndMissingDigestAreNotInstallable() {
        assertFailsWith<IllegalStateException> { selectUpdate("1.9.2", ReleasePlatform.Windows, release(asset(android))) }
        assertFailsWith<IllegalStateException> {
            selectUpdate("1.9.2", ReleasePlatform.Android, release(asset(android).replace("github.com/4o4E", "github.com/another")))
        }
        assertFailsWith<IllegalStateException> {
            selectUpdate("1.9.2", ReleasePlatform.Android, release(asset(android).replace("sha256:$digest", "")))
        }
    }

    @Test fun acceptsExactAssetAndRejectsTruncatedExtendedOrCorruptedDownloads() {
        val asset = assertNotNull(selectUpdate("1.9.2", ReleasePlatform.Android, release(asset(android))))
        val output = ByteArrayOutputStream()
        val progress = mutableListOf<Int>()
        copyVerified(asset, payload.inputStream(), output, progress::add)
        assertContentEquals(payload, output.toByteArray())
        assertEquals(100, progress.last())
        for (bad in listOf("ab", "abcd", "abd")) {
            assertFailsWith<IllegalStateException> {
                copyVerified(asset, bad.byteInputStream(), ByteArrayOutputStream()) {}
            }
        }
    }

    private fun release(vararg assets: String, prerelease: Boolean = false) =
        """{"tag_name":"v1.10.0","draft":false,"prerelease":$prerelease,"assets":[${assets.joinToString()}]}"""

    private fun asset(name: String) =
        """{"name":"$name","browser_download_url":"https://github.com/4o4E/Ackbell/releases/download/v1.10.0/$name","size":3,"digest":"sha256:$digest"}"""
}

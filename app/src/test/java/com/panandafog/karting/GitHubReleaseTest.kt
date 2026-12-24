package com.panandafog.karting

import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File

class GitHubReleaseTest {
    @Test fun installedVersionMatchesUpdateOrdering() {
        assertEquals(releaseCode(BuildConfig.VERSION_NAME), BuildConfig.VERSION_CODE.toLong())
    }

    private val hash = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
    private val tag = "${BuildConfig.RELEASES_URL}/tag/"
    private val checksum = "$hash  KartingSPb-arm64-v8a.apk\n"

    @Test fun onlyOfferNewerSignedChannelVersions() {
        assertEquals(1L, releaseCode("0.1.0"))
        assertEquals(1001L, releaseCode("0.1.1"))
        assertTrue(releaseCode("0.10.0") > releaseCode("0.9.9"))
        assertNull(GitHubRelease.newerVersion(tag + "v0.1.1", 1001))
        assertNull(GitHubRelease.newerVersion(tag + "v0.1.1", 2000))
        assertEquals("0.1.1", GitHubRelease.newerVersion(tag + "v0.1.1", 1))
        val next = GitHubRelease.fromChecksum("0.1.1", 3, checksum)
        assertEquals("${BuildConfig.RELEASES_URL}/download/v0.1.1/KartingSPb-arm64-v8a.apk", next.url)
        assertEquals(next, GitHubRelease.restore(next.cached()))
        assertEquals("KartingSPb-0.1.0-arm64-v8a.apk", GitHubRelease.apkName("0.1.0"))
    }

    @Test fun ignoreInvalidReleases() {
        for (invalid in listOf("0.1.1", "v0.1.1-rc", "v01.1.1", "v2.1000.0", "v1.0.0/other")) {
            assertThrows(IllegalArgumentException::class.java) {
                GitHubRelease.newerVersion(tag + invalid, 1)
            }
        }
        assertThrows(IllegalArgumentException::class.java) {
            GitHubRelease.newerVersion("https://example.invalid/v0.1.1", 1)
        }
        for (bad in listOf("$hash  preview.apk", "abc  KartingSPb-arm64-v8a.apk", checksum + checksum)) {
            assertThrows(IllegalArgumentException::class.java) { GitHubRelease.fromChecksum("0.1.1", 3, bad) }
        }
        for (size in listOf(0L, -1L, Long.MAX_VALUE)) {
            assertThrows(IllegalArgumentException::class.java) { GitHubRelease.fromChecksum("0.1.1", size, checksum) }
        }
    }

    @Test fun verifyBytesBeforeInstall() {
        val next = GitHubRelease.fromChecksum("0.1.1", 3, checksum)
        val output = ByteArrayOutputStream()
        var percent = 0
        next.copyVerified("abc".byteInputStream(), output) { percent = it }
        assertEquals("abc", output.toString())
        assertEquals(100, percent)
        for (bad in listOf("ab", "abcde", "abd")) {
            assertThrows(IllegalArgumentException::class.java) {
                next.copyVerified(bad.byteInputStream(), ByteArrayOutputStream()) {}
            }
        }
    }

    @Test fun checkIntervalSurvivesClockChanges() {
        assertTrue(elapsedSince(100, 0, UPDATE_DAY))
        assertFalse(elapsedSince(UPDATE_DAY, 1, UPDATE_DAY))
        assertTrue(elapsedSince(UPDATE_DAY + 1, 1, UPDATE_DAY))
        assertTrue(elapsedSince(100, 200, UPDATE_DAY))
    }

    @Test fun releaseOriginIsIsolated() {
        if (BuildConfig.BUILD_TYPE == "updateDemo") {
            assertTrue(BuildConfig.DEBUG)
            assertEquals("com.panandafog.karting.updatetest", BuildConfig.APPLICATION_ID)
            assertEquals("http://127.0.0.1:18765/releases", BuildConfig.RELEASES_URL)
        } else {
            assertEquals("https://github.com/panandafog/KartingSPb-Android/releases", BuildConfig.RELEASES_URL)
        }
    }

    @Test fun publicReleaseDownload() {
        assumeTrue(BuildConfig.BUILD_TYPE != "updateDemo")
        assumeTrue(java.lang.Boolean.getBoolean("liveSmoke"))
        val item = requireNotNull(GitHubUpdates.latest(0))
        val file = File.createTempFile("github-update", ".apk")
        try {
            GitHubUpdates.download(item, file) {}
            assertEquals(item.size, file.length())
        } finally {
            file.delete()
        }
    }
}

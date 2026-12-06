package com.driezy.medlog.capability.update

import com.driezy.medlog.capability.update.application.parseExpectedSha256
import com.driezy.medlog.capability.update.remote.GitHubReleaseClient
import com.driezy.medlog.capability.update.remote.GitHubReleaseDto
import com.driezy.medlog.data.repository.UpdateChannel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ApkUpdateDownloaderTest {
    @Test
    fun `parses standard sha256sum entries for matching APK filename`() {
        val hashA = "a".repeat(64)
        val hashB = "b".repeat(64)
        val sums = """
            $hashA  Anshin-v1.31.0-arm64-v8a.apk
            $hashB *Anshin-v1.31.0-universal.apk
        """.trimIndent()

        assertEquals(hashA, parseExpectedSha256(sums, "Anshin-v1.31.0-arm64-v8a.apk"))
        assertEquals(hashB, parseExpectedSha256(sums, "Anshin-v1.31.0-universal.apk"))
        assertNull(parseExpectedSha256(sums, "Anshin-v1.31.0-armeabi-v7a.apk"))
        assertNull(
            parseExpectedSha256(
                sumsContent = "not-a-valid-hash  Anshin-v1.31.0-arm64-v8a.apk",
                fileName = "Anshin-v1.31.0-arm64-v8a.apk",
            ),
        )
    }

    @Test
    fun `selects highest eligible release for stable vs dev channel`() {
        val releases = listOf(
            GitHubReleaseDto(tagName = "v1.33.0-rc1", prerelease = true, draft = true, htmlUrl = "https://example/d"),
            GitHubReleaseDto(tagName = "v1.32.0-rc1", prerelease = true, draft = false, htmlUrl = "https://example/rc"),
            GitHubReleaseDto(tagName = "v1.31.0", prerelease = false, draft = false, htmlUrl = "https://example/s"),
            GitHubReleaseDto(tagName = "v1.30.2", prerelease = false, draft = false, htmlUrl = "https://example/old"),
        )

        assertEquals(
            "v1.31.0",
            GitHubReleaseClient.selectLatestReleaseForChannel(releases, UpdateChannel.STABLE)?.tagName,
        )
        assertEquals(
            "v1.32.0-rc1",
            GitHubReleaseClient.selectLatestReleaseForChannel(releases, UpdateChannel.DEV)?.tagName,
        )
    }
}

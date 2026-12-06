package com.driezy.medlog.capability.update

import com.driezy.medlog.capability.update.application.parseExpectedSha256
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
}

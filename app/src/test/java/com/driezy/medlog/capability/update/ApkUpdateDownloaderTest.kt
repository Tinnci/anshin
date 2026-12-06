package com.driezy.medlog.capability.update

import com.driezy.medlog.capability.update.application.parseExpectedSha256
import com.driezy.medlog.capability.update.remote.AkamsMirrorDiscovery
import com.driezy.medlog.capability.update.remote.GitHubMirrorFailoverClient
import com.driezy.medlog.capability.update.remote.GitHubReleaseClient
import com.driezy.medlog.capability.update.remote.GitHubReleaseDto
import com.driezy.medlog.data.repository.UpdateChannel
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.InetAddress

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

    @Test
    fun `isPublicIp accepts global unicast and rejects private or reserved ranges`() {
        assertTrue(AkamsMirrorDiscovery.isPublicIp(InetAddress.getByName("1.1.1.1")))
        assertTrue(AkamsMirrorDiscovery.isPublicIp(InetAddress.getByName("140.82.121.4")))
        assertTrue(AkamsMirrorDiscovery.isPublicIp(InetAddress.getByName("2606:4700:4700::1111")))

        assertFalse(AkamsMirrorDiscovery.isPublicIp(InetAddress.getByName("127.0.0.1")))
        assertFalse(AkamsMirrorDiscovery.isPublicIp(InetAddress.getByName("10.0.0.1")))
        assertFalse(AkamsMirrorDiscovery.isPublicIp(InetAddress.getByName("192.168.1.10")))
        assertFalse(AkamsMirrorDiscovery.isPublicIp(InetAddress.getByName("100.64.0.1")))
        assertFalse(AkamsMirrorDiscovery.isPublicIp(InetAddress.getByName("192.0.2.1")))
        assertFalse(AkamsMirrorDiscovery.isPublicIp(InetAddress.getByName("::1")))
        assertFalse(AkamsMirrorDiscovery.isPublicIp(InetAddress.getByName("2001:db8::1")))
    }

    @Test
    fun `redirect allowlist and stripMirrorPrefix guard mirror failover`() {
        assertTrue(
            AkamsMirrorDiscovery.isAllowedRedirectTarget(
                "https://objects.githubusercontent.com/asset.apk".toHttpUrl(),
                "https://ghproxy.net",
            ),
        )
        assertTrue(
            AkamsMirrorDiscovery.isAllowedRedirectTarget(
                "https://ghproxy.net/https://github.com/Tinnci/anshin/releases/download/v1/a.apk".toHttpUrl(),
                "https://ghproxy.net",
            ),
        )
        assertFalse(
            AkamsMirrorDiscovery.isAllowedRedirectTarget(
                "https://evil.example.com/payload.apk".toHttpUrl(),
                "https://ghproxy.net",
            ),
        )
        assertFalse(
            AkamsMirrorDiscovery.isAllowedRedirectTarget(
                "http://github.com/Tinnci/anshin".toHttpUrl(),
                "https://ghproxy.net",
            ),
        )

        val canonical = "https://github.com/Tinnci/anshin/releases/download/v1.32.0/Anshin-v1.32.0-arm64-v8a.apk"
        assertEquals(
            canonical,
            AkamsMirrorDiscovery.stripMirrorPrefix("https://ghproxy.net/$canonical"),
        )
    }

    @Test
    fun `mirror failover remembers preferred mirror and blocks untrusted redirects`() {
        val apkUrl = "https://github.com/Tinnci/anshin/releases/download/v1.32.0/Anshin-v1.32.0-arm64-v8a.apk"
        val sumsUrl = "https://github.com/Tinnci/anshin/releases/download/v1.32.0/SHA256SUMS"
        val requested = mutableListOf<String>()

        val okHttp = OkHttpClient.Builder()
            .addInterceptor(
                Interceptor { chain ->
                    val req = chain.request()
                    val url = req.url.toString()
                    requested.add(url)
                    when {
                        url == apkUrl -> throw IOException("direct github blocked")
                        url.startsWith("https://bad-redirect.example/") -> Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(302)
                            .message("Found")
                            .header("Location", "https://evil.example.com/hijack.apk")
                            .body("".toResponseBody("text/plain".toMediaType()))
                            .build()
                        url == "https://fast-mirror.example/$apkUrl" -> Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .body("apk-bytes".toResponseBody("application/octet-stream".toMediaType()))
                            .build()
                        url == "https://fast-mirror.example/$sumsUrl" -> Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .body("sums-ok".toResponseBody("text/plain".toMediaType()))
                            .build()
                        else -> throw IOException("unexpected url: $url")
                    }
                },
            )
            .build()

        val failoverClient = GitHubMirrorFailoverClient(
            okHttpClient = okHttp,
            defaultMirrors = listOf("https://bad-redirect.example", "https://fast-mirror.example"),
        )

        val apkBody = failoverClient.executeWithFailover(apkUrl, "Test/1.0") { response, _ ->
            response.body.string()
        }
        assertEquals("apk-bytes", apkBody)
        assertEquals("https://fast-mirror.example", failoverClient.preferredMirror)

        val sumsBody = failoverClient.executeWithFailover(sumsUrl, "Test/1.0") { response, _ ->
            response.body.string()
        }
        assertEquals("sums-ok", sumsBody)
        assertEquals("https://fast-mirror.example/$sumsUrl", requested.last())
    }
}

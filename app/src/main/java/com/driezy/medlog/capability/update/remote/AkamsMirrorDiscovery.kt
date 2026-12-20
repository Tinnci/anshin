package com.driezy.medlog.capability.update.remote

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.ByteArrayOutputStream
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.util.concurrent.TimeUnit

internal object AkamsMirrorDiscovery {

    const val AKAMS_BASE_URL = "https://github.akams.cn"
    val DEFAULT_MIRRORS = listOf("https://ghproxy.net", "https://gh-proxy.com")
    const val TRUSTED_REPO_PREFIX = "https://github.com/Tinnci/anshin/"

    const val MAX_HTML_BYTES = 128 * 1024
    const val MAX_CHUNK_BYTES = 2 * 1024 * 1024
    const val MAX_CHUNKS = 16
    const val MAX_NODES = 10
    const val DEFAULT_DISCOVERY_BUDGET_MS = 6_000L

    private val CHUNK_PATH_REGEX = Regex("""/_next/static/chunks/[a-zA-Z0-9_.~-]+\.js""")
    private val NODE_REGEX = Regex("""label:\s*"(?:contribute|search)",\s*value:\s*"([a-zA-Z0-9.-]+)"""")
    private val IPV4_REGEX = Regex("""^\d+(?:\.\d+){3}$""")
    private val HOST_CHAR_REGEX = Regex("""^[a-z0-9.-]+$""")

    fun sanitizeMirrorHost(raw: String): String? {
        val trimmed = raw.trim()
            .lowercase()
            .removePrefix("https://")
            .removePrefix("http://")
            .trimEnd('/')

        if (trimmed.isEmpty() || trimmed.length > 253) return null
        if (!trimmed.contains('.')) return null
        if (trimmed.contains(':')) return null
        if (!HOST_CHAR_REGEX.matches(trimmed)) return null
        if (IPV4_REGEX.matches(trimmed)) return null
        if (trimmed == "localhost" ||
            trimmed.endsWith(".localhost") ||
            trimmed.endsWith(".local") ||
            trimmed.endsWith(".internal")
        ) {
            return null
        }

        val labels = trimmed.split('.')
        if (labels.any { it.isEmpty() || it.startsWith('-') || it.endsWith('-') }) {
            return null
        }

        return "https://$trimmed"
    }

    fun extractChunkPaths(html: String): List<String> = CHUNK_PATH_REGEX.findAll(html)
        .map { it.value }
        .distinct()
        .take(MAX_CHUNKS)
        .toList()

    fun extractMirrorNodes(js: String): List<String> = NODE_REGEX.findAll(js)
        .mapNotNull { match -> sanitizeMirrorHost(match.groupValues[1]) }
        .distinct()
        .take(MAX_NODES)
        .toList()

    private val ALLOWED_GITHUB_HOSTS = setOf(
        "github.com",
        "api.github.com",
        "release-assets.githubusercontent.com",
        "objects.githubusercontent.com",
    )

    /**
     * Reports whether [address] is a globally routable public unicast IPv4 or IPv6 address,
     * rejecting loopback, RFC1918, CGNAT, link-local, documentation, multicast, and unspecified ranges.
     */
    fun isPublicIp(address: InetAddress): Boolean {
        if (isNonGlobalAddress(address)) return false
        return when (address) {
            is Inet4Address -> isPublicIpv4(address.address)
            is Inet6Address -> isPublicIpv6(address.address)
            else -> false
        }
    }

    private fun isNonGlobalAddress(address: InetAddress): Boolean {
        val local = address.isAnyLocalAddress || address.isLoopbackAddress || address.isLinkLocalAddress
        return local || address.isSiteLocalAddress || address.isMulticastAddress
    }

    private fun isPublicIpv4(bytes: ByteArray): Boolean {
        if (bytes.size != 4) return false
        val a = bytes[0].toInt() and 0xFF
        val b = bytes[1].toInt() and 0xFF
        val c = bytes[2].toInt() and 0xFF
        if (a == 0 || a >= 224) return false
        if (a == 100 && b in 64..127) return false // CGNAT 100.64.0.0/10
        if (a == 198 && (b == 18 || b == 19)) return false // Benchmarking 198.18.0.0/15
        return !isDocumentationOrProtocolIpv4(a, b, c)
    }

    private fun isDocumentationOrProtocolIpv4(a: Int, b: Int, c: Int): Boolean {
        val prefix = Triple(a, b, c)
        return prefix in RESERVED_IPV4_PREFIXES
    }

    private val RESERVED_IPV4_PREFIXES = setOf(
        Triple(192, 0, 0), // IETF Protocol Assignments
        Triple(192, 0, 2), // TEST-NET-1
        Triple(198, 51, 100), // TEST-NET-2
        Triple(203, 0, 113), // TEST-NET-3
    )

    private fun isPublicIpv6(bytes: ByteArray): Boolean {
        if (bytes.size != 16) return false
        val first = ((bytes[0].toInt() and 0xFF) shl 8) or (bytes[1].toInt() and 0xFF)
        val second = ((bytes[2].toInt() and 0xFF) shl 8) or (bytes[3].toInt() and 0xFF)
        // Global unicast 2000::/3 excluding 2001:db8::/32 documentation prefix.
        return (first and 0xE000) == 0x2000 && !(first == 0x2001 && second == 0x0DB8)
    }

    /** Checks whether a redirect [url] is permitted for a direct GitHub or [mirrorBase] request. */
    fun isAllowedRedirectTarget(url: HttpUrl, mirrorBase: String?): Boolean {
        if (!url.isHttps) return false
        if (url.username.isNotEmpty() || url.password.isNotEmpty()) return false
        if (url.port != 443) return false
        val host = url.host.lowercase()
        val mirrorHost = mirrorBase?.toHttpUrlOrNull()?.host?.lowercase()
        if (mirrorHost != null && host == mirrorHost) return true
        return host in ALLOWED_GITHUB_HOSTS
    }

    fun isMirrorableGitHubUrl(url: String): Boolean {
        val parsed = url.toHttpUrlOrNull() ?: return false
        if (!parsed.isHttps || parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) return false
        return parsed.host.lowercase() in ALLOWED_GITHUB_HOSTS
    }

    /**
     * If [url] was previously rewritten onto a mirror (`https://<mirror>/https://github.com/...`),
     * extracts and returns the canonical GitHub HTTPS URL; otherwise returns [url] unchanged.
     */
    fun stripMirrorPrefix(url: String): String {
        val embeddedIndex = url.indexOf("/https://")
        if (embeddedIndex > 0) {
            val candidate = url.substring(embeddedIndex + 1)
            if (isMirrorableGitHubUrl(candidate)) return candidate
        }
        return url
    }

    fun proxiedUrl(mirrorBase: String, targetUrl: String): String = "${mirrorBase.trimEnd('/')}/$targetUrl"

    fun rewriteReleaseForMirror(release: GitHubReleaseDto, mirrorBase: String): GitHubReleaseDto {
        val rewrittenAssets = release.assets.map { asset ->
            if (isTrustedRepoUrl(asset.browserDownloadUrl)) {
                asset.copy(browserDownloadUrl = proxiedUrl(mirrorBase, asset.browserDownloadUrl))
            } else {
                asset
            }
        }
        val rewrittenHtmlUrl = if (isTrustedRepoUrl(release.htmlUrl)) {
            proxiedUrl(mirrorBase, release.htmlUrl)
        } else {
            release.htmlUrl
        }
        return release.copy(
            htmlUrl = rewrittenHtmlUrl,
            assets = rewrittenAssets,
        )
    }

    fun discoverMirrors(
        okHttpClient: OkHttpClient,
        userAgent: String,
        akamsBaseUrl: String = AKAMS_BASE_URL,
        budgetMs: Long = DEFAULT_DISCOVERY_BUDGET_MS,
        nowMs: () -> Long = System::currentTimeMillis,
    ): List<String> {
        val base = akamsBaseUrl.trimEnd('/')
        val deadlineMs = nowMs() + budgetMs.coerceAtLeast(500L)
        val html = fetchBoundedText(okHttpClient, base, userAgent, MAX_HTML_BYTES, deadlineMs, nowMs)
            ?: return emptyList()
        val chunkPaths = extractChunkPaths(html)
        var result: List<String> = emptyList()
        var index = 0
        while (index < chunkPaths.size && nowMs() < deadlineMs && result.isEmpty()) {
            val js = fetchBoundedText(
                okHttpClient,
                "$base${chunkPaths[index]}",
                userAgent,
                MAX_CHUNK_BYTES,
                deadlineMs,
                nowMs,
            )
            if (js != null) {
                result = extractMirrorNodes(js)
            }
            index++
        }
        return result
    }

    private fun isTrustedRepoUrl(url: String): Boolean = url.startsWith(TRUSTED_REPO_PREFIX, ignoreCase = true)

    private fun fetchBoundedText(
        okHttpClient: OkHttpClient,
        url: String,
        userAgent: String,
        maxBytes: Int,
        deadlineMs: Long,
        nowMs: () -> Long,
    ): String? {
        val remainingMs = deadlineMs - nowMs()
        if (remainingMs <= 0L) return null
        val boundedClient = okHttpClient.newBuilder()
            .callTimeout(remainingMs.coerceAtLeast(250L), TimeUnit.MILLISECONDS)
            .build()
        return try {
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", userAgent)
                .get()
                .build()
            boundedClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                readBoundedUtf8(response, maxBytes)
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun readBoundedUtf8(response: Response, maxBytes: Int): String {
        val input = response.body.byteStream()
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var total = 0
        while (total < maxBytes) {
            val toRead = minOf(buffer.size, maxBytes - total)
            val read = input.read(buffer, 0, toRead)
            if (read <= 0) break
            output.write(buffer, 0, read)
            total += read
        }
        return output.toString(Charsets.UTF_8.name())
    }
}

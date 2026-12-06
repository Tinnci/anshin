package com.driezy.medlog.capability.update.remote

import com.driezy.medlog.BuildConfig
import com.driezy.medlog.capability.update.model.SemVer
import com.driezy.medlog.data.repository.UpdateChannel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

interface AppUpdateService {
    suspend fun fetchLatestRelease(): Result<GitHubReleaseDto>
    suspend fun fetchLatestRelease(channel: UpdateChannel): Result<GitHubReleaseDto> = fetchLatestRelease()
}

@Singleton
class GitHubReleaseClient @Inject constructor(private val okHttpClient: OkHttpClient) : AppUpdateService {

    private var defaultMirrors: List<String> = AkamsMirrorDiscovery.DEFAULT_MIRRORS
    private var akamsBaseUrl: String = AkamsMirrorDiscovery.AKAMS_BASE_URL

    @Volatile
    private var cachedAkamsMirrors: List<String>? = null

    internal constructor(
        okHttpClient: OkHttpClient,
        defaultMirrors: List<String> = AkamsMirrorDiscovery.DEFAULT_MIRRORS,
        akamsBaseUrl: String = AkamsMirrorDiscovery.AKAMS_BASE_URL,
    ) : this(okHttpClient) {
        this.defaultMirrors = defaultMirrors
        this.akamsBaseUrl = akamsBaseUrl
    }

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    override suspend fun fetchLatestRelease(): Result<GitHubReleaseDto> = fetchLatestRelease(UpdateChannel.STABLE)

    override suspend fun fetchLatestRelease(channel: UpdateChannel): Result<GitHubReleaseDto> =
        withContext(Dispatchers.IO) {
            val userAgent = "Anshin-Android/${BuildConfig.VERSION_NAME}"
            val targetUrl = when (channel) {
                UpdateChannel.STABLE -> LATEST_RELEASE_URL
                UpdateChannel.DEV -> ALL_RELEASES_URL
            }
            var lastError: Throwable? = null

            runCatching { executeChannelRequest(targetUrl, userAgent, channel) }
                .onSuccess { return@withContext Result.success(it) }
                .onFailure { lastError = it }

            val triedMirrors = LinkedHashSet<String>()
            for (mirror in defaultMirrors) {
                triedMirrors.add(mirror)
                runCatching {
                    val proxied = AkamsMirrorDiscovery.proxiedUrl(mirror, targetUrl)
                    val release = executeChannelRequest(proxied, userAgent, channel)
                    AkamsMirrorDiscovery.rewriteReleaseForMirror(release, mirror)
                }.onSuccess { return@withContext Result.success(it) }
                    .onFailure { lastError = it }
            }

            val discovered = cachedAkamsMirrors ?: AkamsMirrorDiscovery.discoverMirrors(
                okHttpClient = okHttpClient,
                userAgent = userAgent,
                akamsBaseUrl = akamsBaseUrl,
            ).also { cachedAkamsMirrors = it }

            for (mirror in discovered) {
                if (!triedMirrors.add(mirror)) continue
                runCatching {
                    val proxied = AkamsMirrorDiscovery.proxiedUrl(mirror, targetUrl)
                    val release = executeChannelRequest(proxied, userAgent, channel)
                    AkamsMirrorDiscovery.rewriteReleaseForMirror(release, mirror)
                }.onSuccess { return@withContext Result.success(it) }
                    .onFailure { lastError = it }
            }

            Result.failure(lastError ?: IOException("Failed to fetch latest release"))
        }

    private fun executeChannelRequest(url: String, userAgent: String, channel: UpdateChannel): GitHubReleaseDto {
        val body = executeGetBody(url, userAgent)
        return when (channel) {
            UpdateChannel.STABLE -> json.decodeFromString<GitHubReleaseDto>(body)
            UpdateChannel.DEV -> {
                val releases = json.decodeFromString<List<GitHubReleaseDto>>(body)
                selectLatestReleaseForChannel(releases, channel)
                    ?: throw IOException("No eligible release found for channel $channel")
            }
        }
    }

    private fun executeGetBody(url: String, userAgent: String): String {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", userAgent)
            .header("Accept", "application/vnd.github.v3+json")
            .get()
            .build()

        okHttpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("GitHub API error HTTP ${response.code}: ${response.message}")
            }
            val body = response.body.string()
            if (body.isBlank()) throw IOException("Empty response body from GitHub API")
            return body
        }
    }

    companion object {
        const val LATEST_RELEASE_URL = "https://api.github.com/repos/Tinnci/anshin/releases/latest"
        const val ALL_RELEASES_URL = "https://api.github.com/repos/Tinnci/anshin/releases?per_page=10"

        internal fun selectLatestReleaseForChannel(
            releases: List<GitHubReleaseDto>,
            channel: UpdateChannel,
        ): GitHubReleaseDto? = releases
            .asSequence()
            .filter { !it.draft }
            .filter { channel == UpdateChannel.DEV || !it.prerelease }
            .mapNotNull { dto -> SemVer.parseOrNull(dto.tagName)?.let { ver -> ver to dto } }
            .maxByOrNull { (ver, _) -> ver }
            ?.second
    }
}

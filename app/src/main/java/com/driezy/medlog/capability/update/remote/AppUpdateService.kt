package com.driezy.medlog.capability.update.remote

import com.driezy.medlog.BuildConfig
import com.driezy.medlog.capability.update.model.SemVer
import com.driezy.medlog.capability.update.model.UpdateHighlightDto
import com.driezy.medlog.capability.update.model.UpdateManifestDto
import com.driezy.medlog.data.repository.UpdateChannel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

data class ReleaseRangeResult(val releases: List<GitHubReleaseDto>, val truncated: Boolean = false)

interface AppUpdateService {
    suspend fun fetchLatestRelease(): Result<GitHubReleaseDto>
    suspend fun fetchLatestRelease(channel: UpdateChannel): Result<GitHubReleaseDto> = fetchLatestRelease()

    suspend fun fetchReleasesInRange(
        fromVersionExclusive: String?,
        toVersionInclusive: String,
        channel: UpdateChannel = UpdateChannel.STABLE,
        perPage: Int = DEFAULT_RANGE_PER_PAGE,
    ): Result<ReleaseRangeResult> = fetchLatestRelease(channel).map { ReleaseRangeResult(listOf(it)) }

    suspend fun fetchManifestHighlights(manifestUrl: String): Result<List<UpdateHighlightDto>> =
        Result.success(emptyList())

    companion object {
        const val DEFAULT_RANGE_PER_PAGE = 30
    }
}

@Singleton
class GitHubReleaseClient @Inject constructor(private val mirrorFailoverClient: GitHubMirrorFailoverClient) :
    AppUpdateService {

    internal constructor(
        okHttpClient: OkHttpClient,
        defaultMirrors: List<String> = AkamsMirrorDiscovery.DEFAULT_MIRRORS,
        akamsBaseUrl: String = AkamsMirrorDiscovery.AKAMS_BASE_URL,
    ) : this(
        GitHubMirrorFailoverClient(
            okHttpClient = okHttpClient,
            defaultMirrors = defaultMirrors,
            akamsBaseUrl = akamsBaseUrl,
        ),
    )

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
            runCatching {
                mirrorFailoverClient.executeWithFailover(
                    targetUrl = targetUrl,
                    userAgent = userAgent,
                    extraHeaders = mapOf("Accept" to "application/vnd.github.v3+json"),
                ) { response, usedMirror ->
                    val body = response.body.string()
                    if (body.isBlank()) throw IOException("Empty response body from GitHub API")
                    val release = decodeReleaseForChannel(body, channel)
                    if (usedMirror != null) {
                        AkamsMirrorDiscovery.rewriteReleaseForMirror(release, usedMirror)
                    } else {
                        release
                    }
                }
            }
        }

    override suspend fun fetchReleasesInRange(
        fromVersionExclusive: String?,
        toVersionInclusive: String,
        channel: UpdateChannel,
        perPage: Int,
    ): Result<ReleaseRangeResult> = withContext(Dispatchers.IO) {
        val userAgent = "Anshin-Android/${BuildConfig.VERSION_NAME}"
        val clampedPerPage = perPage.coerceIn(1, 100)
        val targetUrl = "$RELEASES_BASE_URL?per_page=$clampedPerPage"
        runCatching {
            mirrorFailoverClient.executeWithFailover(
                targetUrl = targetUrl,
                userAgent = userAgent,
                extraHeaders = mapOf("Accept" to "application/vnd.github.v3+json"),
            ) { response, _ ->
                val body = response.body.string()
                if (body.isBlank()) throw IOException("Empty response body from GitHub API")
                val releases = json.decodeFromString<List<GitHubReleaseDto>>(body)
                selectReleasesInRange(
                    releases = releases,
                    fromVersionExclusive = fromVersionExclusive,
                    toVersionInclusive = toVersionInclusive,
                    channel = channel,
                    pageSize = clampedPerPage,
                )
            }
        }
    }

    override suspend fun fetchManifestHighlights(manifestUrl: String): Result<List<UpdateHighlightDto>> =
        withContext(Dispatchers.IO) {
            val userAgent = "Anshin-Android/${BuildConfig.VERSION_NAME}"
            runCatching {
                mirrorFailoverClient.executeWithFailover(
                    targetUrl = manifestUrl,
                    userAgent = userAgent,
                ) { response, _ ->
                    val body = response.body.string()
                    if (body.isBlank()) return@executeWithFailover emptyList()
                    json.decodeFromString<UpdateManifestDto>(body).highlights
                }
            }
        }

    private fun decodeReleaseForChannel(body: String, channel: UpdateChannel): GitHubReleaseDto = when (channel) {
        UpdateChannel.STABLE -> json.decodeFromString<GitHubReleaseDto>(body)
        UpdateChannel.DEV -> {
            val releases = json.decodeFromString<List<GitHubReleaseDto>>(body)
            selectLatestReleaseForChannel(releases, channel)
                ?: throw IOException("No eligible release found for channel $channel")
        }
    }

    companion object {
        const val LATEST_RELEASE_URL = "https://api.github.com/repos/Tinnci/anshin/releases/latest"
        const val ALL_RELEASES_URL = "https://api.github.com/repos/Tinnci/anshin/releases?per_page=10"
        const val RELEASES_BASE_URL = "https://api.github.com/repos/Tinnci/anshin/releases"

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

        internal fun selectReleasesInRange(
            releases: List<GitHubReleaseDto>,
            fromVersionExclusive: String?,
            toVersionInclusive: String,
            channel: UpdateChannel,
            pageSize: Int = AppUpdateService.DEFAULT_RANGE_PER_PAGE,
        ): ReleaseRangeResult {
            val fromVer = fromVersionExclusive?.takeIf { it.isNotBlank() }?.let(SemVer::parseOrNull)
            val toVer = SemVer.parseOrNull(toVersionInclusive)
            val eligible = releases
                .asSequence()
                .filter { !it.draft }
                .filter { channel == UpdateChannel.DEV || !it.prerelease }
                .mapNotNull { dto -> SemVer.parseOrNull(dto.tagName)?.let { ver -> ver to dto } }
                .filter { (ver, _) ->
                    val withinUpper = toVer == null || ver <= toVer
                    val withinLower = fromVer == null || ver > fromVer
                    withinUpper && withinLower
                }
                .sortedByDescending { (ver, _) -> ver }
                .toList()

            val oldestInPage = releases
                .asSequence()
                .filter { !it.draft }
                .mapNotNull { SemVer.parseOrNull(it.tagName) }
                .minOrNull()
            val truncated = fromVer != null &&
                releases.size >= pageSize &&
                oldestInPage != null &&
                oldestInPage > fromVer

            return ReleaseRangeResult(
                releases = eligible.map { it.second },
                truncated = truncated,
            )
        }
    }
}

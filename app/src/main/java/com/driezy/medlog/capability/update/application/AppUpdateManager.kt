package com.driezy.medlog.capability.update.application

import android.content.Intent
import android.graphics.Bitmap
import com.driezy.medlog.BuildConfig
import com.driezy.medlog.capability.update.model.AppUpdateDownloadState
import com.driezy.medlog.capability.update.model.AppUpdateInfo
import com.driezy.medlog.capability.update.model.AppUpdateState
import com.driezy.medlog.capability.update.model.CachedReleaseNote
import com.driezy.medlog.capability.update.model.WhatsNewState
import com.driezy.medlog.capability.update.model.aggregateCrossVersionNotes
import com.driezy.medlog.capability.update.model.buildCompareUrl
import com.driezy.medlog.capability.update.model.classifyUpdateError
import com.driezy.medlog.capability.update.model.decodeCachedReleaseNotes
import com.driezy.medlog.capability.update.model.encodeCachedReleaseNotes
import com.driezy.medlog.capability.update.model.isPatchOnlyUpgrade
import com.driezy.medlog.capability.update.model.normalizeVersionTag
import com.driezy.medlog.capability.update.model.shouldShowWhatsNew
import com.driezy.medlog.capability.update.remote.AppUpdateService
import com.driezy.medlog.data.repository.UpdateChannel
import com.driezy.medlog.data.repository.UpdatePreferences
import com.driezy.medlog.di.ApplicationScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import java.io.File
import java.time.Clock
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AppUpdateManager @Inject constructor(
    private val checkAppUpdateUseCase: CheckAppUpdateUseCase,
    private val updateService: AppUpdateService,
    private val updatePreferences: UpdatePreferences,
    private val apkDownloader: ApkUpdateDownloader,
    private val mediaCache: WhatsNewMediaCache,
    private val notifier: UpdateDownloadNotifier,
    private val clock: Clock,
    @param:ApplicationScope private val appScope: CoroutineScope,
) {
    private val _updateState = MutableStateFlow<AppUpdateState>(AppUpdateState.Idle)
    val updateState: StateFlow<AppUpdateState> = _updateState.asStateFlow()

    private val _downloadState = MutableStateFlow<AppUpdateDownloadState>(AppUpdateDownloadState.Idle)
    val downloadState: StateFlow<AppUpdateDownloadState> = _downloadState.asStateFlow()

    private val _showUpdateDialog = MutableStateFlow(false)
    val showUpdateDialog: StateFlow<Boolean> = _showUpdateDialog.asStateFlow()

    private val _whatsNewState = MutableStateFlow<WhatsNewState?>(null)
    val whatsNewState: StateFlow<WhatsNewState?> = _whatsNewState.asStateFlow()

    private val _installEvents = Channel<String>(Channel.BUFFERED)
    val installEvents: Flow<String> = _installEvents.receiveAsFlow()

    @Volatile
    private var downloadJob: Job? = null

    suspend fun checkForUpdates(isUserInitiated: Boolean = true): AppUpdateState {
        _updateState.value = AppUpdateState.Checking
        if (!isDownloadBusy()) {
            _downloadState.value = AppUpdateDownloadState.Idle
        }
        val channel = updatePreferences.update.first().updateChannel
        val result = checkAppUpdateUseCase(channel = channel)
        val newState = result.fold(
            onSuccess = { info: AppUpdateInfo ->
                val checkedAt = clock.millis()
                updatePreferences.updateLastUpdateCheckTime(checkedAt)
                if (info.isUpdateAvailable) {
                    if (isUserInitiated) {
                        _showUpdateDialog.value = true
                    }
                    AppUpdateState.UpdateAvailable(info)
                } else {
                    AppUpdateState.UpToDate(info.currentVersion, checkedAt = checkedAt)
                }
            },
            onFailure = { error ->
                val reason = classifyUpdateError(error, isCheck = true)
                AppUpdateState.Error(error.localizedMessage ?: "", reason = reason)
            },
        )
        _updateState.value = newState
        return newState
    }

    suspend fun checkSilentlyIfDue() {
        val prefState = updatePreferences.update.first()
        if (!prefState.autoCheckUpdates) return
        val lastCheck = prefState.lastUpdateCheckTime
        val now = clock.millis()
        if (now - lastCheck < CHECK_INTERVAL_MS) return

        val result = checkAppUpdateUseCase(channel = prefState.updateChannel)
        result.onSuccess { info ->
            updatePreferences.updateLastUpdateCheckTime(now)
            if (info.isUpdateAvailable) {
                _updateState.value = AppUpdateState.UpdateAvailable(info)
                _showUpdateDialog.value = true
            }
        }
    }

    /**
     * Starts an application-scoped APK download so progress survives dialog dismissal
     * and Activity recreation.
     */
    fun startDownload(updateInfo: AppUpdateInfo) {
        if (isDownloadBusy()) return
        val job = appScope.launch {
            runDownload(updateInfo)
        }
        downloadJob = job
        job.invokeOnCompletion {
            if (downloadJob === job) {
                downloadJob = null
            }
        }
    }

    suspend fun downloadUpdate(updateInfo: AppUpdateInfo): Result<File> {
        if (isDownloadBusy()) {
            return Result.failure(IllegalStateException("Update download already in progress."))
        }
        return runDownload(updateInfo)
    }

    private suspend fun runDownload(updateInfo: AppUpdateInfo): Result<File> {
        val version = updateInfo.latestVersion
        _downloadState.value = AppUpdateDownloadState.Downloading(
            downloadedBytes = 0L,
            totalBytes = updateInfo.fileSize,
            bytesPerSecond = 0L,
            etaSeconds = null,
        )
        notifier.showDownloading(
            version = version,
            downloadedBytes = 0L,
            totalBytes = updateInfo.fileSize,
            bytesPerSecond = 0L,
            etaSeconds = null,
            force = true,
        )

        return try {
            val result = apkDownloader.downloadAndVerify(
                updateInfo = updateInfo,
                onProgress = { progress ->
                    _downloadState.value = AppUpdateDownloadState.Downloading(
                        downloadedBytes = progress.downloadedBytes,
                        totalBytes = progress.totalBytes,
                        bytesPerSecond = progress.bytesPerSecond,
                        etaSeconds = progress.etaSeconds,
                    )
                    notifier.showDownloading(
                        version = version,
                        downloadedBytes = progress.downloadedBytes,
                        totalBytes = progress.totalBytes,
                        bytesPerSecond = progress.bytesPerSecond,
                        etaSeconds = progress.etaSeconds,
                    )
                },
                onVerifying = {
                    _downloadState.value = AppUpdateDownloadState.Verifying
                    notifier.showVerifying(version)
                },
            )
            result.fold(
                onSuccess = { file ->
                    runCatching { cacheReleaseNotesForUpgrade(updateInfo) }
                    _downloadState.value = AppUpdateDownloadState.ReadyToInstall(file.absolutePath)
                    notifier.showReadyToInstall(version, file)
                    _installEvents.trySend(file.absolutePath)
                },
                onFailure = { error ->
                    val reason = classifyUpdateError(error)
                    _downloadState.value = AppUpdateDownloadState.Failed(
                        reason = reason,
                        message = error.localizedMessage ?: "",
                    )
                    notifier.showFailed(version, reason)
                },
            )
            result
        } catch (ce: CancellationException) {
            _downloadState.value = AppUpdateDownloadState.Idle
            notifier.cancel()
            throw ce
        }
    }

    fun cancelDownload() {
        val activeJob = downloadJob
        downloadJob = null
        activeJob?.cancel()
        if (_downloadState.value is AppUpdateDownloadState.Downloading ||
            _downloadState.value is AppUpdateDownloadState.Verifying
        ) {
            _downloadState.value = AppUpdateDownloadState.Idle
        }
        notifier.cancel()
    }

    fun canRequestPackageInstalls(): Boolean = apkDownloader.canRequestPackageInstalls()

    fun createUnknownSourcesSettingsIntent(): Intent = apkDownloader.createUnknownSourcesSettingsIntent()

    suspend fun loadWhatsNewVisualMedia(
        url: String,
        expectedSha256: String?,
        maxBytes: Long,
        allowNetwork: Boolean,
        allowAnimation: Boolean,
    ): DecodedVisualMedia? = mediaCache.loadMedia(
        url = url,
        expectedSha256 = expectedSha256,
        maxBytes = maxBytes,
        allowNetwork = allowNetwork,
        allowAnimation = allowAnimation,
    )

    suspend fun loadWhatsNewVisualBitmap(
        url: String,
        expectedSha256: String?,
        maxBytes: Long,
        allowNetwork: Boolean,
    ): Bitmap? = mediaCache.loadBitmap(
        url = url,
        expectedSha256 = expectedSha256,
        maxBytes = maxBytes,
        allowNetwork = allowNetwork,
    )

    fun createInstallIntent(apkFile: File): Intent = apkDownloader.createInstallIntent(apkFile)

    fun resetUpdateState() {
        cancelDownload()
        _updateState.value = AppUpdateState.Idle
        _downloadState.value = AppUpdateDownloadState.Idle
        _showUpdateDialog.value = false
    }

    fun openUpdateDialog() {
        if (_updateState.value is AppUpdateState.UpdateAvailable) {
            _showUpdateDialog.value = true
        }
    }

    fun dismissUpdateDialog() {
        _showUpdateDialog.value = false
        if (!isDownloadBusy() && _downloadState.value !is AppUpdateDownloadState.ReadyToInstall) {
            _downloadState.value = AppUpdateDownloadState.Idle
        }
    }

    /**
     * Checks if the app was upgraded since the last recorded version and prepares the
     * post-update cross-version What's New carousel.
     *
     * Single patch bumps stay quiet (accessible via Settings -> What's New), while minor/major
     * and multi-version jumps present the carousel automatically.
     */
    suspend fun evaluatePostUpdateWhatsNew(
        hasSeenWelcome: Boolean,
        currentVersion: String = BuildConfig.VERSION_NAME,
    ) {
        val prefState = updatePreferences.update.first()
        val normalizedCurrent = normalizeVersionTag(currentVersion)
        if (normalizedCurrent.isEmpty()) return

        if (prefState.lastSeenAppVersion.isBlank()) {
            updatePreferences.updateLastSeenAppVersion(normalizedCurrent)
            return
        }
        val fromVersion = normalizeVersionTag(prefState.lastSeenAppVersion)
        if (!shouldShowWhatsNew(fromVersion, normalizedCurrent, hasSeenWelcome)) {
            if (fromVersion != normalizedCurrent) {
                updatePreferences.updateLastSeenAppVersion(normalizedCurrent)
            }
            return
        }

        val pendingMatches = normalizeVersionTag(prefState.pendingReleaseNotesVersion)
            .equals(normalizedCurrent, ignoreCase = true)
        val cachedNotes = if (pendingMatches) {
            decodeCachedReleaseNotes(
                raw = prefState.pendingReleaseNotesBody,
                fallbackVersion = normalizedCurrent,
                fallbackUrl = prefState.pendingReleaseNotesUrl,
            )
        } else {
            emptyList()
        }
        val compareUrl = buildCompareUrl(fromVersion, normalizedCurrent)
        val releaseUrl = prefState.pendingReleaseNotesUrl
            .takeIf { pendingMatches && it.isNotBlank() }
            ?: "https://github.com/Tinnci/anshin/releases/tag/v$normalizedCurrent"

        val releaseCount = cachedNotes.size.coerceAtLeast(1)
        if (isPatchOnlyUpgrade(fromVersion, normalizedCurrent, releaseCount)) {
            updatePreferences.updateLastSeenAppVersion(normalizedCurrent)
            return
        }

        val initialCards = aggregateCrossVersionNotes(cachedNotes)
        _whatsNewState.value = WhatsNewState(
            version = normalizedCurrent,
            cards = initialCards,
            releaseUrl = releaseUrl,
            fromVersion = fromVersion,
            releaseCount = releaseCount,
            compareUrl = compareUrl,
        )

        // When upgraded externally (no cached cross-version notes), fetch the exact (from, current] range.
        if (initialCards.isEmpty()) {
            fetchAndApplyRangeNotes(
                fromVersion = fromVersion,
                toVersion = normalizedCurrent,
                channel = prefState.updateChannel,
                fallbackReleaseUrl = releaseUrl,
                compareUrl = compareUrl,
            )
        }
    }

    /** Manually opens the What's New carousel from Settings for the current version. */
    fun openWhatsNewManual(currentVersion: String = BuildConfig.VERSION_NAME) {
        val normalizedCurrent = normalizeVersionTag(currentVersion)
        if (normalizedCurrent.isEmpty()) return
        appScope.launch {
            val prefState = updatePreferences.update.first()
            val cachedMatches = normalizeVersionTag(prefState.pendingReleaseNotesVersion)
                .equals(normalizedCurrent, ignoreCase = true)
            val cachedNotes = if (cachedMatches) {
                decodeCachedReleaseNotes(
                    raw = prefState.pendingReleaseNotesBody,
                    fallbackVersion = normalizedCurrent,
                    fallbackUrl = prefState.pendingReleaseNotesUrl,
                )
            } else {
                emptyList()
            }
            val fallbackUrl = "https://github.com/Tinnci/anshin/releases/tag/v$normalizedCurrent"
            _whatsNewState.value = WhatsNewState(
                version = normalizedCurrent,
                cards = aggregateCrossVersionNotes(cachedNotes),
                releaseUrl = cachedNotes.firstOrNull()?.releaseUrl?.ifBlank { fallbackUrl } ?: fallbackUrl,
                releaseCount = cachedNotes.size.coerceAtLeast(1),
            )
            if (cachedNotes.isEmpty()) {
                fetchAndApplyRangeNotes(
                    fromVersion = null,
                    toVersion = normalizedCurrent,
                    channel = prefState.updateChannel,
                    fallbackReleaseUrl = fallbackUrl,
                    compareUrl = null,
                    limit = MANUAL_RECENT_RELEASE_LIMIT,
                )
            }
        }
    }

    private suspend fun cacheReleaseNotesForUpgrade(updateInfo: AppUpdateInfo) {
        val prefState = updatePreferences.update.first()
        val fromVersion = prefState.lastSeenAppVersion.takeIf { it.isNotBlank() }
        val latestHighlights = updateInfo.manifestUrl?.takeIf { it.isNotBlank() }?.let { url ->
            updateService.fetchManifestHighlights(url).getOrDefault(emptyList())
        }.orEmpty()
        val rangeReleases = updateService.fetchReleasesInRange(
            fromVersionExclusive = fromVersion,
            toVersionInclusive = updateInfo.latestVersion,
            channel = updateInfo.channel,
        ).getOrNull()?.releases.orEmpty()

        val notesToCache = if (rangeReleases.isNotEmpty()) {
            rangeReleases.map { release ->
                val ver = normalizeVersionTag(release.tagName)
                val isTarget = ver.equals(normalizeVersionTag(updateInfo.latestVersion), ignoreCase = true)
                CachedReleaseNote(
                    version = ver,
                    notes = release.body.orEmpty(),
                    releaseUrl = release.htmlUrl,
                    highlights = if (isTarget) latestHighlights else emptyList(),
                )
            }
        } else {
            listOf(
                CachedReleaseNote(
                    version = normalizeVersionTag(updateInfo.latestVersion),
                    notes = updateInfo.releaseNotes,
                    releaseUrl = updateInfo.releaseUrl,
                    highlights = latestHighlights,
                ),
            )
        }
        updatePreferences.savePendingReleaseNotes(
            version = updateInfo.latestVersion,
            body = encodeCachedReleaseNotes(notesToCache),
            url = updateInfo.releaseUrl,
        )
    }

    private fun fetchAndApplyRangeNotes(
        fromVersion: String?,
        toVersion: String,
        channel: UpdateChannel,
        fallbackReleaseUrl: String,
        compareUrl: String?,
        limit: Int = AppUpdateService.DEFAULT_RANGE_PER_PAGE,
    ) {
        appScope.launch {
            val rangeResult = updateService.fetchReleasesInRange(
                fromVersionExclusive = fromVersion,
                toVersionInclusive = toVersion,
                channel = channel,
                perPage = limit,
            ).getOrNull() ?: return@launch
            val fetched = rangeResult.releases.take(limit)
            if (fetched.isEmpty()) return@launch
            val cachedNotes = fetched.map { release ->
                val manifestUrl = release.assets.firstOrNull {
                    it.name.equals("update-android.json", ignoreCase = true)
                }?.browserDownloadUrl
                val highlights = manifestUrl?.let { url ->
                    updateService.fetchManifestHighlights(url).getOrDefault(emptyList())
                }.orEmpty()
                CachedReleaseNote(
                    version = normalizeVersionTag(release.tagName),
                    notes = release.body.orEmpty(),
                    releaseUrl = release.htmlUrl,
                    highlights = highlights,
                )
            }
            val cards = aggregateCrossVersionNotes(cachedNotes)
            if (cards.isNotEmpty() && _whatsNewState.value?.version == toVersion) {
                val oldestFetched = cachedNotes.lastOrNull()?.version
                val resolvedFrom = fromVersion ?: oldestFetched?.takeIf { it != toVersion }
                val resolvedCompare = compareUrl ?: buildCompareUrl(resolvedFrom, toVersion)
                _whatsNewState.value = WhatsNewState(
                    version = toVersion,
                    cards = cards,
                    releaseUrl = cachedNotes.firstOrNull()?.releaseUrl?.ifBlank { fallbackReleaseUrl }
                        ?: fallbackReleaseUrl,
                    fromVersion = resolvedFrom,
                    releaseCount = cachedNotes.size,
                    isTruncated = rangeResult.truncated,
                    compareUrl = resolvedCompare,
                )
            }
        }
    }

    suspend fun dismissWhatsNew(currentVersion: String = BuildConfig.VERSION_NAME) {
        _whatsNewState.value = null
        val normalizedCurrent = normalizeVersionTag(currentVersion)
        if (normalizedCurrent.isNotEmpty()) {
            updatePreferences.updateLastSeenAppVersion(normalizedCurrent)
        }
        updatePreferences.clearPendingReleaseNotes()
    }

    private fun isDownloadBusy(): Boolean = _downloadState.value is AppUpdateDownloadState.Downloading ||
        _downloadState.value is AppUpdateDownloadState.Verifying

    companion object {
        private const val CHECK_INTERVAL_MS = 24 * 60 * 60 * 1000L
        private const val MANUAL_RECENT_RELEASE_LIMIT = 5
    }
}

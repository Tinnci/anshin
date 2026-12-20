package com.driezy.medlog.capability.update.application

import com.driezy.medlog.capability.update.model.DownloadProgressTracker
import com.driezy.medlog.capability.update.remote.GitHubMirrorFailoverClient
import com.driezy.medlog.capability.update.remote.LowSpeedException
import com.driezy.medlog.capability.update.remote.ProbedMirrorRoute
import com.driezy.medlog.capability.update.remote.RequestCancellationHandle
import com.driezy.medlog.capability.update.remote.RouteKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.ArrayDeque
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/** Detects sustained low throughput so downloads can fail over to a faster mirror. */
internal class LowSpeedGuard(
    private val nowMs: () -> Long,
    private val windowMs: Long = DEFAULT_LOW_SPEED_WINDOW_MS,
    private val minBytesPerSecond: Long = DEFAULT_LOW_SPEED_THRESHOLD_BPS,
) {
    private var windowStartMs: Long = nowMs()
    private var bytesInWindow: Long = 0L

    fun recordBytes(deltaBytes: Long): Long? {
        bytesInWindow += deltaBytes.coerceAtLeast(0L)
        val elapsedMs = nowMs() - windowStartMs
        if (elapsedMs < windowMs) return null
        val measuredBps = (bytesInWindow * 1000L / elapsedMs.coerceAtLeast(1L)).coerceAtLeast(0L)
        windowStartMs = nowMs()
        bytesInWindow = 0L
        return measuredBps.takeIf { it < minBytesPerSecond }
    }

    companion object {
        const val DEFAULT_LOW_SPEED_WINDOW_MS = 8_000L
        const val DEFAULT_LOW_SPEED_THRESHOLD_BPS = 20 * 1024L
    }
}

internal data class MultipartDownloadConfig(
    val thresholdBytes: Long = DEFAULT_MULTIPART_THRESHOLD_BYTES,
    val chunkSizeBytes: Long = DEFAULT_CHUNK_SIZE_BYTES,
    val maxParallelMirrors: Int = DEFAULT_MAX_PARALLEL_MIRRORS,
    val maxTotalLanes: Int = DEFAULT_MAX_TOTAL_LANES,
    val maxLanesPerMirror: Int = DEFAULT_MAX_LANES_PER_MIRROR,
    val maxChunkRetries: Int = DEFAULT_MAX_CHUNK_RETRIES,
    val lowSpeedWindowMs: Long = LowSpeedGuard.DEFAULT_LOW_SPEED_WINDOW_MS,
    val lowSpeedThresholdBps: Long = LowSpeedGuard.DEFAULT_LOW_SPEED_THRESHOLD_BPS,
) {
    companion object {
        const val DEFAULT_MULTIPART_THRESHOLD_BYTES = 2 * 1024 * 1024L
        const val DEFAULT_CHUNK_SIZE_BYTES = 2 * 1024 * 1024L
        const val DEFAULT_MAX_PARALLEL_MIRRORS = 4
        const val DEFAULT_MAX_TOTAL_LANES = 6
        const val DEFAULT_MAX_LANES_PER_MIRROR = 3
        const val DEFAULT_MAX_CHUNK_RETRIES = 4
        const val IO_BUFFER_SIZE = 64 * 1024
    }
}

/**
 * Striped concurrent APK downloader using lock-free [FileChannel.write] positional writes,
 * persistent chunk completion tracking, low-speed cutoff, and work-stealing across mirrors.
 */
internal class MultipartApkDownloader(
    private val mirrorFailoverClient: GitHubMirrorFailoverClient,
    private val config: MultipartDownloadConfig = MultipartDownloadConfig(),
    private val nowMs: () -> Long,
) {
    data class RequestSpec(
        val downloadUrl: String,
        val tempFile: File,
        val stateFile: File,
        val totalBytes: Long,
        val expectedEtag: String?,
        val userAgent: String,
        val routes: List<ProbedMirrorRoute>,
    )

    suspend fun download(
        spec: RequestSpec,
        tracker: DownloadProgressTracker,
        cancellation: RequestCancellationHandle,
        onProgress: (DownloadProgressUpdate) -> Unit,
    ): Boolean {
        val eligibleRoutes = selectCompatibleRangeRoutes(spec.routes, spec.totalBytes, spec.expectedEtag)
        if (eligibleRoutes.isEmpty() || spec.totalBytes < config.thresholdBytes) return false

        val totalChunks = computeChunkList(spec.totalBytes, config.chunkSizeBytes)
        val persistedDone = loadCompletedChunks(spec.stateFile, spec.totalBytes, spec.expectedEtag)
            .filterTo(LinkedHashSet()) { it in totalChunks.indices }
        val queueLock = java.lang.Object()
        val pendingQueue = ArrayDeque<ChunkTask>()
        var initialDoneBytes = 0L
        for (chunk in totalChunks) {
            if (chunk.index in persistedDone) {
                initialDoneBytes += chunk.length
            } else {
                pendingQueue.addLast(chunk)
            }
        }
        if (pendingQueue.isEmpty()) return true

        val downloadedCounter = AtomicLong(initialDoneBytes)
        val lastReportTimeMs = AtomicLong(nowMs())
        val firstFailure = AtomicReference<Throwable?>(null)
        val stopWorkers = AtomicBoolean(false)
        val progressLock = Any()

        RandomAccessFile(spec.tempFile, "rw").use { raf ->
            raf.setLength(spec.totalBytes)
            val channel = raf.channel
            tracker.reset(initialDoneBytes)
            emitAggregatedProgress(initialDoneBytes, spec.totalBytes, tracker, progressLock, onProgress)

            val workerRoutes = buildWorkerLanes(eligibleRoutes, config)
            val activeWorkers = AtomicInteger(workerRoutes.size)
            val inFlightTasks = AtomicInteger(0)
            coroutineScope {
                val context = WorkerContext(
                    spec = spec,
                    channel = channel,
                    queueLock = queueLock,
                    pendingQueue = pendingQueue,
                    doneChunks = persistedDone,
                    downloadedCounter = downloadedCounter,
                    lastReportTimeMs = lastReportTimeMs,
                    progressLock = progressLock,
                    tracker = tracker,
                    cancellation = cancellation,
                    stopWorkers = stopWorkers,
                    firstFailure = firstFailure,
                    activeWorkers = activeWorkers,
                    inFlightTasks = inFlightTasks,
                    onProgress = onProgress,
                    hasOtherHealthyRoutes = { currentMirror ->
                        activeWorkers.get() > 1 &&
                            mirrorFailoverClient.hasHealthyAlternative(currentMirror, RouteKind.DOWNLOAD)
                    },
                )
                val jobs = workerRoutes.map { route ->
                    async(Dispatchers.IO) {
                        runWorker(route.mirrorBase, context)
                    }
                }
                jobs.awaitAll()
            }
            channel.force(true)
        }

        cancellation.throwIfCancelled()
        val remaining = synchronized(queueLock) { pendingQueue.isNotEmpty() }
        if (remaining) {
            throw (firstFailure.get() as? IOException)
                ?: IOException("Multipart APK download failed before all chunks completed.", firstFailure.get())
        }
        spec.stateFile.delete()
        val finalBytes = downloadedCounter.get().coerceAtLeast(spec.totalBytes)
        emitAggregatedProgress(finalBytes, spec.totalBytes, tracker, progressLock, onProgress)
        return true
    }

    private fun runWorker(mirrorBase: String?, ctx: WorkerContext) {
        var consecutiveErrors = 0
        var retiredEarly = false
        try {
            while (!ctx.stopWorkers.get() && !ctx.cancellation.isCancelled && !retiredEarly) {
                val task = awaitNextTask(ctx) ?: return
                val attempt = runCatching { fetchChunk(mirrorBase, task, ctx) }
                val error = attempt.exceptionOrNull()
                if (error is CancellationException) {
                    requeueTaskAfterCancel(task, ctx)
                    throw error
                }
                if (error == null) {
                    consecutiveErrors = 0
                    completeTask(task.index, ctx)
                } else {
                    handleWorkerFailure(task, error, ctx)
                    consecutiveErrors++
                    if (error is LowSpeedException || consecutiveErrors >= 2) {
                        retiredEarly = tryRetireWorker(ctx)
                    }
                }
            }
        } finally {
            if (!retiredEarly) {
                val remainingWorkers = synchronized(ctx.queueLock) {
                    ctx.activeWorkers.decrementAndGet().also { remaining ->
                        if (remaining == 0 && ctx.pendingQueue.isNotEmpty()) {
                            ctx.stopWorkers.set(true)
                        }
                        ctx.queueLock.notifyAll()
                    }
                }
                if (remainingWorkers < 0) ctx.activeWorkers.set(0)
            }
        }
    }

    private fun tryRetireWorker(ctx: WorkerContext): Boolean = synchronized(ctx.queueLock) {
        if (ctx.activeWorkers.get() > 1) {
            ctx.activeWorkers.decrementAndGet()
            ctx.queueLock.notifyAll()
            true
        } else {
            false
        }
    }

    private fun awaitNextTask(ctx: WorkerContext): ChunkTask? = synchronized(ctx.queueLock) {
        while (!ctx.stopWorkers.get() && !ctx.cancellation.isCancelled && ctx.pendingQueue.isEmpty()) {
            if (ctx.inFlightTasks.get() == 0) return null
            runCatching { ctx.queueLock.wait(QUEUE_WAIT_TIMEOUT_MS) }
        }
        if (ctx.stopWorkers.get() || ctx.cancellation.isCancelled) {
            null
        } else {
            ctx.pendingQueue.pollFirst()?.also { ctx.inFlightTasks.incrementAndGet() }
        }
    }

    private fun requeueTaskAfterCancel(task: ChunkTask, ctx: WorkerContext) {
        synchronized(ctx.queueLock) {
            ctx.pendingQueue.addFirst(task)
            ctx.inFlightTasks.decrementAndGet()
            ctx.queueLock.notifyAll()
        }
    }

    private fun completeTask(index: Int, ctx: WorkerContext) {
        synchronized(ctx.queueLock) {
            ctx.doneChunks.add(index)
            ctx.inFlightTasks.decrementAndGet()
            saveCompletedChunks(ctx.spec.stateFile, ctx.spec.totalBytes, ctx.spec.expectedEtag, ctx.doneChunks)
            ctx.queueLock.notifyAll()
        }
    }

    private fun handleWorkerFailure(task: ChunkTask, error: Throwable, ctx: WorkerContext) {
        val shouldRetry = task.attempts + 1 < config.maxChunkRetries
        synchronized(ctx.queueLock) {
            if (shouldRetry) {
                ctx.pendingQueue.addLast(task.copy(attempts = task.attempts + 1))
            } else {
                ctx.firstFailure.compareAndSet(null, error)
                ctx.stopWorkers.set(true)
                ctx.pendingQueue.addFirst(task)
            }
            ctx.inFlightTasks.decrementAndGet()
            ctx.queueLock.notifyAll()
        }
    }

    private fun fetchChunk(mirrorBase: String?, task: ChunkTask, ctx: WorkerContext) {
        val startOffset = task.start + task.written
        if (startOffset > task.end) return
        val headers = buildMap {
            put("Range", "bytes=$startOffset-${task.end}")
            ctx.spec.expectedEtag?.let { put("If-Range", it) }
        }
        val requestStartMs = nowMs()
        var chunkBytesRead = 0L
        mirrorFailoverClient.executeOnMirror(
            targetUrl = ctx.spec.downloadUrl,
            mirrorBase = mirrorBase,
            userAgent = ctx.spec.userAgent,
            extraHeaders = headers,
            readTimeoutSeconds = GitHubMirrorFailoverClient.DOWNLOAD_READ_TIMEOUT_SECONDS,
            routeKind = RouteKind.DOWNLOAD,
            cancellation = ctx.cancellation,
        ) { response, _ ->
            validateChunkResponse(response, startOffset, ctx.spec.totalBytes, ctx.spec.expectedEtag)
            val guard = LowSpeedGuard(nowMs, config.lowSpeedWindowMs, config.lowSpeedThresholdBps)
            val buffer = ByteArray(MultipartDownloadConfig.IO_BUFFER_SIZE)
            var writePos = startOffset
            response.body.byteStream().use { input ->
                while (writePos <= task.end && !ctx.stopWorkers.get()) {
                    ctx.cancellation.throwIfCancelled()
                    val toRead = minOf(buffer.size.toLong(), task.end - writePos + 1L).toInt()
                    val read = input.read(buffer, 0, toRead)
                    if (read == -1) break
                    writeFully(ctx.channel, buffer, read, writePos)
                    writePos += read
                    task.written += read
                    chunkBytesRead += read
                    val totalDownloaded = ctx.downloadedCounter.addAndGet(read.toLong())
                    maybeEmitProgress(totalDownloaded, ctx)
                    val slowBps = guard.recordBytes(read.toLong())
                    if (slowBps != null && ctx.hasOtherHealthyRoutes(mirrorBase)) {
                        throw LowSpeedException(
                            slowBps,
                            "Chunk mirror fell below low-speed threshold ($slowBps B/s)",
                        )
                    }
                }
            }
            if (task.start + task.written <= task.end) {
                throw IOException("Incomplete chunk received for index ${task.index}")
            }
            val elapsedMs = (nowMs() - requestStartMs).coerceAtLeast(1L)
            mirrorFailoverClient.updateDownloadThroughput(
                mirrorBase = mirrorBase,
                bytesPerSecond = (chunkBytesRead * 1000L / elapsedMs).coerceAtLeast(1L),
            )
        }
    }

    private fun validateChunkResponse(
        response: okhttp3.Response,
        expectedStart: Long,
        totalBytes: Long,
        etag: String?,
    ) {
        val contentRange = response.header("Content-Range")
        val parsed = contentRange?.let(::parseContentRange)
        val respEtag = response.header("ETag")?.takeIf { it.isNotBlank() }
        val etagMismatch = etag != null && respEtag != null && etag != respEtag
        val valid = response.code == HTTP_PARTIAL_CONTENT &&
            parsed != null &&
            parsed.start == expectedStart &&
            (parsed.totalBytes == null || parsed.totalBytes == totalBytes) &&
            !etagMismatch
        if (!valid) {
            throw IOException("Invalid chunk Range response: code=${response.code}, range=$contentRange")
        }
    }

    private fun writeFully(channel: FileChannel, buffer: ByteArray, length: Int, position: Long) {
        val byteBuffer = ByteBuffer.wrap(buffer, 0, length)
        var offset = position
        while (byteBuffer.hasRemaining()) {
            val written = channel.write(byteBuffer, offset)
            offset += written
        }
    }

    private fun maybeEmitProgress(totalDownloaded: Long, ctx: WorkerContext) {
        val now = nowMs()
        val prev = ctx.lastReportTimeMs.get()
        val isComplete = totalDownloaded >= ctx.spec.totalBytes
        if (!isComplete && now - prev < PROGRESS_INTERVAL_MS) return
        if (isComplete || ctx.lastReportTimeMs.compareAndSet(prev, now)) {
            emitAggregatedProgress(totalDownloaded, ctx.spec.totalBytes, ctx.tracker, ctx.progressLock, ctx.onProgress)
        }
    }

    private fun emitAggregatedProgress(
        downloaded: Long,
        total: Long,
        tracker: DownloadProgressTracker,
        lock: Any,
        onProgress: (DownloadProgressUpdate) -> Unit,
    ) {
        val boundedDownloaded = if (total > 0L) downloaded.coerceIn(0L, total) else downloaded.coerceAtLeast(0L)
        synchronized(lock) {
            val snapshot = tracker.update(boundedDownloaded, total)
            onProgress(
                DownloadProgressUpdate(
                    downloadedBytes = boundedDownloaded,
                    totalBytes = total,
                    bytesPerSecond = snapshot.bytesPerSecond,
                    etaSeconds = snapshot.etaSeconds,
                ),
            )
        }
    }

    private fun selectCompatibleRangeRoutes(
        routes: List<ProbedMirrorRoute>,
        totalBytes: Long,
        expectedEtag: String?,
    ): List<ProbedMirrorRoute> = routes.filter { route ->
        val sizeOk = route.totalBytes == null || route.totalBytes == totalBytes
        val etagOk = expectedEtag == null || route.etag == null || route.etag == expectedEtag
        route.supportsRange && sizeOk && etagOk
    }

    private fun computeChunkList(totalBytes: Long, chunkSize: Long): List<ChunkTask> {
        val safeChunk = chunkSize.coerceAtLeast(1L)
        val result = mutableListOf<ChunkTask>()
        var start = 0L
        var index = 0
        while (start < totalBytes) {
            val end = minOf(totalBytes - 1L, start + safeChunk - 1L)
            result.add(ChunkTask(index = index, start = start, end = end))
            start = end + 1L
            index++
        }
        return result
    }

    private fun loadCompletedChunks(stateFile: File, totalBytes: Long, expectedEtag: String?): Set<Int> {
        if (!stateFile.isFile) return emptySet()
        return runCatching {
            val lines = stateFile.readLines().associate { line ->
                line.substringBefore('=') to line.substringAfter('=', missingDelimiterValue = "")
            }
            val storedSize = lines["totalBytes"]?.toLongOrNull()
            val storedEtag = lines["etag"].orEmpty()
            val sizeMatch = storedSize == totalBytes
            val etagMatch = expectedEtag.isNullOrEmpty() || storedEtag == expectedEtag
            if (!sizeMatch || !etagMatch) {
                stateFile.delete()
                return emptySet()
            }
            lines["done"].orEmpty()
                .split(',')
                .mapNotNull { it.trim().toIntOrNull() }
                .toSet()
        }.getOrDefault(emptySet())
    }

    private fun saveCompletedChunks(stateFile: File, totalBytes: Long, expectedEtag: String?, done: Set<Int>) {
        runCatching {
            val content = buildString {
                append("totalBytes=").append(totalBytes).append('\n')
                append("etag=").append(expectedEtag.orEmpty()).append('\n')
                append("done=").append(done.sorted().joinToString(","))
            }
            stateFile.writeText(content)
        }
    }

    private data class ChunkTask(
        val index: Int,
        val start: Long,
        val end: Long,
        @Volatile var written: Long = 0L,
        val attempts: Int = 0,
    ) {
        val length: Long get() = end - start + 1L
    }

    private data class WorkerContext(
        val spec: RequestSpec,
        val channel: FileChannel,
        val queueLock: java.lang.Object,
        val pendingQueue: ArrayDeque<ChunkTask>,
        val doneChunks: MutableSet<Int>,
        val downloadedCounter: AtomicLong,
        val lastReportTimeMs: AtomicLong,
        val progressLock: Any,
        val tracker: DownloadProgressTracker,
        val cancellation: RequestCancellationHandle,
        val stopWorkers: AtomicBoolean,
        val firstFailure: AtomicReference<Throwable?>,
        val activeWorkers: AtomicInteger,
        val inFlightTasks: AtomicInteger,
        val onProgress: (DownloadProgressUpdate) -> Unit,
        val hasOtherHealthyRoutes: (String?) -> Boolean,
    )

    companion object {
        private const val HTTP_PARTIAL_CONTENT = 206
        private const val PROGRESS_INTERVAL_MS = 200L
        private const val QUEUE_WAIT_TIMEOUT_MS = 100L

        /**
         * Distributes concurrent Range lanes round-robin across up to [MultipartDownloadConfig.maxParallelMirrors]
         * healthy routes so per-connection-throttled mirrors multiply throughput even when only 1 route works.
         */
        internal fun buildWorkerLanes(
            eligibleRoutes: List<ProbedMirrorRoute>,
            config: MultipartDownloadConfig,
        ): List<ProbedMirrorRoute> {
            val selectedMirrors = eligibleRoutes.take(config.maxParallelMirrors.coerceAtLeast(1))
            if (selectedMirrors.isEmpty()) return emptyList()
            val maxPerMirror = config.maxLanesPerMirror.coerceAtLeast(1)
            val maxTotal = config.maxTotalLanes.coerceAtLeast(1)
            return buildList {
                for (round in 0 until maxPerMirror) {
                    for (route in selectedMirrors) {
                        if (size >= maxTotal) return@buildList
                        add(route)
                    }
                }
            }
        }
    }
}

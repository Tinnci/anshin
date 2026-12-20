package com.driezy.medlog.capability.update.remote

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

enum class RouteKind {
    API,
    DOWNLOAD,
}

@Serializable
data class MirrorRouteStats(
    val routeKey: String,
    val ewmaTtfbMs: Double = 0.0,
    val ewmaBytesPerSecond: Double = 0.0,
    val consecutiveFailures: Int = 0,
    val cooldownUntilMs: Long = 0L,
    val lastSuccessMs: Long = 0L,
    val totalSuccesses: Int = 0,
)

@Serializable
data class PersistedMirrorState(
    val apiStats: List<MirrorRouteStats> = emptyList(),
    val downloadStats: List<MirrorRouteStats> = emptyList(),
    val discoveredMirrors: List<String> = emptyList(),
    val lastDiscoveryAttemptMs: Long = 0L,
)

interface MirrorHealthStore {
    fun load(): PersistedMirrorState
    fun save(state: PersistedMirrorState)
}

@Singleton
class SharedPreferencesMirrorHealthStore @Inject constructor(@param:ApplicationContext private val context: Context) :
    MirrorHealthStore {

    private val prefs by lazy {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
    }

    override fun load(): PersistedMirrorState {
        val raw = prefs.getString(KEY_STATE, null) ?: return PersistedMirrorState()
        return runCatching { json.decodeFromString<PersistedMirrorState>(raw) }
            .getOrDefault(PersistedMirrorState())
    }

    override fun save(state: PersistedMirrorState) {
        runCatching {
            prefs.edit().putString(KEY_STATE, json.encodeToString(state)).apply()
        }
    }

    private companion object {
        const val PREFS_NAME = "app_update_mirror_health"
        const val KEY_STATE = "state_v1"
    }
}

class InMemoryMirrorHealthStore : MirrorHealthStore {
    @Volatile
    private var snapshot = PersistedMirrorState()

    override fun load(): PersistedMirrorState = snapshot

    override fun save(state: PersistedMirrorState) {
        snapshot = state
    }
}

/**
 * Tracks per-route RTT, throughput (EWMA), failure streaks, and cooldown windows separately for
 * [RouteKind.API] and [RouteKind.DOWNLOAD] so small JSON checks never distort APK mirror selection.
 */
class MirrorHealthTracker(
    private val store: MirrorHealthStore = InMemoryMirrorHealthStore(),
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    private val lock = Any()
    private val apiStats = LinkedHashMap<String, MirrorRouteStats>()
    private val downloadStats = LinkedHashMap<String, MirrorRouteStats>()
    private var discoveredMirrors: List<String> = emptyList()
    private var lastDiscoveryAttemptMs: Long = 0L

    init {
        val persisted = store.load()
        persisted.apiStats.forEach { apiStats[it.routeKey] = it }
        persisted.downloadStats.forEach { downloadStats[it.routeKey] = it }
        discoveredMirrors = persisted.discoveredMirrors
        lastDiscoveryAttemptMs = persisted.lastDiscoveryAttemptMs
    }

    fun getDiscoveredMirrors(): List<String> = synchronized(lock) { discoveredMirrors }

    fun getLastDiscoveryAttemptMs(): Long = synchronized(lock) { lastDiscoveryAttemptMs }

    fun recordDiscoveryAttempt(mirrors: List<String>, timestampMs: Long = nowMs()) {
        synchronized(lock) {
            lastDiscoveryAttemptMs = timestampMs
            if (mirrors.isNotEmpty()) {
                discoveredMirrors = mirrors.distinct()
            }
            persistLocked()
        }
    }

    fun recordSuccess(mirrorBase: String?, kind: RouteKind, ttfbMs: Long, bytesPerSecond: Long = 0L) {
        val key = routeKey(mirrorBase)
        val now = nowMs()
        synchronized(lock) {
            val map = statsMap(kind)
            val prev = map[key]
            val safeTtfb = ttfbMs.coerceAtLeast(1L).toDouble()
            val safeSpeed = bytesPerSecond.coerceAtLeast(0L).toDouble()
            val nextTtfb = if (prev != null && prev.ewmaTtfbMs > 0.0 && !isStale(prev, now)) {
                EWMA_ALPHA * safeTtfb + (1.0 - EWMA_ALPHA) * prev.ewmaTtfbMs
            } else {
                safeTtfb
            }
            val nextSpeed = when {
                safeSpeed <= 0.0 -> if (prev != null && !isStale(prev, now)) prev.ewmaBytesPerSecond else 0.0
                prev != null && prev.ewmaBytesPerSecond > 0.0 && !isStale(prev, now) ->
                    EWMA_ALPHA * safeSpeed + (1.0 - EWMA_ALPHA) * prev.ewmaBytesPerSecond
                else -> safeSpeed
            }
            map[key] = MirrorRouteStats(
                routeKey = key,
                ewmaTtfbMs = nextTtfb,
                ewmaBytesPerSecond = nextSpeed,
                consecutiveFailures = 0,
                cooldownUntilMs = 0L,
                lastSuccessMs = now,
                totalSuccesses = (prev?.totalSuccesses ?: 0) + 1,
            )
            persistLocked()
        }
    }

    /** Updates only EWMA throughput without touching TTFB or double-counting successes. */
    fun updateThroughput(mirrorBase: String?, kind: RouteKind, bytesPerSecond: Long) {
        if (bytesPerSecond <= 0L) return
        val key = routeKey(mirrorBase)
        val now = nowMs()
        synchronized(lock) {
            val map = statsMap(kind)
            val prev = map[key] ?: MirrorRouteStats(routeKey = key)
            val safeSpeed = bytesPerSecond.toDouble()
            val nextSpeed = if (prev.ewmaBytesPerSecond > 0.0 && !isStale(prev, now)) {
                EWMA_ALPHA * safeSpeed + (1.0 - EWMA_ALPHA) * prev.ewmaBytesPerSecond
            } else {
                safeSpeed
            }
            map[key] = prev.copy(
                ewmaBytesPerSecond = nextSpeed,
                lastSuccessMs = now,
            )
            persistLocked()
        }
    }

    fun recordFailure(mirrorBase: String?, kind: RouteKind) {
        val key = routeKey(mirrorBase)
        val now = nowMs()
        synchronized(lock) {
            val map = statsMap(kind)
            val prev = map[key] ?: MirrorRouteStats(routeKey = key)
            val streak = prev.consecutiveFailures + 1
            val cooldownMs = backoffMillisForStreak(streak)
            map[key] = prev.copy(
                consecutiveFailures = streak,
                cooldownUntilMs = now + cooldownMs,
            )
            persistLocked()
        }
    }

    fun recordSlowSpeed(mirrorBase: String?, kind: RouteKind, measuredBytesPerSecond: Long) {
        val key = routeKey(mirrorBase)
        val now = nowMs()
        synchronized(lock) {
            val map = statsMap(kind)
            val prev = map[key] ?: MirrorRouteStats(routeKey = key)
            val updatedSpeed = if (measuredBytesPerSecond > 0L) {
                measuredBytesPerSecond.toDouble()
            } else {
                prev.ewmaBytesPerSecond * 0.5
            }
            map[key] = prev.copy(
                ewmaBytesPerSecond = updatedSpeed,
                cooldownUntilMs = maxOf(prev.cooldownUntilMs, now + SLOW_COOLDOWN_MS),
            )
            persistLocked()
        }
    }

    fun isInCooldown(mirrorBase: String?, kind: RouteKind): Boolean {
        val key = routeKey(mirrorBase)
        val now = nowMs()
        synchronized(lock) {
            val stats = statsMap(kind)[key] ?: return false
            return stats.cooldownUntilMs > now
        }
    }

    fun hasHealthyAlternative(excludingMirror: String?, candidates: List<String?>, kind: RouteKind): Boolean {
        val excludedKey = routeKey(excludingMirror)
        val now = nowMs()
        synchronized(lock) {
            val map = statsMap(kind)
            return candidates.any { candidate ->
                val key = routeKey(candidate)
                key != excludedKey && (map[key]?.cooldownUntilMs ?: 0L) <= now
            }
        }
    }

    /**
     * Ranks candidate mirror bases (`null` denotes direct GitHub).
     * Active (non-cooldown) nodes come first, sorted by measured throughput (for [RouteKind.DOWNLOAD])
     * or TTFB (for [RouteKind.API]); cooldown nodes stay at the tail ordered by earliest expiry.
     */
    fun rankCandidates(candidates: List<String?>, kind: RouteKind): List<String?> {
        val now = nowMs()
        val deduped = candidates.distinctBy(::routeKey)
        synchronized(lock) {
            val map = statsMap(kind)
            val active = mutableListOf<Pair<Int, String?>>()
            val cooled = mutableListOf<Pair<Long, String?>>()
            deduped.forEachIndexed { index, candidate ->
                val stats = map[routeKey(candidate)]
                if (stats != null && stats.cooldownUntilMs > now) {
                    cooled.add(stats.cooldownUntilMs to candidate)
                } else {
                    active.add(index to candidate)
                }
            }
            val sortedActive = active.sortedWith(activeComparator(map, kind, now)).map { it.second }
            val sortedCooled = cooled.sortedBy { it.first }.map { it.second }
            return sortedActive + sortedCooled
        }
    }

    fun snapshot(mirrorBase: String?, kind: RouteKind): MirrorRouteStats? = synchronized(lock) {
        statsMap(kind)[routeKey(mirrorBase)]
    }

    private fun activeComparator(
        map: Map<String, MirrorRouteStats>,
        kind: RouteKind,
        now: Long,
    ): Comparator<Pair<Int, String?>> = Comparator { a, b ->
        val statsA = map[routeKey(a.second)]
        val statsB = map[routeKey(b.second)]
        val scoreCompare = when (kind) {
            RouteKind.DOWNLOAD -> compareForDownload(statsA, statsB, now)
            RouteKind.API -> compareForApi(statsA, statsB, now)
        }
        if (scoreCompare != 0) scoreCompare else a.first.compareTo(b.first)
    }

    private fun compareForDownload(a: MirrorRouteStats?, b: MirrorRouteStats?, now: Long): Int {
        val effectiveA = effectiveDownloadScore(a, now)
        val effectiveB = effectiveDownloadScore(b, now)
        val speedDiff = effectiveB.compareTo(effectiveA)
        if (speedDiff != 0) return speedDiff
        return compareTtfb(a, b, now)
    }

    private fun effectiveDownloadScore(stats: MirrorRouteStats?, now: Long): Double = when {
        stats == null || stats.ewmaBytesPerSecond <= 0.0 || isStale(stats, now) -> UNKNOWN_DOWNLOAD_SCORE
        else -> stats.ewmaBytesPerSecond
    }

    private fun compareForApi(a: MirrorRouteStats?, b: MirrorRouteStats?, now: Long): Int = compareTtfb(a, b, now)

    private fun compareTtfb(a: MirrorRouteStats?, b: MirrorRouteStats?, now: Long): Int {
        val ttfbA = a?.takeIf { it.ewmaTtfbMs > 0.0 && !isStale(it, now) }?.ewmaTtfbMs ?: UNKNOWN_TTFB_SCORE
        val ttfbB = b?.takeIf { it.ewmaTtfbMs > 0.0 && !isStale(it, now) }?.ewmaTtfbMs ?: UNKNOWN_TTFB_SCORE
        return ttfbA.compareTo(ttfbB)
    }

    private fun isStale(stats: MirrorRouteStats, now: Long): Boolean =
        stats.lastSuccessMs > 0L && now - stats.lastSuccessMs > STATS_STALE_AFTER_MS

    private fun statsMap(kind: RouteKind): MutableMap<String, MirrorRouteStats> = when (kind) {
        RouteKind.API -> apiStats
        RouteKind.DOWNLOAD -> downloadStats
    }

    private fun persistLocked() {
        store.save(
            PersistedMirrorState(
                apiStats = apiStats.values.toList(),
                downloadStats = downloadStats.values.toList(),
                discoveredMirrors = discoveredMirrors,
                lastDiscoveryAttemptMs = lastDiscoveryAttemptMs,
            ),
        )
    }

    private fun backoffMillisForStreak(streak: Int): Long = when {
        streak <= 1 -> 60_000L
        streak == 2 -> 3 * 60_000L
        streak == 3 -> 10 * 60_000L
        else -> MAX_FAILURE_COOLDOWN_MS
    }

    companion object {
        const val DIRECT_ROUTE_KEY = "__direct__"
        private const val EWMA_ALPHA = 0.4
        private const val UNKNOWN_DOWNLOAD_SCORE = 256 * 1024.0
        private const val UNKNOWN_TTFB_SCORE = 1_500.0
        const val SLOW_COOLDOWN_MS = 5 * 60_000L
        const val MAX_FAILURE_COOLDOWN_MS = 30 * 60_000L
        const val STATS_STALE_AFTER_MS = 24 * 60 * 60_000L

        fun routeKey(mirrorBase: String?): String = mirrorBase?.trimEnd('/')?.lowercase() ?: DIRECT_ROUTE_KEY
    }
}

package com.driezy.medlog.capability.update

import com.driezy.medlog.capability.update.application.WhatsNewMediaCache
import com.driezy.medlog.capability.update.model.ALL_SUPPORTED_DEMO_KEYS
import com.driezy.medlog.capability.update.model.CachedReleaseNote
import com.driezy.medlog.capability.update.model.DEMO_KEY_BP_WAVEFORM
import com.driezy.medlog.capability.update.model.DEMO_KEY_INTERACTION_RADAR
import com.driezy.medlog.capability.update.model.DEMO_KEY_MIRROR_RACING
import com.driezy.medlog.capability.update.model.DEMO_KEY_PALETTE_MOTION
import com.driezy.medlog.capability.update.model.DEMO_KEY_SECURITY_VERIFY
import com.driezy.medlog.capability.update.model.DEMO_KEY_SMART_SCAN
import com.driezy.medlog.capability.update.model.DEMO_KEY_STREAK_CELEBRATION
import com.driezy.medlog.capability.update.model.DEMO_KEY_SWIPE_GESTURE
import com.driezy.medlog.capability.update.model.DEMO_KEY_TRAVEL_TIMEZONE
import com.driezy.medlog.capability.update.model.DEMO_KEY_UPDATER_SPEED
import com.driezy.medlog.capability.update.model.DEMO_KEY_VOICE_WAVE
import com.driezy.medlog.capability.update.model.DEMO_KEY_WHATS_NEW_CAROUSEL
import com.driezy.medlog.capability.update.model.UpdateHighlightDto
import com.driezy.medlog.capability.update.model.UpdateNoteCategory
import com.driezy.medlog.capability.update.model.UpdateVisualDto
import com.driezy.medlog.capability.update.model.aggregateCrossVersionNotes
import com.driezy.medlog.capability.update.model.inferDefaultDemoKey
import com.driezy.medlog.capability.update.remote.GitHubMirrorFailoverClient
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.MessageDigest

class WhatsNewVisualTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun updateVisualDtoResolvesDarkLightAndVideoPosterUrlsAndAltFallbacks() {
        val imageVisual = UpdateVisualDto(
            type = "image",
            url = "https://github.com/Tinnci/anshin/releases/download/v1/light.webp",
            darkUrl = "https://github.com/Tinnci/anshin/releases/download/v1/dark.webp",
            alt = mapOf("en" to "Light preview", "zh" to "浅色预览"),
        )
        assertEquals(imageVisual.url, imageVisual.resolveImageUrl(isDarkTheme = false))
        assertEquals(imageVisual.darkUrl, imageVisual.resolveImageUrl(isDarkTheme = true))
        assertTrue(imageVisual.hasDedicatedDarkAsset(isDarkTheme = true))
        assertEquals("浅色预览", imageVisual.localizedAlt("zh-CN"))
        assertEquals("Light preview", imageVisual.localizedAlt("ko-KR"))

        val videoVisual = UpdateVisualDto(
            type = "video",
            url = "https://github.com/Tinnci/anshin/releases/download/v1/clip.mp4",
            posterUrl = "https://github.com/Tinnci/anshin/releases/download/v1/poster.webp",
        )
        assertEquals(videoVisual.posterUrl, videoVisual.resolveImageUrl(isDarkTheme = false))
        assertEquals(videoVisual.posterUrl, videoVisual.resolveImageUrl(isDarkTheme = true))

        val insecureVisual = UpdateVisualDto(type = "image", url = "http://example.com/bad.webp")
        assertNull(insecureVisual.resolveImageUrl(isDarkTheme = false))

        val animatedWebp = UpdateVisualDto(
            type = UpdateVisualDto.TYPE_ANIMATED_WEBP,
            url = "https://github.com/Tinnci/anshin/releases/download/v1/anim-light.webp",
            darkUrl = "https://github.com/Tinnci/anshin/releases/download/v1/anim-dark.webp",
        )
        assertEquals(animatedWebp.url, animatedWebp.resolveImageUrl(isDarkTheme = false))
        assertEquals(animatedWebp.darkUrl, animatedWebp.resolveImageUrl(isDarkTheme = true))
        assertTrue(animatedWebp.hasDedicatedDarkAsset(isDarkTheme = true))
    }

    @Test
    fun defaultDemoKeysAndVisualPropagationWorkInAggregator() {
        assertEquals(DEMO_KEY_MIRROR_RACING, inferDefaultDemoKey(UpdateNoteCategory.PERFORMANCE))
        assertEquals(DEMO_KEY_SECURITY_VERIFY, inferDefaultDemoKey(UpdateNoteCategory.SECURITY))
        assertEquals(DEMO_KEY_WHATS_NEW_CAROUSEL, inferDefaultDemoKey(UpdateNoteCategory.UI))
        assertNull(inferDefaultDemoKey(UpdateNoteCategory.FIX))

        val visual = UpdateVisualDto(
            type = "image",
            url = "https://github.com/Tinnci/anshin/releases/download/v1.35.0/demo.webp",
        )
        val notes = listOf(
            CachedReleaseNote(
                version = "1.35.0",
                notes = "",
                highlights = listOf(
                    UpdateHighlightDto(
                        category = "ui",
                        priority = "major",
                        i18n = mapOf("en" to "Fresh carousel UI"),
                        visual = visual,
                    ),
                ),
            ),
        )
        val cards = aggregateCrossVersionNotes(notes, languageTag = "en")
        assertEquals(1, cards.size)
        assertEquals(visual, cards.first().visual)
    }

    @Test
    fun mediaCacheEnforcesSha256MaxBytesAndLruEviction() = runTest {
        val imageBytes = "fake-webp-content-12345".toByteArray()
        val goodHash = sha256Hex(imageBytes)
        val url = "https://github.com/Tinnci/anshin/releases/download/v1.35.0/preview.webp"
        val bigUrl = "https://github.com/Tinnci/anshin/releases/download/v1.35.0/huge.webp"

        val okHttp = OkHttpClient.Builder()
            .addInterceptor(
                Interceptor { chain ->
                    val req = chain.request()
                    val bodyBytes = if (req.url.toString() == bigUrl) ByteArray(2048) { 1 } else imageBytes
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(bodyBytes.toResponseBody("image/webp".toMediaType()))
                        .build()
                },
            )
            .build()

        val cacheDir = tempFolder.newFolder("whats-new-media")
        val cache = WhatsNewMediaCache(
            mirrorFailoverClient = GitHubMirrorFailoverClient(okHttp, defaultMirrors = emptyList()),
            cacheDir = cacheDir,
            maxCacheBytes = 50L,
        )

        // Mismatched hash is rejected.
        assertNull(cache.fetchOrGetFile(url, expectedSha256 = "0".repeat(64), maxBytes = 1024L))
        // Oversized payload is rejected.
        assertNull(cache.fetchOrGetFile(bigUrl, expectedSha256 = null, maxBytes = 1024L))

        // Valid payload succeeds and is cached.
        val cached = cache.fetchOrGetFile(url, expectedSha256 = goodHash, maxBytes = 1024L)
        assertNotNull(cached)
        assertTrue(cached!!.exists())
        assertEquals(imageBytes.toList(), cached.readBytes().toList())

        // LRU eviction removes older entries once total exceeds maxCacheBytes.
        val older = File(cacheDir, "old.img").apply {
            writeBytes(ByteArray(40) { 2 })
            setLastModified(1_000L)
        }
        cache.evictLruIfNeeded(cacheDir, keep = cached)
        assertFalse(older.exists())
        assertTrue(cached.exists())
    }

    @Test
    fun allTwelveSupportedDemoKeysAreRegisteredAndUnique() {
        val expectedKeys = listOf(
            DEMO_KEY_UPDATER_SPEED,
            DEMO_KEY_MIRROR_RACING,
            DEMO_KEY_SECURITY_VERIFY,
            DEMO_KEY_WHATS_NEW_CAROUSEL,
            DEMO_KEY_PALETTE_MOTION,
            DEMO_KEY_BP_WAVEFORM,
            DEMO_KEY_INTERACTION_RADAR,
            DEMO_KEY_SMART_SCAN,
            DEMO_KEY_TRAVEL_TIMEZONE,
            DEMO_KEY_STREAK_CELEBRATION,
            DEMO_KEY_VOICE_WAVE,
            DEMO_KEY_SWIPE_GESTURE,
        )
        assertEquals(12, expectedKeys.size)
        assertEquals(expectedKeys.toSet(), ALL_SUPPORTED_DEMO_KEYS)
        assertTrue(ALL_SUPPORTED_DEMO_KEYS.all { it == it.lowercase() && it.isNotBlank() })

        val composeDemoVisual = UpdateVisualDto(
            type = UpdateVisualDto.TYPE_COMPOSE_DEMO,
            demoKey = DEMO_KEY_BP_WAVEFORM,
        )
        val cards = aggregateCrossVersionNotes(
            listOf(
                CachedReleaseNote(
                    version = "1.36.0",
                    notes = "",
                    highlights = listOf(
                        UpdateHighlightDto(
                            category = "feature",
                            priority = "major",
                            i18n = mapOf("en" to "BP waveform preview"),
                            visual = composeDemoVisual,
                        ),
                    ),
                ),
            ),
            languageTag = "en",
        )
        assertEquals(DEMO_KEY_BP_WAVEFORM, cards.first().visual?.demoKey)
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 0xFF) }
}

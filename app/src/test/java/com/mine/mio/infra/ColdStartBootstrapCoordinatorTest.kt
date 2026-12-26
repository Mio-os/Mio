package com.mine.mio.infra

import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class ColdStartBootstrapCoordinatorTest {

    private class FakeBootstrapStore : ColdStartBootstrapStore {
        private var stamp: BootstrapEnvFingerprint? = null
        private var bootInProgressFlag: Boolean = false
        private var earlyCrashes: Int = 0
        private var autoHealedBurstFlag: Boolean = false
        private var uncaughtEarlyCrash: Boolean = false
        private var lastExitTs: Long = 0L

        override fun readStamp(): BootstrapEnvFingerprint? = stamp

        override fun writeStamp(env: BootstrapEnvFingerprint) {
            stamp = env
        }

        override fun clearStamp() {
            stamp = null
        }

        override fun isBootInProgress(): Boolean = bootInProgressFlag

        override fun setBootInProgress(inProgress: Boolean) {
            bootInProgressFlag = inProgress
        }

        override fun consecutiveEarlyCrashes(): Int = earlyCrashes

        override fun setConsecutiveEarlyCrashes(count: Int) {
            earlyCrashes = count
        }

        override fun isAutoHealedBurst(): Boolean = autoHealedBurstFlag

        override fun setAutoHealedBurst(healed: Boolean) {
            autoHealedBurstFlag = healed
        }

        override fun consumeUncaughtCrashFlag(): Boolean {
            val current = uncaughtEarlyCrash
            uncaughtEarlyCrash = false
            return current
        }

        override fun lastExitTimestampMs(): Long = lastExitTs

        override fun setLastExitTimestampMs(timestampMs: Long) {
            lastExitTs = timestampMs
        }
    }

    private fun baseEnv(
        schemaVersion: Int = BOOTSTRAP_SCHEMA_VERSION,
        versionCode: Long = 42L,
        lastUpdateTime: Long = 1_700_000_000_000L,
        assetFingerprint: String = "a1b2c3d4e5f60718",
        buildFingerprint: String = "google/husky/husky:15/AP2A/123:user/release-keys",
    ) = BootstrapEnvFingerprint(
        schemaVersion = schemaVersion,
        versionCode = versionCode,
        lastUpdateTime = lastUpdateTime,
        assetFingerprint = assetFingerprint,
        buildFingerprint = buildFingerprint,
    )

    @Test
    fun `first install triggers cold bootstrap with 1200ms splash budget and second warm launch skips with 600ms budget`(
        @TempDir tempDir: File,
    ) {
        val cacheDir = File(tempDir, "cache").apply { mkdirs() }
        val store = FakeBootstrapStore()
        val coordinator = ColdStartBootstrapCoordinator(store)
        val env = baseEnv()

        val firstDecision = coordinator.prepareBeforeUi(
            cacheDir = cacheDir,
            currentEnv = env,
            confirmedEarlyCrash = false,
            clearCrashMarker = {},
        )
        assertTrue(firstDecision.needsColdBootstrap)
        assertNotNull(firstDecision.reason)
        assertFalse(firstDecision.autoHealedCrashLoop)
        assertEquals(COLD_SPLASH_MAX_MS, firstDecision.splashMaxBudgetMs)
        assertEquals(1200L, firstDecision.splashMaxBudgetMs)
        assertTrue(store.isBootInProgress())

        coordinator.commitBootstrapComplete(cacheDir, env)
        assertTrue(File(cacheDir, TIER2_CACHE_SENTINEL_NAME).isFile)
        assertEquals(env, store.readStamp())

        coordinator.markStableSession()
        assertFalse(store.isBootInProgress())
        assertEquals(0, store.consecutiveEarlyCrashes())

        val secondDecision = coordinator.prepareBeforeUi(
            cacheDir = cacheDir,
            currentEnv = env,
            confirmedEarlyCrash = false,
            clearCrashMarker = {},
        )
        assertFalse(secondDecision.needsColdBootstrap)
        assertNull(secondDecision.reason)
        assertFalse(secondDecision.autoHealedCrashLoop)
        assertEquals(WARM_SPLASH_MAX_MS, secondDecision.splashMaxBudgetMs)
        assertEquals(600L, secondDecision.splashMaxBudgetMs)
    }

    @Test
    fun `overwrite install with same versionCode but newer lastUpdateTime triggers cold bootstrap`(
        @TempDir tempDir: File,
    ) {
        val cacheDir = File(tempDir, "cache").apply { mkdirs() }
        val store = FakeBootstrapStore()
        val coordinator = ColdStartBootstrapCoordinator(store)
        val oldEnv = baseEnv(versionCode = 42L, lastUpdateTime = 1_700_000_000_000L)

        coordinator.prepareBeforeUi(cacheDir, oldEnv, confirmedEarlyCrash = false, clearCrashMarker = {})
        coordinator.commitBootstrapComplete(cacheDir, oldEnv)
        coordinator.markStableSession()

        val overwriteEnv = oldEnv.copy(lastUpdateTime = oldEnv.lastUpdateTime + 60_000L)
        val decision = coordinator.prepareBeforeUi(
            cacheDir = cacheDir,
            currentEnv = overwriteEnv,
            confirmedEarlyCrash = false,
            clearCrashMarker = {},
        )
        assertTrue(decision.needsColdBootstrap)
        assertNotNull(decision.reason)
        assertFalse(decision.autoHealedCrashLoop)
        assertEquals(COLD_SPLASH_MAX_MS, decision.splashMaxBudgetMs)
    }

    @Test
    fun `missing tier2 sentinel file triggers cold bootstrap even when stamp matches`(
        @TempDir tempDir: File,
    ) {
        val cacheDir = File(tempDir, "cache").apply { mkdirs() }
        val store = FakeBootstrapStore()
        val coordinator = ColdStartBootstrapCoordinator(store)
        val env = baseEnv()

        coordinator.prepareBeforeUi(cacheDir, env, confirmedEarlyCrash = false, clearCrashMarker = {})
        coordinator.commitBootstrapComplete(cacheDir, env)
        coordinator.markStableSession()

        val sentinel = File(cacheDir, TIER2_CACHE_SENTINEL_NAME)
        assertTrue(sentinel.isFile)
        assertTrue(sentinel.delete())

        val decision = coordinator.prepareBeforeUi(
            cacheDir = cacheDir,
            currentEnv = env,
            confirmedEarlyCrash = false,
            clearCrashMarker = {},
        )
        assertTrue(decision.needsColdBootstrap)
        assertNotNull(decision.reason)
        assertFalse(decision.autoHealedCrashLoop)
        assertEquals(COLD_SPLASH_MAX_MS, decision.splashMaxBudgetMs)
    }

    @Test
    fun `two consecutive confirmed early crashes prune only tier2 cacheDir entries, clear crash marker once for silent self-healing retry, and preserve filesDir`(
        @TempDir tempDir: File,
    ) {
        val cacheDir = File(tempDir, "cache").apply { mkdirs() }
        val filesDir = File(tempDir, "files").apply { mkdirs() }
        val store = FakeBootstrapStore()
        val coordinator = ColdStartBootstrapCoordinator(store)
        val env = baseEnv()

        // Prime initial completed state and seed Tier-2 caches + non-Tier-2 cache + Tier-1 filesDir
        coordinator.prepareBeforeUi(cacheDir, env, confirmedEarlyCrash = false, clearCrashMarker = {})
        coordinator.commitBootstrapComplete(cacheDir, env)
        coordinator.markStableSession()

        val imageCacheEntry = File(cacheDir, "image_cache/a").apply {
            parentFile?.mkdirs()
            writeText("cached-image-bytes")
        }
        val imageAspectJson = File(cacheDir, "image_aspect.json").apply {
            writeText("""{"k":1.5}""")
        }
        val sentinel = File(cacheDir, TIER2_CACHE_SENTINEL_NAME)
        val unrelatedCache = File(cacheDir, "keep_other_cache.tmp").apply {
            writeText("keep")
        }
        val tier1Db = File(filesDir, "mio.db").apply {
            writeText("tier1-durable-sqlite")
        }
        assertTrue(imageCacheEntry.isFile)
        assertTrue(imageAspectJson.isFile)
        assertTrue(sentinel.isFile)
        assertTrue(tier1Db.isFile)

        var clearMarkerCalls = 0
        val firstCrashDecision = coordinator.prepareBeforeUi(
            cacheDir = cacheDir,
            currentEnv = env,
            confirmedEarlyCrash = true,
            clearCrashMarker = { clearMarkerCalls++ },
        )
        assertEquals(1, store.consecutiveEarlyCrashes())
        assertEquals(0, clearMarkerCalls)
        assertFalse(firstCrashDecision.autoHealedCrashLoop)
        assertTrue(imageCacheEntry.isFile)
        assertTrue(imageAspectJson.isFile)
        assertTrue(sentinel.isFile)
        assertTrue(tier1Db.isFile)

        val secondCrashDecision = coordinator.prepareBeforeUi(
            cacheDir = cacheDir,
            currentEnv = env,
            confirmedEarlyCrash = true,
            clearCrashMarker = { clearMarkerCalls++ },
        )
        assertEquals(2, store.consecutiveEarlyCrashes())
        assertEquals(1, clearMarkerCalls)
        assertTrue(secondCrashDecision.needsColdBootstrap)
        assertEquals("crash_loop_pruned", secondCrashDecision.reason)
        assertTrue(secondCrashDecision.autoHealedCrashLoop)
        assertEquals(COLD_SPLASH_MAX_MS, secondCrashDecision.splashMaxBudgetMs)
        assertTrue(store.isAutoHealedBurst())
        assertTrue(store.isBootInProgress())
        assertNull(store.readStamp())

        // Only Tier-2 cache entries deleted; unrelated cache and Tier-1 filesDir preserved
        assertFalse(File(cacheDir, "image_cache").exists())
        assertFalse(imageAspectJson.exists())
        assertFalse(sentinel.exists())
        assertTrue(unrelatedCache.isFile)
        assertTrue(tier1Db.isFile)
        assertEquals("tier1-durable-sqlite", tier1Db.readText())
    }

    @Test
    fun `third consecutive early crash after self-healing does NOT clear crash marker (allows CrashFallbackScreen)`(
        @TempDir tempDir: File,
    ) {
        val cacheDir = File(tempDir, "cache").apply { mkdirs() }
        val store = FakeBootstrapStore()
        val coordinator = ColdStartBootstrapCoordinator(store)
        val env = baseEnv()

        var clearMarkerCalls = 0
        // Crash 1
        coordinator.prepareBeforeUi(cacheDir, env, confirmedEarlyCrash = true) { clearMarkerCalls++ }
        // Crash 2 -> self-heal once
        val secondDecision = coordinator.prepareBeforeUi(cacheDir, env, confirmedEarlyCrash = true) {
            clearMarkerCalls++
        }
        assertTrue(secondDecision.autoHealedCrashLoop)
        assertEquals(1, clearMarkerCalls)

        // Crash 3 -> must NOT clear crash marker again so CrashFallbackScreen can show
        val thirdDecision = coordinator.prepareBeforeUi(cacheDir, env, confirmedEarlyCrash = true) {
            clearMarkerCalls++
        }
        assertEquals(3, store.consecutiveEarlyCrashes())
        assertEquals(1, clearMarkerCalls)
        assertFalse(thirdDecision.autoHealedCrashLoop)
        assertEquals(WARM_SPLASH_MAX_MS, thirdDecision.splashMaxBudgetMs)
        assertTrue(store.isBootInProgress())
    }

    @Test
    fun `unconfirmed quick exit under 10s (confirmedEarlyCrash = false) does NOT increment early crash counter or wipe cache`(
        @TempDir tempDir: File,
    ) {
        val cacheDir = File(tempDir, "cache").apply { mkdirs() }
        val store = FakeBootstrapStore()
        val coordinator = ColdStartBootstrapCoordinator(store)
        val env = baseEnv()

        coordinator.prepareBeforeUi(cacheDir, env, confirmedEarlyCrash = false, clearCrashMarker = {})
        coordinator.commitBootstrapComplete(cacheDir, env)

        val imageCacheEntry = File(cacheDir, "image_cache/a").apply {
            parentFile?.mkdirs()
            writeText("keep-me")
        }
        val imageAspectJson = File(cacheDir, "image_aspect.json").apply {
            writeText("{}")
        }

        // Simulate user swiping app away within 10s multiple times (markStableSession never ran,
        // so bootInProgress stayed true, but OS/CrashGuard did NOT confirm a crash)
        var clearMarkerCalls = 0
        repeat(4) {
            val decision = coordinator.prepareBeforeUi(
                cacheDir = cacheDir,
                currentEnv = env,
                confirmedEarlyCrash = false,
                clearCrashMarker = { clearMarkerCalls++ },
            )
            assertFalse(decision.autoHealedCrashLoop)
            assertFalse(decision.needsColdBootstrap)
            assertEquals(WARM_SPLASH_MAX_MS, decision.splashMaxBudgetMs)
        }
        assertEquals(0, store.consecutiveEarlyCrashes())
        assertEquals(0, clearMarkerCalls)
        assertTrue(imageCacheEntry.isFile)
        assertTrue(imageAspectJson.isFile)
        assertTrue(File(cacheDir, TIER2_CACHE_SENTINEL_NAME).isFile)
    }

    @Test
    fun `staying on CrashFallbackScreen without calling markStableSession preserves early crash count so next crash reaches threshold 2`(
        @TempDir tempDir: File,
    ) {
        val cacheDir = File(tempDir, "cache").apply { mkdirs() }
        val store = FakeBootstrapStore()
        val coordinator = ColdStartBootstrapCoordinator(store)
        val env = baseEnv()

        coordinator.prepareBeforeUi(cacheDir, env, confirmedEarlyCrash = false, clearCrashMarker = {})
        coordinator.commitBootstrapComplete(cacheDir, env)
        coordinator.markStableSession()

        // Crash #1 -> enters CrashFallbackScreen, user stays there without markStableSession()
        var clearMarkerCalls = 0
        val crash1 = coordinator.prepareBeforeUi(cacheDir, env, confirmedEarlyCrash = true) {
            clearMarkerCalls++
        }
        assertEquals(1, store.consecutiveEarlyCrashes())
        assertFalse(crash1.autoHealedCrashLoop)
        assertEquals(0, clearMarkerCalls)

        // User taps "Enter App" / relaunches without a crash between fallback and retry:
        // confirmedEarlyCrash = false must preserve early crash count = 1 (not reset it)
        val retryLaunch = coordinator.prepareBeforeUi(cacheDir, env, confirmedEarlyCrash = false) {
            clearMarkerCalls++
        }
        assertEquals(1, store.consecutiveEarlyCrashes())
        assertFalse(retryLaunch.autoHealedCrashLoop)
        assertEquals(0, clearMarkerCalls)

        // Next early crash reaches threshold 2 -> triggers silent self-healing
        val crash2 = coordinator.prepareBeforeUi(cacheDir, env, confirmedEarlyCrash = true) {
            clearMarkerCalls++
        }
        assertEquals(2, store.consecutiveEarlyCrashes())
        assertTrue(crash2.autoHealedCrashLoop)
        assertTrue(crash2.needsColdBootstrap)
        assertEquals("crash_loop_pruned", crash2.reason)
        assertEquals(1, clearMarkerCalls)
    }
}

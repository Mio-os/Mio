package com.mine.mio.infra

import android.app.ApplicationExitInfo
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
        var uncaughtEarlyCrash: Boolean = false
        private var lastExitTs: Long = 0L
        private var binaryKey: String? = null
        var commitCount: Int = 0

        override fun readStamp(): BootstrapEnvFingerprint? = stamp

        override fun writeStamp(env: BootstrapEnvFingerprint) {
            stamp = env
            commitCount++
        }

        override fun clearStamp() {
            stamp = null
            commitCount++
        }

        override fun isBootInProgress(): Boolean = bootInProgressFlag

        override fun setBootInProgress(inProgress: Boolean) {
            bootInProgressFlag = inProgress
            commitCount++
        }

        override fun consecutiveEarlyCrashes(): Int = earlyCrashes

        override fun setConsecutiveEarlyCrashes(count: Int) {
            earlyCrashes = count
            commitCount++
        }

        override fun isAutoHealedBurst(): Boolean = autoHealedBurstFlag

        override fun setAutoHealedBurst(healed: Boolean) {
            autoHealedBurstFlag = healed
            commitCount++
        }

        override fun consumeUncaughtCrashFlag(): Boolean {
            val current = uncaughtEarlyCrash
            uncaughtEarlyCrash = false
            if (current) commitCount++
            return current
        }

        override fun lastExitTimestampMs(): Long = lastExitTs

        override fun setLastExitTimestampMs(timestampMs: Long) {
            lastExitTs = timestampMs
            commitCount++
        }

        override fun lastBootBinaryKey(): String? = binaryKey

        override fun editBatch(block: ColdStartBootstrapBatchEditor.() -> Unit) {
            val editor = object : ColdStartBootstrapBatchEditor {
                override fun clearStamp() {
                    stamp = null
                }

                override fun setBootInProgress(inProgress: Boolean) {
                    bootInProgressFlag = inProgress
                }

                override fun setConsecutiveEarlyCrashes(count: Int) {
                    earlyCrashes = count.coerceAtLeast(0)
                }

                override fun setAutoHealedBurst(healed: Boolean) {
                    autoHealedBurstFlag = healed
                }

                override fun setLastBootBinaryKey(key: String) {
                    binaryKey = key
                }
            }
            editor.block()
            commitCount++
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
        val markdownImageAspectsTsv = File(cacheDir, "markdown_image_aspects.tsv").apply {
            writeText("https://example.com/a.png\t1.5\n")
        }
        val markdownImageAspectsTmp = File(cacheDir, "markdown_image_aspects.tsv.tmp").apply {
            writeText("https://example.com/b.png\t1.33\n")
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
        assertTrue(markdownImageAspectsTsv.isFile)
        assertTrue(markdownImageAspectsTmp.isFile)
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
        assertTrue(markdownImageAspectsTsv.isFile)
        assertTrue(markdownImageAspectsTmp.isFile)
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
        assertFalse(markdownImageAspectsTsv.exists())
        assertFalse(markdownImageAspectsTmp.exists())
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
        val markdownImageAspectsTsv = File(cacheDir, "markdown_image_aspects.tsv").apply {
            writeText("https://example.com/a.png\t1.5\n")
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
        assertTrue(markdownImageAspectsTsv.isFile)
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

    @Test
    fun `late uncaught crash after markStableSession and stability window is excluded while early and pre-boot crashes are marked`() {
        // After markStableSession() (bootInProgress = false) and past 10s stability window -> late crash excluded
        assertFalse(
            CrashGuard.shouldMarkUncaughtEarlyCrash(
                bootInProgress = false,
                elapsedSinceInstallMs = STABILITY_WINDOW_MS,
            ),
        )
        assertFalse(
            CrashGuard.shouldMarkUncaughtEarlyCrash(
                bootInProgress = false,
                elapsedSinceInstallMs = 3_600_000L,
            ),
        )

        // Crash before prepareBeforeUi() sets bootInProgress=true, still within 10s window -> marked
        assertTrue(
            CrashGuard.shouldMarkUncaughtEarlyCrash(
                bootInProgress = false,
                elapsedSinceInstallMs = 250L,
            ),
        )

        // Crash while bootInProgress is still true (e.g. staying on CrashFallbackScreen) -> marked even after 10s
        assertTrue(
            CrashGuard.shouldMarkUncaughtEarlyCrash(
                bootInProgress = true,
                elapsedSinceInstallMs = 30_000L,
            ),
        )
    }

    @Test
    fun `exit reason evaluation ignores assist subprocess exits and counts main-process crash reasons`() {
        val mainProcess = "com.mine.mio"
        val assistProcess = "com.mine.mio:assist"

        // 1) :assist crash alone must NOT count against main process or advance lastExitTimestampMs
        val assistOnlyStore = FakeBootstrapStore().apply { setBootInProgress(true) }
        val assistOnlyCrash = ColdStartBootstrapCoordinator.evaluateConfirmedEarlyCrash(
            store = assistOnlyStore,
            mainProcessName = mainProcess,
            supportsExitReasons = true,
            historicalExits = listOf(
                ProcessExitSample(assistProcess, ApplicationExitInfo.REASON_CRASH, 2_000L),
            ),
        )
        assertFalse(assistOnlyCrash)
        assertEquals(0L, assistOnlyStore.lastExitTimestampMs())

        // 2) Clean :assist exit after a main-process crash must NOT mask the main-process crash
        for (reason in listOf(
            ApplicationExitInfo.REASON_CRASH,
            ApplicationExitInfo.REASON_CRASH_NATIVE,
            ApplicationExitInfo.REASON_ANR,
        )) {
            val store = FakeBootstrapStore().apply { setBootInProgress(true) }
            val confirmed = ColdStartBootstrapCoordinator.evaluateConfirmedEarlyCrash(
                store = store,
                mainProcessName = mainProcess,
                supportsExitReasons = true,
                historicalExits = listOf(
                    ProcessExitSample(assistProcess, ApplicationExitInfo.REASON_EXIT_SELF, 5_000L),
                    ProcessExitSample(mainProcess, reason, 4_000L),
                ),
            )
            assertTrue(confirmed, "Expected confirmed crash for main-process exit reason=$reason")
            assertEquals(4_000L, store.lastExitTimestampMs())

            // 3) Duplicate exit timestamp must be deduped on subsequent check
            val duplicate = ColdStartBootstrapCoordinator.evaluateConfirmedEarlyCrash(
                store = store,
                mainProcessName = mainProcess,
                supportsExitReasons = true,
                historicalExits = listOf(
                    ProcessExitSample(mainProcess, reason, 4_000L),
                ),
            )
            assertFalse(duplicate, "Duplicate exit timestamp must not be double-counted")
        }
    }

    @Test
    fun `exit reason evaluation ignores REASON_USER_REQUESTED and falls back to bootInProgress on API 26-29`() {
        val mainProcess = "com.mine.mio"

        // API 30+: user-requested exit during boot is NOT a confirmed crash
        val api30Store = FakeBootstrapStore().apply { setBootInProgress(true) }
        val userRequested = ColdStartBootstrapCoordinator.evaluateConfirmedEarlyCrash(
            store = api30Store,
            mainProcessName = mainProcess,
            supportsExitReasons = true,
            historicalExits = listOf(
                ProcessExitSample(mainProcess, ApplicationExitInfo.REASON_USER_REQUESTED, 9_000L),
            ),
        )
        assertFalse(userRequested)
        assertEquals(9_000L, api30Store.lastExitTimestampMs())

        // API 26-29 (supportsExitReasons = false): falls back to bootInProgress / uncaught flag
        val legacyBootingStore = FakeBootstrapStore().apply { setBootInProgress(true) }
        assertTrue(
            ColdStartBootstrapCoordinator.evaluateConfirmedEarlyCrash(
                store = legacyBootingStore,
                mainProcessName = mainProcess,
                supportsExitReasons = false,
                historicalExits = emptyList(),
            ),
        )
        val legacyStableStore = FakeBootstrapStore().apply { setBootInProgress(false) }
        assertFalse(
            ColdStartBootstrapCoordinator.evaluateConfirmedEarlyCrash(
                store = legacyStableStore,
                mainProcessName = mainProcess,
                supportsExitReasons = false,
                historicalExits = emptyList(),
            ),
        )
        legacyStableStore.uncaughtEarlyCrash = true
        assertTrue(
            ColdStartBootstrapCoordinator.evaluateConfirmedEarlyCrash(
                store = legacyStableStore,
                mainProcessName = mainProcess,
                supportsExitReasons = false,
                historicalExits = emptyList(),
            ),
        )
        // Flag is consumed on first read
        assertFalse(legacyStableStore.consumeUncaughtCrashFlag())
    }

    @Test
    fun `installing a hotfix upgrade breaks out of prior 3-crash fallback state, resets counters, and runs cold bootstrap`(
        @TempDir tempDir: File,
    ) {
        val cacheDir = File(tempDir, "cache").apply { mkdirs() }
        val store = FakeBootstrapStore()
        val coordinator = ColdStartBootstrapCoordinator(store)
        val buggyEnv = baseEnv(versionCode = 42L, lastUpdateTime = 1_700_000_000_000L)

        var clearMarkerCalls = 0
        // 3 consecutive crashes on buggy version 42 (crash #2 cleared stamp, crash #3 fell back to CrashFallbackScreen)
        coordinator.prepareBeforeUi(cacheDir, buggyEnv, confirmedEarlyCrash = true) { clearMarkerCalls++ }
        coordinator.prepareBeforeUi(cacheDir, buggyEnv, confirmedEarlyCrash = true) { clearMarkerCalls++ }
        val thirdCrash = coordinator.prepareBeforeUi(cacheDir, buggyEnv, confirmedEarlyCrash = true) {
            clearMarkerCalls++
        }
        assertEquals(3, store.consecutiveEarlyCrashes())
        assertEquals(1, clearMarkerCalls)
        assertFalse(thirdCrash.needsColdBootstrap)

        // User installs hotfix APK (versionCode = 43) — must reset crash counters, clear old marker, and run cold bootstrap
        val hotfixEnv = buggyEnv.copy(versionCode = 43L, lastUpdateTime = buggyEnv.lastUpdateTime + 60_000L)
        val upgradeDecision = coordinator.prepareBeforeUi(
            cacheDir = cacheDir,
            currentEnv = hotfixEnv,
            confirmedEarlyCrash = true, // residual exit/crash flag from old broken version
            clearCrashMarker = { clearMarkerCalls++ },
        )
        assertEquals(0, store.consecutiveEarlyCrashes())
        assertFalse(store.isAutoHealedBurst())
        assertEquals(2, clearMarkerCalls)
        assertTrue(upgradeDecision.needsColdBootstrap)
        assertEquals(COLD_SPLASH_MAX_MS, upgradeDecision.splashMaxBudgetMs)
    }

    @Test
    fun `prepareBeforeUi batches prefs writes into a single transaction and isolates image_cache via O1 rename before async delete`(
        @TempDir tempDir: File,
    ) {
        val cacheDir = File(tempDir, "cache").apply { mkdirs() }
        val store = FakeBootstrapStore()
        val coordinator = ColdStartBootstrapCoordinator(store)
        val env = baseEnv()

        // Prime completed warm state
        coordinator.prepareBeforeUi(cacheDir, env, confirmedEarlyCrash = false, clearCrashMarker = {})
        coordinator.commitBootstrapComplete(cacheDir, env)
        coordinator.markStableSession()

        // Warm launch must perform at most 1 batched store commit
        store.commitCount = 0
        val warm = coordinator.prepareBeforeUi(cacheDir, env, confirmedEarlyCrash = false, clearCrashMarker = {})
        assertFalse(warm.needsColdBootstrap)
        assertEquals(1, store.commitCount)

        // Seed image_cache with nested files
        val imageCacheDir = File(cacheDir, "image_cache").apply { mkdirs() }
        val nestedFile = File(imageCacheDir, "entry_001.bin").apply { writeText("big-cache") }
        assertTrue(nestedFile.isFile)

        // Crash #1
        coordinator.prepareBeforeUi(cacheDir, env, confirmedEarlyCrash = true, clearCrashMarker = {})

        // Crash #2 self-heal: must batch into 1 store commit AND atomically rename image_cache away before asyncDelete runs
        store.commitCount = 0
        val deferredDeletes = mutableListOf<File>()
        val heal = coordinator.prepareBeforeUi(
            cacheDir = cacheDir,
            currentEnv = env,
            confirmedEarlyCrash = true,
            clearCrashMarker = {},
            asyncDelete = { target -> deferredDeletes += target },
        )
        assertTrue(heal.autoHealedCrashLoop)
        assertEquals(1, store.commitCount, "Self-heal must batch all prefs updates into 1 commit")
        assertFalse(imageCacheDir.exists(), "image_cache must already be moved aside synchronously for SingletonImageLoader")
        assertTrue(deferredDeletes.isNotEmpty(), "Renamed image_cache directory should be queued for async deletion")
        assertTrue(deferredDeletes.all { it.exists() }, "Deferred target must still exist until asyncDelete executes")

        // Execute deferred async deletion -> renamed cache dir is removed completely
        deferredDeletes.forEach { ColdStartBootstrapCoordinator.deleteOrphanPrunedTarget(it) }
        assertTrue(deferredDeletes.none { it.exists() })
    }

    @Test
    fun `detects schema_changed, version_changed, assets_changed, and os_build_changed reasons explicitly`(
        @TempDir tempDir: File,
    ) {
        val cacheDir = File(tempDir, "cache").apply { mkdirs() }
        val base = baseEnv()

        val cases = listOf(
            base.copy(schemaVersion = base.schemaVersion + 1) to "schema_changed",
            base.copy(versionCode = base.versionCode + 1) to "version_changed",
            base.copy(assetFingerprint = "ffffffffffffffff") to "assets_changed",
            base.copy(buildFingerprint = "google/husky/husky:16/BP2A/999:user/release-keys") to "os_build_changed",
        )
        for ((mutated, expectedReason) in cases) {
            val store = FakeBootstrapStore()
            val coordinator = ColdStartBootstrapCoordinator(store)
            coordinator.prepareBeforeUi(cacheDir, base, confirmedEarlyCrash = false, clearCrashMarker = {})
            coordinator.commitBootstrapComplete(cacheDir, base)
            coordinator.markStableSession()

            val decision = coordinator.prepareBeforeUi(cacheDir, mutated, confirmedEarlyCrash = false, clearCrashMarker = {})
            assertTrue(decision.needsColdBootstrap)
            assertEquals(expectedReason, decision.reason)
            assertEquals(COLD_SPLASH_MAX_MS, decision.splashMaxBudgetMs)
        }
    }
}

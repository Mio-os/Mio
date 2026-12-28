package com.mine.mio.infra

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 真实 Android `SharedPreferencesBootstrapStore` 与 `CrashGuard` 集成回归测试（Robolectric）：
 * 补齐内存 `FakeBootstrapStore` 无法验证的真实 `SharedPreferences` 持久化、事务提交、标记消费与无界面进程稳定策略。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class ColdStartBootstrapAndroidIntegrationTest {

    private lateinit var app: Application

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        app.getSharedPreferences(BOOTSTRAP_PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun `SharedPreferencesBootstrapStore persists stamp, batch fields, binary key, and consumes uncaught flag once`() {
        val store = SharedPreferencesBootstrapStore(app)
        assertNull(store.readStamp())
        assertNull(store.lastBootBinaryKey())
        assertFalse(store.isBootInProgress())
        assertEquals(0, store.consecutiveEarlyCrashes())

        val env = BootstrapEnvFingerprint(
            schemaVersion = BOOTSTRAP_SCHEMA_VERSION,
            versionCode = 108L,
            lastUpdateTime = 1_750_000_000_000L,
            assetFingerprint = "0123456789abcdef",
            buildFingerprint = "pixel/16/release",
        )
        store.writeStamp(env)
        assertEquals(env, store.readStamp())

        store.editBatch {
            setBootInProgress(true)
            setConsecutiveEarlyCrashes(2)
            setAutoHealedBurst(true)
            setLastBootBinaryKey("1:108:1750000000000")
            clearStamp()
        }

        // Re-instantiate store against the same SharedPreferences to verify real disk persistence
        val reloaded = SharedPreferencesBootstrapStore(app)
        assertNull(reloaded.readStamp())
        assertTrue(reloaded.isBootInProgress())
        assertEquals(2, reloaded.consecutiveEarlyCrashes())
        assertTrue(reloaded.isAutoHealedBurst())
        assertEquals("1:108:1750000000000", reloaded.lastBootBinaryKey())

        // Simulate CrashGuard writing KEY_UNCAUGHT_EARLY_CRASH directly into SharedPreferences
        CrashGuard.markUncaughtEarlyCrashForTest(app, bootInProgress = true, elapsedSinceInstallMs = 20_000L)
        assertTrue(reloaded.consumeUncaughtCrashFlag())
        assertFalse("Flag must be consumed once", reloaded.consumeUncaughtCrashFlag())
    }

    @Test
    fun `process stability timer clears boot_in_progress for headless launches but preserves crash state during CrashFallbackScreen`() {
        val store = SharedPreferencesBootstrapStore(app)
        val coordinator = ColdStartBootstrapCoordinator(store)
        val env = BootstrapEnvFingerprint(
            schemaVersion = BOOTSTRAP_SCHEMA_VERSION,
            versionCode = 108L,
            lastUpdateTime = 1_750_000_000_000L,
            assetFingerprint = "0123456789abcdef",
            buildFingerprint = "pixel/16/release",
        )
        val cacheDir = app.cacheDir

        // 1) Headless background launch (no CrashFallbackScreen marker): stability check clears boot_in_progress
        coordinator.prepareBeforeUi(cacheDir, env, confirmedEarlyCrash = false, clearCrashMarker = {})
        assertTrue(store.isBootInProgress())
        assertTrue(coordinator.markStableSessionIfHealthy(hasCrashMarker = false))
        assertFalse(store.isBootInProgress())
        assertEquals(0, store.consecutiveEarlyCrashes())

        // 2) After Crash #1 (crash marker active for CrashFallbackScreen): stability timer must NOT clear crash state
        coordinator.prepareBeforeUi(cacheDir, env, confirmedEarlyCrash = true, clearCrashMarker = {})
        assertTrue(store.isBootInProgress())
        assertEquals(1, store.consecutiveEarlyCrashes())
        assertFalse(coordinator.markStableSessionIfHealthy(hasCrashMarker = true))
        assertTrue(store.isBootInProgress())
        assertEquals(1, store.consecutiveEarlyCrashes())
    }
}

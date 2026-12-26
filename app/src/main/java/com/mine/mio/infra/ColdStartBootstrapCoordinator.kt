package com.mine.mio.infra

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.app.Application
import android.app.ApplicationExitInfo
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import com.mine.mio.core.designsystem.component.BrandIconResolver
import com.mine.mio.core.model.deleteTreeNoFollow
import com.mine.mio.core.model.log.MineLog
import java.io.File

const val BOOTSTRAP_SCHEMA_VERSION = 1
const val TIER2_CACHE_SENTINEL_NAME = "mio_tier2_cache.sentinel"
const val WARM_SPLASH_MAX_MS = 600L
const val COLD_SPLASH_MAX_MS = 1200L
const val STABILITY_WINDOW_MS = 10_000L
const val BOOTSTRAP_PREFS_NAME = "mio_bootstrap_stamp"
internal const val KEY_BOOT_IN_PROGRESS = "boot_in_progress"
internal const val KEY_UNCAUGHT_EARLY_CRASH = "uncaught_early_crash"

internal data class ProcessExitSample(
    val processName: String,
    val reason: Int,
    val timestampMs: Long,
)

/**
 * UI 启动前的一次冷启动/崩溃自愈决策结果。
 */
data class ColdBootstrapDecision(
    val needsColdBootstrap: Boolean,
    val reason: String?,
    val autoHealedCrashLoop: Boolean,
    val splashMaxBudgetMs: Long,
)

/**
 * Android 冷启动引导与连续早期崩溃自愈协调器。
 *
 * 铁律：
 * - 自愈仅清理 `cacheDir` 下的 Tier-2 可重建缓存（`image_cache`、`markdown_image_aspects*` / `image_aspect*`、`mio_tier2_cache.sentinel`）；
 * - 绝不触碰 `filesDir`、SQLite、DataStore、加密节点库、WorkEnv 容器与 `SharedPreferences` 等 Tier-1 用户数据；
 * - 连续两次**已确认**早期崩溃才触发一次静默自愈并清除崩溃标记；第三次崩溃放行 `CrashFallbackScreen`。
 */
class ColdStartBootstrapCoordinator(
    private val store: ColdStartBootstrapStore,
) {

    fun prepareBeforeUi(
        cacheDir: File,
        currentEnv: BootstrapEnvFingerprint,
        confirmedEarlyCrash: Boolean,
        clearCrashMarker: () -> Unit,
    ): ColdBootstrapDecision {
        if (confirmedEarlyCrash) {
            store.setConsecutiveEarlyCrashes(store.consecutiveEarlyCrashes() + 1)
        }
        val crashCount = store.consecutiveEarlyCrashes()

        if (crashCount == CRASH_LOOP_SELF_HEAL_THRESHOLD && !store.isAutoHealedBurst()) {
            pruneTier2Caches(cacheDir)
            store.clearStamp()
            store.setAutoHealedBurst(true)
            clearCrashMarker()
            store.setBootInProgress(true)
            return ColdBootstrapDecision(
                needsColdBootstrap = true,
                reason = REASON_CRASH_LOOP_PRUNED,
                autoHealedCrashLoop = true,
                splashMaxBudgetMs = COLD_SPLASH_MAX_MS,
            )
        }

        if (crashCount >= CRASH_LOOP_FALLBACK_THRESHOLD) {
            store.setBootInProgress(true)
            return ColdBootstrapDecision(
                needsColdBootstrap = false,
                reason = null,
                autoHealedCrashLoop = false,
                splashMaxBudgetMs = WARM_SPLASH_MAX_MS,
            )
        }

        store.setBootInProgress(true)
        val reason = detectColdBootstrapReason(cacheDir, currentEnv)
        return ColdBootstrapDecision(
            needsColdBootstrap = reason != null,
            reason = reason,
            autoHealedCrashLoop = false,
            splashMaxBudgetMs = if (reason != null) COLD_SPLASH_MAX_MS else WARM_SPLASH_MAX_MS,
        )
    }

    fun commitBootstrapComplete(cacheDir: File, env: BootstrapEnvFingerprint) {
        runCatching {
            if (!cacheDir.exists()) {
                cacheDir.mkdirs()
            }
            val sentinel = File(cacheDir, TIER2_CACHE_SENTINEL_NAME)
            sentinel.writeText(
                "schema=${env.schemaVersion}\nversion=${env.versionCode}\nupdated=${env.lastUpdateTime}\nassets=${env.assetFingerprint}\n",
            )
        }.onFailure { error ->
            MineLog.w(TAG, "写入 Tier-2 缓存哨兵失败", error)
        }
        store.writeStamp(env)
    }

    fun markStableSession() {
        store.setBootInProgress(false)
        store.setConsecutiveEarlyCrashes(0)
        store.setAutoHealedBurst(false)
    }

    private fun detectColdBootstrapReason(
        cacheDir: File,
        currentEnv: BootstrapEnvFingerprint,
    ): String? {
        val stored = store.readStamp() ?: return "first_install"
        return when {
            stored.schemaVersion != currentEnv.schemaVersion -> "schema_changed"
            stored.versionCode != currentEnv.versionCode -> "version_changed"
            stored.lastUpdateTime != currentEnv.lastUpdateTime -> "overwrite_install"
            stored.assetFingerprint != currentEnv.assetFingerprint -> "assets_changed"
            stored.buildFingerprint != currentEnv.buildFingerprint -> "os_build_changed"
            !File(cacheDir, TIER2_CACHE_SENTINEL_NAME).isFile -> "cache_sentinel_missing"
            else -> null
        }
    }

    private fun pruneTier2Caches(cacheDir: File) {
        val imageCacheDir = File(cacheDir, IMAGE_CACHE_DIR_NAME)
        deleteTier2Entry(imageCacheDir, "image_cache")

        val aspectEntries = runCatching {
            cacheDir.listFiles { entry ->
                IMAGE_ASPECT_PREFIXES.any { prefix -> entry.name.startsWith(prefix) }
            }.orEmpty()
        }.onFailure { error ->
            MineLog.w(TAG, "枚举 cacheDir 中的 markdown_image_aspects* / image_aspect* 缓存失败", error)
        }.getOrDefault(emptyArray())
        for (entry in aspectEntries) {
            deleteTier2Entry(entry, entry.name)
        }

        val sentinel = File(cacheDir, TIER2_CACHE_SENTINEL_NAME)
        deleteTier2Entry(sentinel, TIER2_CACHE_SENTINEL_NAME)
    }

    private fun deleteTier2Entry(target: File, label: String) {
        runCatching {
            if (!deleteTreeNoFollow(target)) {
                MineLog.w(TAG, "清理 Tier-2 缓存条目未完全成功：$label")
            }
        }.onFailure { error ->
            MineLog.w(TAG, "清理 Tier-2 缓存条目异常：$label", error)
        }
    }

    companion object {
        private const val TAG = "ColdStartBootstrap"
        private const val CRASH_LOOP_SELF_HEAL_THRESHOLD = 2
        private const val CRASH_LOOP_FALLBACK_THRESHOLD = 3
        private const val MAX_EXIT_REASONS_QUERY = 10
        private const val REASON_CRASH_LOOP_PRUNED = "crash_loop_pruned"
        private const val IMAGE_CACHE_DIR_NAME = "image_cache"
        private val IMAGE_ASPECT_PREFIXES = listOf("markdown_image_aspects", "image_aspect")

        const val BOOTSTRAP_SCHEMA_VERSION = com.mine.mio.infra.BOOTSTRAP_SCHEMA_VERSION
        const val TIER2_CACHE_SENTINEL_NAME = com.mine.mio.infra.TIER2_CACHE_SENTINEL_NAME
        const val WARM_SPLASH_MAX_MS = com.mine.mio.infra.WARM_SPLASH_MAX_MS
        const val COLD_SPLASH_MAX_MS = com.mine.mio.infra.COLD_SPLASH_MAX_MS
        const val STABILITY_WINDOW_MS = com.mine.mio.infra.STABILITY_WINDOW_MS
        const val BOOTSTRAP_PREFS_NAME = com.mine.mio.infra.BOOTSTRAP_PREFS_NAME

        fun detectConfirmedEarlyCrash(
            app: Application,
            store: ColdStartBootstrapStore,
        ): Boolean {
            val supportsExitReasons = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
            val historicalExits = if (supportsExitReasons) {
                runCatching {
                    val am = app.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
                    am?.getHistoricalProcessExitReasons(app.packageName, 0, MAX_EXIT_REASONS_QUERY)
                        ?.map { info ->
                            ProcessExitSample(
                                processName = info.processName,
                                reason = info.reason,
                                timestampMs = info.timestamp,
                            )
                        }
                        .orEmpty()
                }.onFailure { error ->
                    MineLog.w(TAG, "读取历史进程退出原因失败", error)
                }.getOrDefault(emptyList())
            } else {
                emptyList()
            }
            return evaluateConfirmedEarlyCrash(
                store = store,
                mainProcessName = app.packageName,
                supportsExitReasons = supportsExitReasons,
                historicalExits = historicalExits,
            )
        }

        internal fun evaluateConfirmedEarlyCrash(
            store: ColdStartBootstrapStore,
            mainProcessName: String,
            supportsExitReasons: Boolean,
            historicalExits: List<ProcessExitSample>,
        ): Boolean {
            val uncaughtCrash = store.consumeUncaughtCrashFlag()
            val bootWasInProgress = store.isBootInProgress()
            if (supportsExitReasons) {
                val mainExit = historicalExits.firstOrNull { it.processName == mainProcessName }
                if (mainExit != null) {
                    val lastRecordedTs = store.lastExitTimestampMs()
                    val isNewerExit = mainExit.timestampMs > lastRecordedTs
                    if (isNewerExit) {
                        store.setLastExitTimestampMs(mainExit.timestampMs)
                    }
                    if (uncaughtCrash) {
                        return true
                    }
                    return bootWasInProgress && isNewerExit && isConfirmedCrashExitReason(mainExit.reason)
                }
                return uncaughtCrash
            }
            return uncaughtCrash || bootWasInProgress
        }

        fun currentEnvFingerprint(context: Context): BootstrapEnvFingerprint {
            val pkgInfo = runCatching {
                val pm = context.packageManager
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0))
                } else {
                    @Suppress("DEPRECATION")
                    pm.getPackageInfo(context.packageName, 0)
                }
            }.onFailure { error ->
                MineLog.w(TAG, "读取应用 PackageInfo 失败", error)
            }.getOrNull()

            val versionCode = when {
                pkgInfo == null -> 0L
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.P -> pkgInfo.longVersionCode
                else -> {
                    @Suppress("DEPRECATION")
                    pkgInfo.versionCode.toLong()
                }
            }
            val lastUpdateTime = pkgInfo?.lastUpdateTime ?: 0L
            return BootstrapEnvFingerprint(
                schemaVersion = BOOTSTRAP_SCHEMA_VERSION,
                versionCode = versionCode,
                lastUpdateTime = lastUpdateTime,
                assetFingerprint = BrandIconResolver.assetFingerprint,
                buildFingerprint = Build.FINGERPRINT.orEmpty(),
            )
        }

        @SuppressLint("InlinedApi")
        internal fun isConfirmedCrashExitReason(reason: Int): Boolean =
            reason == ApplicationExitInfo.REASON_CRASH ||
                reason == ApplicationExitInfo.REASON_CRASH_NATIVE ||
                reason == ApplicationExitInfo.REASON_ANR
    }
}

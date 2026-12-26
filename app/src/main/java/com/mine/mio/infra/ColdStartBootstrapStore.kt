package com.mine.mio.infra

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences

/**
 * 冷启动环境指纹（持久化于 Tier-1 SharedPreferences，不随 cacheDir 清理而丢失）。
 * 任一字段变化（含同 versionCode 的覆盖安装导致 lastUpdateTime 变化）都会触发受控冷启动引导。
 */
data class BootstrapEnvFingerprint(
    val schemaVersion: Int,
    val versionCode: Long,
    val lastUpdateTime: Long,
    val assetFingerprint: String,
    val buildFingerprint: String,
)

/**
 * 冷启动引导印记与崩溃看门狗状态存储抽象（便于 JVM 单测使用内存假实现）。
 */
interface ColdStartBootstrapStore {
    fun readStamp(): BootstrapEnvFingerprint?
    fun writeStamp(env: BootstrapEnvFingerprint)
    fun clearStamp()

    fun isBootInProgress(): Boolean
    fun setBootInProgress(inProgress: Boolean)

    fun consecutiveEarlyCrashes(): Int
    fun setConsecutiveEarlyCrashes(count: Int)

    fun isAutoHealedBurst(): Boolean
    fun setAutoHealedBurst(healed: Boolean)

    fun consumeUncaughtCrashFlag(): Boolean

    fun lastExitTimestampMs(): Long
    fun setLastExitTimestampMs(timestampMs: Long)
}

/**
 * Tier-1 `SharedPreferences("mio_bootstrap_stamp", MODE_PRIVATE)` 持久化实现。
 * 崩溃看门狗状态采用同步 `commit()` 落盘，避免进程在启动早期异常退出时丢状态。
 */
class SharedPreferencesBootstrapStore(context: Context) : ColdStartBootstrapStore {

    private val appContext: Context = context.applicationContext
    private val prefs: SharedPreferences by lazy {
        appContext.getSharedPreferences(BOOTSTRAP_PREFS_NAME, Context.MODE_PRIVATE)
    }

    override fun readStamp(): BootstrapEnvFingerprint? {
        if (!prefs.getBoolean(KEY_HAS_STAMP, false)) return null
        return BootstrapEnvFingerprint(
            schemaVersion = prefs.getInt(KEY_SCHEMA_VERSION, 0),
            versionCode = prefs.getLong(KEY_VERSION_CODE, 0L),
            lastUpdateTime = prefs.getLong(KEY_LAST_UPDATE_TIME, 0L),
            assetFingerprint = prefs.getString(KEY_ASSET_FINGERPRINT, "").orEmpty(),
            buildFingerprint = prefs.getString(KEY_BUILD_FINGERPRINT, "").orEmpty(),
        )
    }

    override fun writeStamp(env: BootstrapEnvFingerprint) {
        editSync {
            putBoolean(KEY_HAS_STAMP, true)
            putInt(KEY_SCHEMA_VERSION, env.schemaVersion)
            putLong(KEY_VERSION_CODE, env.versionCode)
            putLong(KEY_LAST_UPDATE_TIME, env.lastUpdateTime)
            putString(KEY_ASSET_FINGERPRINT, env.assetFingerprint)
            putString(KEY_BUILD_FINGERPRINT, env.buildFingerprint)
        }
    }

    override fun clearStamp() {
        editSync {
            remove(KEY_HAS_STAMP)
            remove(KEY_SCHEMA_VERSION)
            remove(KEY_VERSION_CODE)
            remove(KEY_LAST_UPDATE_TIME)
            remove(KEY_ASSET_FINGERPRINT)
            remove(KEY_BUILD_FINGERPRINT)
        }
    }

    override fun isBootInProgress(): Boolean = prefs.getBoolean(KEY_BOOT_IN_PROGRESS, false)

    override fun setBootInProgress(inProgress: Boolean) {
        editSync { putBoolean(KEY_BOOT_IN_PROGRESS, inProgress) }
    }

    override fun consecutiveEarlyCrashes(): Int = prefs.getInt(KEY_CONSECUTIVE_EARLY_CRASHES, 0)

    override fun setConsecutiveEarlyCrashes(count: Int) {
        editSync { putInt(KEY_CONSECUTIVE_EARLY_CRASHES, count.coerceAtLeast(0)) }
    }

    override fun isAutoHealedBurst(): Boolean = prefs.getBoolean(KEY_AUTO_HEALED_BURST, false)

    override fun setAutoHealedBurst(healed: Boolean) {
        editSync { putBoolean(KEY_AUTO_HEALED_BURST, healed) }
    }

    override fun consumeUncaughtCrashFlag(): Boolean {
        val flagged = prefs.getBoolean(KEY_UNCAUGHT_EARLY_CRASH, false)
        if (flagged) {
            editSync { putBoolean(KEY_UNCAUGHT_EARLY_CRASH, false) }
        }
        return flagged
    }

    override fun lastExitTimestampMs(): Long = prefs.getLong(KEY_LAST_EXIT_TIMESTAMP_MS, 0L)

    override fun setLastExitTimestampMs(timestampMs: Long) {
        editSync { putLong(KEY_LAST_EXIT_TIMESTAMP_MS, timestampMs) }
    }

    // 崩溃看门狗状态必须在返回前同步落盘，避免启动期原生/未捕获崩溃导致异步 apply 丢失
    @SuppressLint("ApplySharedPref")
    private fun editSync(block: SharedPreferences.Editor.() -> Unit) {
        prefs.edit().apply(block).commit()
    }

    private companion object {
        const val KEY_HAS_STAMP = "has_stamp"
        const val KEY_SCHEMA_VERSION = "schema_version"
        const val KEY_VERSION_CODE = "version_code"
        const val KEY_LAST_UPDATE_TIME = "last_update_time"
        const val KEY_ASSET_FINGERPRINT = "asset_fingerprint"
        const val KEY_BUILD_FINGERPRINT = "build_fingerprint"
        const val KEY_BOOT_IN_PROGRESS = "boot_in_progress"
        const val KEY_CONSECUTIVE_EARLY_CRASHES = "consecutive_early_crashes"
        const val KEY_AUTO_HEALED_BURST = "auto_healed_burst"
        const val KEY_LAST_EXIT_TIMESTAMP_MS = "last_exit_timestamp_ms"
    }
}

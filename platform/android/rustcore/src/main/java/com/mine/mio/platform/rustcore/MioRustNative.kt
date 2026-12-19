package com.mine.mio.platform.rustcore

import androidx.annotation.Keep
import com.mine.mio.core.model.log.MineLog
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class RustServerStartResult(
    val ok: Boolean,
    val handle: Long = 0L,
    val baseUrl: String = "",
    val token: String = "",
    val port: Int = 0,
    val nodeId: String = "",
    val nodeName: String = "",
    val error: String? = null,
)

/**
 * Rust `libmio_ffi.so` 的 Android JNI 薄入口。
 *
 * 对应 Rust 符号位于 `core-rs/crates/mio-ffi/src/android_jni.rs`。
 */
@Keep
object MioRustNative {
    private const val TAG = "MioRustNative"
    private val json = Json { ignoreUnknownKeys = true }

    @Volatile
    private var loaded = false

    @Volatile
    private var loadError: Throwable? = null

    fun ensureLoaded(): Result<Unit> {
        if (loaded) return Result.success(Unit)
        synchronized(this) {
            if (loaded) return Result.success(Unit)
            return runCatching {
                System.loadLibrary("mio_ffi")
                loaded = true
                loadError = null
            }.onFailure { err ->
                loadError = err
                MineLog.e(TAG, "加载 libmio_ffi.so 失败：${err.message}", err)
            }
        }
    }

    fun isAvailable(): Boolean = ensureLoaded().isSuccess

    fun lastLoadError(): Throwable? = loadError

    fun protocolVersion(): Int {
        ensureLoaded().getOrThrow()
        return nativeProtocolVersion()
    }

    fun startServer(
        dataDir: String,
        databasesDir: String? = null,
        nodeName: String? = null,
        explicitToken: String? = null,
        host: String = "127.0.0.1",
        port: Int = 0,
        bridge: AndroidRustHostBridge? = null,
    ): RustServerStartResult {
        ensureLoaded().getOrThrow()
        val raw = nativeStartServer(dataDir, databasesDir, nodeName, explicitToken, host, port, bridge)
        return decodeStartServerResult(raw)
    }

    internal fun decodeStartServerResult(raw: String?): RustServerStartResult {
        if (raw == null) {
            MineLog.e(TAG, "Rust nativeStartServer returned null")
            return RustServerStartResult(ok = false, error = "Rust nativeStartServer returned null")
        }
        if (raw.isBlank()) {
            MineLog.e(TAG, "Rust nativeStartServer returned blank JSON")
            return RustServerStartResult(ok = false, error = "Rust nativeStartServer returned blank JSON")
        }
        return try {
            json.decodeFromString<RustServerStartResult>(raw)
        } catch (err: Exception) {
            val detail = err.message ?: err.javaClass.simpleName
            MineLog.e(TAG, "Rust nativeStartServer returned invalid JSON: $detail", err)
            RustServerStartResult(ok = false, error = "Rust nativeStartServer returned invalid JSON: $detail")
        }
    }

    fun stopServer(handle: Long) {
        if (handle <= 0L || !loaded) return
        nativeStopServer(handle)
    }

    fun trimMemory(handle: Long, aggressive: Boolean) {
        if (handle <= 0L || !loaded) return
        runCatching { nativeTrimMemory(handle, aggressive) }
            .onFailure { MineLog.w(TAG, "Rust 内核内存收缩调用忽略：${it.message}") }
    }

    @JvmStatic
    private external fun nativeProtocolVersion(): Int

    @JvmStatic
    private external fun nativeStartServer(
        dataDir: String,
        databasesDir: String?,
        nodeName: String?,
        explicitToken: String?,
        host: String?,
        port: Int,
        bridge: Any?,
    ): String?

    @JvmStatic
    private external fun nativeStopServer(handle: Long)

    @JvmStatic
    private external fun nativeTrimMemory(handle: Long, aggressive: Boolean)
}

package com.mine.mio.platform.rustcore

import com.mine.mio.core.model.log.MineLog
import java.io.File

/**
 * Android 宿主机同进程 Rust 内核运行时管理器：
 * - 单例锁保护启停，避免重复启动/句柄泄漏；
 * - 启动后将完整的 `/api/v1` 与 SSE 暴露在 `127.0.0.1:<port>`（或局域网 `0.0.0.0:<port>`），
 *   可直接被 `BackendRouter` 回环接入，UI 与全部业务层零改动。
 */
class RustEmbeddedRuntime {
    private val lock = Any()

    @Volatile
    private var activeHandle: Long = 0L

    @Volatile
    var currentInfo: RustServerStartResult? = null
        private set

    val isRunning: Boolean
        get() = activeHandle > 0L

    fun start(
        dataDir: File,
        databasesDir: File? = null,
        nodeName: String = "Mio Android (Rust)",
        explicitToken: String? = null,
        host: String = "127.0.0.1",
        port: Int = 0,
        bridge: AndroidRustHostBridge? = null,
    ): Result<RustServerStartResult> = synchronized(lock) {
        if (activeHandle > 0L) {
            currentInfo?.let { return Result.success(it) }
        }
        runCatching {
            dataDir.mkdirs()
            databasesDir?.mkdirs()
            val res = MioRustNative.startServer(
                dataDir = dataDir.absolutePath,
                databasesDir = databasesDir?.absolutePath,
                nodeName = nodeName,
                explicitToken = explicitToken,
                host = host,
                port = port,
                bridge = bridge,
            )
            if (!res.ok || res.handle <= 0L) {
                error(res.error ?: "Rust 内核启动失败（未知错误）")
            }
            activeHandle = res.handle
            currentInfo = res
            MineLog.w(TAG, "Rust 内核已启动：${res.baseUrl} (node=${res.nodeName})")
            res
        }
    }

    fun trimMemory(aggressive: Boolean) = synchronized(lock) {
        val h = activeHandle
        if (h > 0L) {
            MioRustNative.trimMemory(h, aggressive)
        }
    }

    fun stop() = synchronized(lock) {
        val h = activeHandle
        activeHandle = 0L
        currentInfo = null
        if (h > 0L) {
            runCatching { MioRustNative.stopServer(h) }
                .onFailure { MineLog.w(TAG, "停止 Rust 内核异常：${it.message}", it) }
        }
    }

    private companion object {
        const val TAG = "RustEmbeddedRuntime"
    }
}

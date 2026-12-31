package com.mine.mio.core.container.android

import com.mine.mio.core.domain.privilege.AdbShellExecutor
import com.mine.mio.core.container.env.RootCommandGuard
import com.mine.mio.core.container.env.ShellBackend
import com.mine.mio.core.container.env.ShellExecRequest
import com.mine.mio.core.container.runtime.ShellResult
import com.mine.mio.core.container.runtime.ContainerShellException
import com.mine.mio.core.container.process.ShellLaunchSpec

// Android ADB（Shizuku UserService，uid=2000）Shell 后端：
// 通过 core:domain 的 AdbShellExecutor 端口桥接 core:mobile 的 MobileAdb，零反向模块依赖。
class AdbShellBackend(
    private val adb: AdbShellExecutor,
) : ShellBackend {

    override val id: String = "android_adb"
    override val shellDisplayName: String
        get() = if (adb.isRootUid) "Shizuku (root)" else "Shizuku ADB"
    override val supportsContainer: Boolean = false

    override fun isAvailable(envId: String): Boolean = adb.ready

    // Shizuku 执行走跨进程 Binder，不产生本进程子进程；返回 null 让 ShellTool 走单发 execute 路径。
    override fun prepareLaunch(request: ShellExecRequest): ShellLaunchSpec? = null

    override suspend fun execute(request: ShellExecRequest): ShellResult {
        if (!adb.ready) {
            throw ContainerShellException("ADB（Shizuku）未就绪：请安装并启动 Shizuku 后授予 Mio 权限。")
        }
        if (adb.isRootUid) {
            RootCommandGuard.blockReason(request.command)?.let { throw ContainerShellException(it) }
        }
        val started = System.currentTimeMillis()
        val cwd = request.cwd.trim().ifBlank { request.workspaceDir.absolutePath }
        val outcome = adb.exec(
            command = request.command,
            cwd = cwd,
            timeoutMs = request.timeoutMs,
        )
        return ShellResult(
            exit = outcome.exitCode,
            output = outcome.output,
            truncated = false,
            timedOut = outcome.timedOut,
            elapsedMs = System.currentTimeMillis() - started,
            mode = MODE_ADB,
        )
    }

    companion object {
        const val MODE_ADB = "android_adb"
    }
}

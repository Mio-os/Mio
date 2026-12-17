package com.mine.mio.core.workenv.env

import java.io.File

// 桌面/服务器二进制定位器（零 OS 字符串硬编码）：
// 优先查可选内置 binDir，其次扫系统 PATH；候选扩展名与可执行判定统一委托 PlatformWorkEnvProfile 声明式策略槽。
class SystemPathBinaryLocator(
    private val bundledBinDir: File? = null,
    private val pathEnvProvider: () -> String = { System.getenv("PATH").orEmpty() },
    private val platformProfile: PlatformWorkEnvProfile = PlatformWorkEnvProfile.forCurrentHost(),
    private val pathExtProvider: () -> String = { System.getenv("PATHEXT") ?: ".EXE;.CMD;.BAT;.COM" },
) : HostBinaryLocator {

    // 兼容历史显式 isWindows 构造签名，内部统一映射至 PlatformWorkEnvProfile 策略槽
    constructor(
        bundledBinDir: File? = null,
        pathEnvProvider: () -> String = { System.getenv("PATH").orEmpty() },
        isWindows: Boolean,
        pathExtProvider: () -> String = { System.getenv("PATHEXT") ?: ".EXE;.CMD;.BAT;.COM" },
    ) : this(
        bundledBinDir = bundledBinDir,
        pathEnvProvider = pathEnvProvider,
        platformProfile = if (isWindows) PlatformWorkEnvProfile.windows() else PlatformWorkEnvProfile.posix(),
        pathExtProvider = pathExtProvider,
    )

    override fun locate(tool: String): File? {
        val clean = tool.trim()
        if (clean.isEmpty()) return null
        val names = platformProfile.candidateBinaryNames(clean, pathExtProvider())
        bundledBinDir?.let { dir -> findInDir(dir, names)?.let { return it } }
        val dirs = pathEnvProvider()
            .split(File.pathSeparatorChar)
            .map { it.trim().trim('"') }
            .filter { it.isNotEmpty() }
            .map(::File)
        for (dir in dirs) {
            findInDir(dir, names)?.let { return it }
        }
        return null
    }

    private fun findInDir(dir: File, names: List<String>): File? {
        if (!dir.isDirectory) return null
        for (name in names) {
            val file = File(dir, name)
            if (platformProfile.isExecutableBinary(file)) return file
        }
        return null
    }
}

package com.mine.mio.core.workenv.env

import java.io.File

// 桌面/服务器二进制定位器（Linux / Windows）：优先查可选内置 binDir，其次扫系统 PATH（Windows 自动补 PATHEXT）
class SystemPathBinaryLocator(
    private val bundledBinDir: File? = null,
    private val pathEnvProvider: () -> String = { System.getenv("PATH").orEmpty() },
    private val isWindows: Boolean = System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true),
    private val pathExtProvider: () -> String = { System.getenv("PATHEXT") ?: ".EXE;.CMD;.BAT;.COM" },
) : HostBinaryLocator {

    override fun locate(tool: String): File? {
        val clean = tool.trim()
        if (clean.isEmpty()) return null
        val names = candidateNames(clean)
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

    private fun candidateNames(tool: String): List<String> {
        if (!isWindows) return listOf(tool)
        val hasExt = '.' in tool.substringAfterLast('/').substringAfterLast('\\')
        if (hasExt) return listOf(tool)
        val exts = pathExtProvider()
            .split(';')
            .map { it.trim().lowercase() }
            .filter { it.startsWith(".") }
            .ifEmpty { listOf(".exe", ".cmd", ".bat") }
        return exts.map { "$tool$it" } + tool
    }

    private fun findInDir(dir: File, names: List<String>): File? {
        if (!dir.isDirectory) return null
        for (name in names) {
            val file = File(dir, name)
            if (file.isFile && (isWindows || file.canExecute())) return file
        }
        return null
    }
}

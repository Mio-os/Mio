package com.mine.mio.core.model

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes

/**
 * 跨平台符号链接与 Windows NTFS 目录联接（reparse point）判定：
 * 同时识别 POSIX symlink（`isSymbolicLink`）与 Windows Junction/重解析点（`isOther`），
 * 严禁遍历或递归删除穿透到外部真实目录。
 */
fun isSymlinkOrReparsePoint(path: Path): Boolean = try {
    val attrs = Files.readAttributes(path, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
    attrs.isSymbolicLink || attrs.isOther
} catch (_: Exception) {
    Files.isSymbolicLink(path)
}

/**
 * 不跟随符号链接/NTFS 目录联接的递归删除（替代 Kotlin 标准库 `File.deleteRecursively()`）：
 * - 遇到符号链接或目录联接仅解除链接本身，绝不进入目标目录删外部文件；
 * - 目标已不存在时幂等返回 `true`。
 */
fun deleteTreeNoFollow(target: File): Boolean {
    val path = target.toPath()
    if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) return true
    if (isSymlinkOrReparsePoint(path)) {
        return runCatching { Files.deleteIfExists(path) }.getOrDefault(false)
    }
    var allOk = true
    if (target.isDirectory) {
        val children = target.listFiles()
        if (children != null) {
            for (child in children) {
                if (!deleteTreeNoFollow(child)) allOk = false
            }
        }
    }
    return runCatching { Files.deleteIfExists(path) }.getOrDefault(false) && allOk
}

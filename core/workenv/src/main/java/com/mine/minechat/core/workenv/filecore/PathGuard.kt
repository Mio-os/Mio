package com.mine.minechat.core.workenv.filecore

import java.io.File

// 路径守卫：一切「相对路径 → 真实文件」的解析唯一落点。
// 拒空串/绝对路径；canonical 前缀包含校验，防 ../ 逃逸、symlink 逃逸与同前缀兄弟目录欺骗；
// 返回 null = 非法/越界，不抛异常。
object PathGuard {

    // Only entries beneath the trusted mount belong to the operation, even when the mount has an alias.
    internal fun firstLink(root: File, relative: String): String? {
        val base = root.toPath()
        var current = base
        for (segment in relative.split('/')) {
            current = current.resolve(segment)
            if (java.nio.file.Files.isSymbolicLink(current)) return base.relativize(current).toString().replace(File.separatorChar, '/')
        }
        return null
    }

    // 相对路径 → 根内真实文件；非法/越界 = null
    fun resolve(root: File, relPath: String): File? {
        val normalized = relPath.trim().replace('\\', '/')
        if (normalized.isEmpty()) return null
        if (normalized.startsWith("/")) return null
        val rootCanon = root.canonicalFile
        val target = File(rootCanon, normalized).canonicalFile
        return if (isInside(rootCanon, target)) target else null
    }

    // 根自身也算「内」（== 分支），供调用方对已 canonical 的两个 File 直接复用判定
    fun isInside(rootCanon: File, targetCanon: File): Boolean {
        val rootPath = rootCanon.path
        val targetPath = targetCanon.path
        return targetPath == rootPath || targetPath.startsWith(rootPath + File.separator)
    }

    // 真实文件 → 相对根的 / 分隔路径（列表/搜索结果统一寻址；须为根内文件）
    fun relativeTo(root: File, file: File): String =
        file.canonicalFile.relativeTo(root.canonicalFile).path.replace(File.separatorChar, '/')
}

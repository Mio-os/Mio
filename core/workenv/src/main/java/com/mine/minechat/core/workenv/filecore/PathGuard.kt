package com.mine.minechat.core.workenv.filecore

import java.io.File

/**
 * 路径守卫（方案 D6/D8 的唯一落点）：一切「相对路径 → 真实文件」的解析都必须过这里。
 *
 * 规则：
 * - 拒绝空串（工具层要访问根目录时直接用根 [File]，不经本守卫）；
 * - 拒绝绝对路径（`\` 先归一为 `/`，再判前导 `/`）；
 * - canonical 化后做**前缀包含**校验：目标必须 == 根，或以「根 + 分隔符」开头——
 *   同时防 `../` 逃逸、符号链接逃逸（canonical 解链）与**同前缀兄弟目录欺骗**
 *   （`/root-evil` 不以 `/root/` 开头，裸 startsWith(rootPath) 会放行）。
 *
 * 返回 null = 非法/越界，**不抛异常**；可读错误文本归调用方拼。
 */
object PathGuard {

    /** 相对路径 → 根内真实文件；非法/越界 = null。 */
    fun resolve(root: File, relPath: String): File? {
        val normalized = relPath.trim().replace('\\', '/')
        if (normalized.isEmpty()) return null
        if (normalized.startsWith("/")) return null
        val rootCanon = root.canonicalFile
        val target = File(rootCanon, normalized).canonicalFile
        return if (isInside(rootCanon, target)) target else null
    }

    /** 根自身也算「内」（== 分支），供调用方对已 canonical 的两个 File 直接复用判定。 */
    fun isInside(rootCanon: File, targetCanon: File): Boolean {
        val rootPath = rootCanon.path
        val targetPath = targetCanon.path
        return targetPath == rootPath || targetPath.startsWith(rootPath + File.separator)
    }

    /** 真实文件 → 相对根的 `/` 分隔路径（列表/搜索结果统一寻址；须为根内文件）。 */
    fun relativeTo(root: File, file: File): String =
        file.canonicalFile.relativeTo(root.canonicalFile).path.replace(File.separatorChar, '/')
}

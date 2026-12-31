package com.mine.mio.core.container.runtime

import com.mine.mio.core.container.env.HostBinaryLocator
import java.io.File
import java.nio.file.Files
import java.nio.file.Paths

// 宿主工具 farm：bin/ 内维护 rg 符号链接指向宿主二进制，
// bind 进容器 /opt/mcbin 后容器内直接可用；幂等，清理目录内已退役旧链，单链接失败不抛。
class HostBinFarm(
    private val binDir: File,
    private val locator: HostBinaryLocator,
    // 建链缝（默认 NIO createSymbolicLink，纯 JVM 与 Android API 26+ 均可用；Android 也可注入 Os.symlink）
    private val symlinker: (target: String, link: String) -> Unit = { t, l ->
        Files.createSymbolicLink(Paths.get(l), Paths.get(t))
    },
) {

    // 确保链接就位并清掉已退役旧链；返回成功就位的链接名列表（缺谁跳谁）
    fun ensure(): List<String> {
        binDir.mkdirs()
        binDir.listFiles()?.forEach { entry ->
            if (entry.name !in LINK_NAMES) entry.delete()
        }
        return LINK_NAMES.mapNotNull { name -> ensureOne(name) }
    }

    private fun ensureOne(name: String): String? {
        val target = locator.locate(name) ?: return null
        val link = File(binDir, name)
        return try {
            if (isLinkTo(link, target)) return name
            link.delete()
            symlinker(target.absolutePath, link.absolutePath)
            name
        } catch (e: Exception) {
            null
        }
    }

    // 既有符号链接且目标逐字一致 = 已就位（否则走删建）
    private fun isLinkTo(link: File, target: File): Boolean = try {
        Files.readSymbolicLink(link.toPath()).toString() == target.absolutePath
    } catch (e: Exception) {
        false
    }

    private companion object {
        val LINK_NAMES = listOf("rg")
    }
}

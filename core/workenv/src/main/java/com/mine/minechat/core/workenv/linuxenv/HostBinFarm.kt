package com.mine.minechat.core.workenv.linuxenv

import android.system.Os
import com.mine.minechat.core.workenv.probe.BinaryLocator
import java.io.File
import java.nio.file.Files

/**
 * 宿主工具 farm（M2-D9）：`bin/` 内确保 `busybox` / `rg` / `jq` 三符号链接（绝对目标 =
 * nativeLibraryDir 伪装 .so；farm 身份 bind 进容器 `/opt/mcbin` 后容器内直接可用，宿主侧探测同用）。
 * 链接形态 = M1 CapabilityProbe 铁律（busybox 以 argv[0] basename 解析 applet，伪装名直接 exec 必 127）。
 * 幂等：既有链接目标一致不动；指向错/实体残件 → 删了重建；二进制缺席 → 跳过不阻塞；
 * 单链接失败不抛（容器内少一件工具而已，rg/jq 缺席只影响便利不影响正确性）。
 */
class HostBinFarm(
    private val binDir: File,
    private val locator: BinaryLocator,
    /** 建链缝（JVM 单测注入假实现；真机 = Os.symlink）。 */
    private val symlinker: (target: String, link: String) -> Unit = { t, l -> Os.symlink(t, l) },
) {

    /** 确保三链接；返回成功就位的链接名列表（缺谁跳谁，供日志/诊断）。 */
    fun ensure(): List<String> {
        binDir.mkdirs()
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

    /** 既有符号链接且目标逐字一致 = 已就位（读链失败/实体文件 =  false → 走删建）。 */
    private fun isLinkTo(link: File, target: File): Boolean = try {
        Files.readSymbolicLink(link.toPath()).toString() == target.absolutePath
    } catch (e: Exception) {
        false
    }

    private companion object {
        val LINK_NAMES = listOf("busybox", "rg", "jq")
    }
}

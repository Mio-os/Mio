package com.mine.minechat.core.workenv.store

import com.mine.minechat.core.workenv.filecore.PathGuard
import com.mine.minechat.core.workenv.filecore.WorkEnvFileException
import com.mine.minechat.core.workenv.filecore.WorkEnvLimits
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * 整包导出（方案 D13）：`files/` 子树 → zip 字节（内存态，SAF 两段式由 feature 侧写回）。
 * 先量体量再打包，超 [WorkEnvLimits.EXPORT_MAX_BYTES] 直接拒绝（不做半截包）；
 * 空目录也进包（`/` 结尾条目），解包侧目录结构原样还原。
 */
object ZipExporter {

    /** @throws WorkEnvFileException 超限/根不存在/IO 失败（消息可读）。 */
    fun export(filesRoot: File): ByteArray {
        if (!filesRoot.isDirectory) throw WorkEnvFileException("工作区文件目录不存在")
        val total = filesRoot.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        if (total > WorkEnvLimits.EXPORT_MAX_BYTES) {
            throw WorkEnvFileException(
                "导出超限：文件共 $total 字节，超过上限 ${WorkEnvLimits.EXPORT_MAX_BYTES} 字节"
            )
        }
        val out = ByteArrayOutputStream()
        try {
            ZipOutputStream(out).use { zip ->
                for (file in filesRoot.walkTopDown()) {
                    if (file.canonicalFile == filesRoot.canonicalFile) continue
                    val rel = PathGuard.relativeTo(filesRoot, file)
                    if (file.isDirectory) {
                        zip.putNextEntry(ZipEntry("$rel/"))
                        zip.closeEntry()
                    } else {
                        zip.putNextEntry(ZipEntry(rel))
                        file.inputStream().use { it.copyTo(zip) }
                        zip.closeEntry()
                    }
                }
            }
        } catch (e: WorkEnvFileException) {
            throw e
        } catch (e: Exception) {
            throw WorkEnvFileException("导出失败: ${e.message ?: e.javaClass.simpleName}")
        }
        return out.toByteArray()
    }
}

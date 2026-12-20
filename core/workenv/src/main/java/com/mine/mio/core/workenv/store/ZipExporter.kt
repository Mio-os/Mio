package com.mine.mio.core.workenv.store

import com.mine.mio.core.workenv.filecore.PathGuard
import com.mine.mio.core.workenv.filecore.WorkEnvFileException
import com.mine.mio.core.workenv.filecore.WorkEnvLimits
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

// 整包导出：files/ 子树 → zip 字节（内存态）。不跟随符号链接防目录逃逸与循环软链；
// 先量体量再打包并在流式复制中持续校对剩余配额，超限直接拒绝；空目录也进包，解包侧目录结构原样还原。
object ZipExporter {
    private const val MAX_EXPORT_DEPTH = 64
    private const val MAX_EXPORT_ENTRIES = 10_000

    // 超限/根不存在/IO 失败抛可读异常
    fun export(filesRoot: File): ByteArray {
        if (!filesRoot.isDirectory) throw WorkEnvFileException("工作区文件目录不存在")
        val rootCanon = filesRoot.canonicalFile
        val entries = ArrayList<Pair<File, String>>()
        var total = 0L

        fun collect(dir: File, depth: Int) {
            if (depth > MAX_EXPORT_DEPTH) {
                throw WorkEnvFileException("导出失败：目录嵌套超过上限（>$MAX_EXPORT_DEPTH 层）")
            }
            val children = dir.listFiles() ?: return
            children.sortBy { it.name }
            for (child in children) {
                if (com.mine.mio.core.workenv.filecore.FileOps.isSymlinkOrReparsePoint(child.toPath())) continue
                val canon = child.canonicalFile
                if (!PathGuard.isInside(rootCanon, canon)) continue
                if (entries.size >= MAX_EXPORT_ENTRIES) {
                    throw WorkEnvFileException("导出超限：条目数超过上限（$MAX_EXPORT_ENTRIES）")
                }
                val rel = PathGuard.relativeTo(rootCanon, canon)
                if (child.isDirectory) {
                    entries.add(canon to "$rel/")
                    collect(canon, depth + 1)
                } else if (child.isFile) {
                    total += child.length()
                    if (total > WorkEnvLimits.EXPORT_MAX_BYTES) {
                        throw WorkEnvFileException(
                            "导出超限：文件共 $total 字节，超过上限 ${WorkEnvLimits.EXPORT_MAX_BYTES} 字节",
                        )
                    }
                    entries.add(canon to rel)
                }
            }
        }

        collect(rootCanon, 0)
        val out = ByteArrayOutputStream()
        var writtenTotal = 0L
        val buf = ByteArray(16 * 1024)
        try {
            ZipOutputStream(out).use { zip ->
                for ((file, rel) in entries) {
                    if (rel.endsWith("/")) {
                        zip.putNextEntry(ZipEntry(rel))
                        zip.closeEntry()
                    } else {
                        zip.putNextEntry(ZipEntry(rel))
                        file.inputStream().use { input ->
                            while (true) {
                                val read = input.read(buf)
                                if (read < 0) break
                                writtenTotal += read
                                if (writtenTotal > WorkEnvLimits.EXPORT_MAX_BYTES) {
                                    throw WorkEnvFileException(
                                        "导出超限：文件总大小超过上限 ${WorkEnvLimits.EXPORT_MAX_BYTES} 字节",
                                    )
                                }
                                zip.write(buf, 0, read)
                            }
                        }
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

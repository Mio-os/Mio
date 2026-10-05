package com.mine.minechat.core.workenv.filecore

import com.mine.minechat.core.model.WorkEnvFileEntry
import com.mine.minechat.core.model.WorkEnvFileText
import com.mine.minechat.core.model.WorkEnvStats
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * 文件面操作原语（L0 纯 Kotlin 沙箱的执行体）：list / read / write / delete / move / import / stats。
 *
 * 契约：
 * - 一切路径先过 [PathGuard]（root = 工作区 `files/` 子树，天然把 meta.json 挡在外面，方案 D8）；
 * - 失败一律抛 [WorkEnvFileException]（消息即可读中文），**绝不返回半成品状态**：
 *   写 = 临时文件 + 原子替换（中途失败目标原样）；
 * - 限额唯一来源 = [WorkEnvLimits]。
 */
object FileOps {

    /** 列目录：目录优先 + 名称序，[WorkEnvLimits.LIST_MAX_ENTRIES] 截断；relPath 空 = 根。 */
    fun list(root: File, relPath: String): List<WorkEnvFileEntry> {
        val dir = resolveOrThrow(root, relPath)
        if (!dir.exists()) throw WorkEnvFileException("路径不存在: $relPath")
        if (!dir.isDirectory) throw WorkEnvFileException("不是目录: $relPath")
        val children = dir.listFiles() ?: throw WorkEnvFileException("目录不可读: $relPath")
        return children
            .sortedWith(compareBy<File> { !it.isDirectory }.thenBy { it.name.lowercase() })
            .take(WorkEnvLimits.LIST_MAX_ENTRIES)
            .map { toEntry(root, it) }
    }

    /** 读文本：超 [maxBytes] 头部截断（truncated=true，totalBytes 报全量）。 */
    fun readText(root: File, relPath: String, maxBytes: Int = WorkEnvLimits.READ_MAX_BYTES): WorkEnvFileText {
        val file = resolveOrThrow(root, relPath)
        if (!file.exists()) throw WorkEnvFileException("文件不存在: $relPath")
        if (!file.isFile) throw WorkEnvFileException("不是文件: $relPath")
        val total = file.length()
        if (total <= maxBytes) {
            return WorkEnvFileText(text = file.readText(), truncated = false, totalBytes = total)
        }
        val head = file.inputStream().use { readUpTo(it, maxBytes) }
        return WorkEnvFileText(text = String(head, Charsets.UTF_8), truncated = true, totalBytes = total)
    }

    /** 写文本：自动建父目录；超 [WorkEnvLimits.WRITE_MAX_BYTES] 拒绝；临时文件 + 原子替换。 */
    fun write(root: File, relPath: String, content: String) {
        val bytes = content.toByteArray(Charsets.UTF_8)
        if (bytes.size > WorkEnvLimits.WRITE_MAX_BYTES) {
            throw WorkEnvFileException(
                "内容过大：${bytes.size} 字节，超过上限 ${WorkEnvLimits.WRITE_MAX_BYTES} 字节，请拆分写入"
            )
        }
        val target = resolveOrThrow(root, relPath)
        if (target.exists() && target.isDirectory) throw WorkEnvFileException("目标是目录，不能写为文件: $relPath")
        target.parentFile?.mkdirs()
        val temp = File(target.parentFile, "${target.name}.tmp-${System.nanoTime()}")
        try {
            temp.writeBytes(bytes)
            Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } catch (e: Exception) {
            temp.delete()
            throw WorkEnvFileException("写入失败: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    /** 删文件或目录（递归）；返回删除条目数（目录 = 其下文件+子目录+自身）；拒绝删根。 */
    fun delete(root: File, relPath: String): Int {
        val target = resolveOrThrow(root, relPath)
        if (target.canonicalFile == root.canonicalFile) throw WorkEnvFileException("不能删除工作区根目录")
        if (!target.exists()) throw WorkEnvFileException("路径不存在: $relPath")
        return if (target.isDirectory) {
            val count = target.walkBottomUp().count { it.delete() }
            count
        } else {
            if (!target.delete()) throw WorkEnvFileException("删除失败: $relPath")
            1
        }
    }

    /** 移动/重命名：目标已存在拒绝（防误覆盖）；自动建目标父目录；拒绝搬动根本身。 */
    fun move(root: File, source: String, destination: String) {
        val src = resolveOrThrow(root, source)
        val dst = resolveOrThrow(root, destination)
        val rootCanon = root.canonicalFile
        if (src.canonicalFile == rootCanon || dst.canonicalFile == rootCanon) {
            throw WorkEnvFileException("不能移动工作区根目录")
        }
        if (src.canonicalFile == dst.canonicalFile) throw WorkEnvFileException("源与目标相同")
        if (!src.exists()) throw WorkEnvFileException("源不存在: $source")
        if (dst.exists()) throw WorkEnvFileException("目标已存在（不覆盖）: $destination")
        dst.parentFile?.mkdirs()
        try {
            Files.move(src.toPath(), dst.toPath())
        } catch (e: Exception) {
            // 同树内 rename 失败罕见（跨挂载点等）；目录退化为递归复制+删源，文件退化为复制
            if (src.isDirectory) {
                if (!src.copyRecursively(dst, overwrite = false)) {
                    dst.deleteRecursively()
                    throw WorkEnvFileException("移动失败: ${e.message ?: e.javaClass.simpleName}")
                }
                src.deleteRecursively()
            } else {
                try {
                    src.copyTo(dst, overwrite = false)
                    src.delete()
                } catch (e2: Exception) {
                    throw WorkEnvFileException("移动失败: ${e2.message ?: e2.javaClass.simpleName}")
                }
            }
        }
    }

    /**
     * 用户侧导入落位（SAF 字节 → 工作区内新文件）：名称消毒取 basename、同名自动 ` (n)` 后缀、
     * 超 [WorkEnvLimits.IMPORT_MAX_BYTES] 拒绝。返回实际落位的相对路径。
     */
    fun importBytes(root: File, relDir: String, name: String, bytes: ByteArray): String {
        val safeName = File(name).name.trim()
        if (safeName.isEmpty() || safeName == "." || safeName == "..") {
            throw WorkEnvFileException("文件名非法: $name")
        }
        if (bytes.size.toLong() > WorkEnvLimits.IMPORT_MAX_BYTES) {
            throw WorkEnvFileException(
                "文件过大：${bytes.size} 字节，超过导入上限 ${WorkEnvLimits.IMPORT_MAX_BYTES} 字节"
            )
        }
        val dir = if (relDir.isBlank()) root.canonicalFile else resolveOrThrow(root, relDir)
        if (dir.exists() && !dir.isDirectory) throw WorkEnvFileException("目标不是目录: $relDir")
        dir.mkdirs()
        val target = uniqueFile(dir, safeName)
        target.writeBytes(bytes)
        return PathGuard.relativeTo(root, target)
    }

    /** 体量快照：递归实算文件数与字节和（目录不计入 fileCount）。 */
    fun stats(root: File): WorkEnvStats {
        if (!root.isDirectory) return WorkEnvStats(0, 0L)
        var count = 0
        var bytes = 0L
        root.walkTopDown().forEach {
            if (it.isFile) { count++; bytes += it.length() }
        }
        return WorkEnvStats(count, bytes)
    }

    // ---- 内部 ----

    /** 相对路径 → 根内文件；空串 = 根本身；非法/越界抛可读异常。 */
    fun resolveOrThrow(root: File, relPath: String): File {
        val normalized = relPath.trim().replace('\\', '/')
        if (normalized.isEmpty() || normalized == ".") return root.canonicalFile
        return PathGuard.resolve(root, normalized)
            ?: throw WorkEnvFileException("路径非法或越界: $relPath")
    }

    private fun uniqueFile(dir: File, name: String): File {
        val stem = name.substringBeforeLast('.')
        val ext = if (name.contains('.')) name.substringAfterLast('.', "") else ""
        var candidate = File(dir, name)
        var n = 1
        while (candidate.exists()) {
            val suffix = if (ext.isNotEmpty()) "$stem ($n).$ext" else "$stem ($n)"
            candidate = File(dir, suffix)
            n++
        }
        return candidate
    }

    private fun toEntry(root: File, file: File) = WorkEnvFileEntry(
        name = file.name,
        relPath = PathGuard.relativeTo(root, file),
        isDirectory = file.isDirectory,
        sizeBytes = if (file.isFile) file.length() else 0L,
        lastModified = file.lastModified(),
    )

    private fun readUpTo(stream: java.io.InputStream, maxBytes: Int): ByteArray {
        val buffer = ByteArray(maxBytes)
        var offset = 0
        while (offset < buffer.size) {
            val read = stream.read(buffer, offset, buffer.size - offset)
            if (read < 0) break
            offset += read
        }
        return if (offset == buffer.size) buffer else buffer.copyOf(offset)
    }
}

package com.mine.mio.core.container.filecore

import com.mine.mio.core.domain.attachment.filekind.FileClassifier
import com.mine.mio.core.domain.attachment.filekind.FileFormats
import com.mine.mio.core.domain.attachment.filekind.FileKind
import com.mine.mio.core.model.ContainerFileEntry
import com.mine.mio.core.model.ContainerFileText
import com.mine.mio.core.model.ContainerStats
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

// 文件面操作原语：list / read / write / delete / move / import / stats。
// 一切路径先过 PathGuard；失败一律抛可读异常，绝不返回半成品状态（写 = 临时文件 + 原子替换）。
object FileOps {

    // 列目录：目录优先 + 名称序，上限截断；relPath 空 = 根
    fun list(root: File, relPath: String): List<ContainerFileEntry> {
        val dir = resolveOrThrow(root, relPath)
        if (!dir.exists()) throw ContainerFileException("路径不存在: $relPath")
        if (!dir.isDirectory) throw ContainerFileException("不是目录: $relPath")
        val children = dir.listFiles() ?: throw ContainerFileException("目录不可读: $relPath")
        return children
            .sortedWith(compareBy<File> { !it.isDirectory }.thenBy { it.name.lowercase() })
            .take(ContainerLimits.LIST_MAX_ENTRIES)
            .map { toEntry(root, it) }
    }

    // 读文本：超 maxBytes 头部截断（truncated=true，totalBytes 报全量）。
    // 非文本（魔数/扩展名/内容归一化判定）抛可读异常——二进制乱码进上下文比拒绝更有害（2026-11-13 门）
    fun readText(root: File, relPath: String, maxBytes: Int = ContainerLimits.READ_MAX_BYTES): ContainerFileText {
        val file = resolveOrThrow(root, relPath)
        if (!file.exists()) throw ContainerFileException("文件不存在: $relPath")
        if (!file.isFile) throw ContainerFileException("不是文件: $relPath")
        requireTextual(file, relPath)
        val cap = (maxBytes.takeIf { it > 0 } ?: ContainerLimits.READ_MAX_BYTES).coerceAtMost(ContainerLimits.READ_MAX_BYTES)
        val total = file.length()
        if (total <= cap.toLong()) {
            val bytes = file.inputStream().use { readUpTo(it, cap) }
            return ContainerFileText(text = String(bytes, Charsets.UTF_8), truncated = false, totalBytes = total)
        }
        val head = file.inputStream().use { readUpTo(it, cap) }
        return ContainerFileText(text = decodeUtf8TrimmingIncompleteTail(head), truncated = true, totalBytes = total)
    }

    // 按行区间读文本（offset 1 = 第一行；limit 缺省 = 读到 EOF）：逐行扫全文件计总行数，
    // 触发字节帽即立刻停收后续行（绝不跳行导致行号错位），超长单行行内截断并显式计数。
    fun readTextRange(
        root: File,
        relPath: String,
        offset: Int,
        limit: Int,
        maxBytes: Int = ContainerLimits.READ_MAX_BYTES,
        maxLineChars: Int = Int.MAX_VALUE,
    ): TextRange {
        val file = resolveOrThrow(root, relPath)
        if (!file.exists()) throw ContainerFileException("文件不存在: $relPath")
        if (!file.isFile) throw ContainerFileException("不是文件: $relPath")
        requireTextual(file, relPath)
        if (offset < 1) throw ContainerFileException("offset 必须 ≥ 1（1 = 第一行）")
        if (limit < 1) throw ContainerFileException("limit 必须 ≥ 1")
        val lines = mutableListOf<String>()
        var totalLines = 0
        var bytes = 0
        var truncatedByBytes = false
        var stoppedCollecting = false
        var truncatedLongLines = 0
        file.useLines { seq ->
            for (line in seq) {
                totalLines++
                if (totalLines < offset || stoppedCollecting || lines.size >= limit) continue
                val (displayLine, wasLineTruncated) = clampLineChars(line, maxLineChars)
                val lineBytes = displayLine.toByteArray(Charsets.UTF_8).size + 1
                if (bytes + lineBytes > maxBytes) {
                    if (lines.isEmpty()) {
                        val clipped = clipToUtf8Bytes(displayLine, maxBytes.coerceAtLeast(16))
                        lines += "$clipped…（该行超单次读取上限，已按字节截断）"
                        truncatedLongLines++
                    }
                    truncatedByBytes = true
                    stoppedCollecting = true
                } else {
                    if (wasLineTruncated) truncatedLongLines++
                    bytes += lineBytes
                    lines += displayLine
                }
            }
        }
        if (offset > totalLines) {
            throw ContainerFileException("起始行 $offset 超出文件总行数 $totalLines${if (totalLines == 0) "（文件为空）" else ""}")
        }
        return TextRange(
            lines = lines,
            startLine = offset,
            totalLines = totalLines,
            truncatedByBytes = truncatedByBytes,
            truncatedLongLines = truncatedLongLines,
        )
    }

    // 行区间读取结果（filecore 内部口径，不进 api:model——仅容器文件引擎消费）
    data class TextRange(
        val lines: List<String>,
        val startLine: Int,
        val totalLines: Int,
        val truncatedByBytes: Boolean,
        val truncatedLongLines: Int = 0,
    )

    // 写文本：自动建父目录；超上限拒绝；临时文件 + 原子替换
    fun write(root: File, relPath: String, content: String) {
        val bytes = content.toByteArray(Charsets.UTF_8)
        if (bytes.size > ContainerLimits.WRITE_MAX_BYTES) {
            throw ContainerFileException(
                "内容过大：${bytes.size} 字节，超过上限 ${ContainerLimits.WRITE_MAX_BYTES} 字节，请拆分写入"
            )
        }
        val target = resolveOrThrow(root, relPath)
        if (target.exists() && target.isDirectory) throw ContainerFileException("目标是目录，不能写为文件: $relPath")
        target.parentFile?.mkdirs()
        val temp = File(target.parentFile, "${target.name}.tmp-${System.nanoTime()}")
        try {
            temp.writeBytes(bytes)
            Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } catch (e: Exception) {
            temp.delete()
            throw ContainerFileException("写入失败: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    // 删文件或目录（递归且不跟随符号链接/Windows 目录联接，杜绝经目录软链误删工作区外文件）；返回删除条目数；拒绝删根
    fun delete(root: File, relPath: String): Int {
        val target = resolveOrThrow(root, relPath)
        val rootCanon = root.canonicalFile
        if (target.canonicalFile == rootCanon) throw ContainerFileException("不能删除工作区根目录")
        val targetPath = target.toPath()
        if (!Files.exists(targetPath, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            throw ContainerFileException("路径不存在: $relPath")
        }
        if (isSymlinkOrReparsePoint(targetPath) || !target.isDirectory) {
            if (!Files.deleteIfExists(targetPath)) throw ContainerFileException("删除失败: $relPath")
            return 1
        }
        return deleteTreeNoFollow(target)
    }

    internal fun deleteTreeNoFollow(dir: File): Int {
        var deleted = 0
        val children = dir.listFiles() ?: emptyArray()
        for (child in children) {
            val childPath = child.toPath()
            if (isSymlinkOrReparsePoint(childPath) || !child.isDirectory) {
                if (Files.deleteIfExists(childPath)) deleted++
            } else {
                deleted += deleteTreeNoFollow(child)
            }
        }
        if (Files.deleteIfExists(dir.toPath())) deleted++
        return deleted
    }

    internal fun isSymlinkOrReparsePoint(path: java.nio.file.Path): Boolean = try {
        val attrs = Files.readAttributes(
            path,
            java.nio.file.attribute.BasicFileAttributes::class.java,
            java.nio.file.LinkOption.NOFOLLOW_LINKS,
        )
        attrs.isSymbolicLink || attrs.isOther
    } catch (_: Throwable) {
        Files.isSymbolicLink(path)
    }

    // 移动/重命名：目标已存在拒绝（防误覆盖）；自动建目标父目录；拒绝搬动根本身
    fun move(root: File, source: String, destination: String) {
        val src = resolveOrThrow(root, source)
        val dst = resolveOrThrow(root, destination)
        val rootCanon = root.canonicalFile
        if (src.canonicalFile == rootCanon || dst.canonicalFile == rootCanon) {
            throw ContainerFileException("不能移动工作区根目录")
        }
        moveResolvedLocal(src, dst, source, destination)
    }

    internal fun moveResolvedLocal(src: File, dst: File, source: String, destination: String) {
        if (src.canonicalFile == dst.canonicalFile) throw ContainerFileException("源与目标相同")
        val srcNorm = src.toPath().toAbsolutePath().normalize()
        val dstNorm = dst.toPath().toAbsolutePath().normalize()
        if (dstNorm.startsWith(srcNorm)) {
            throw ContainerFileException("不能将目录移动到自身子目录下: $destination")
        }
        if (!Files.exists(src.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            throw ContainerFileException("源不存在: $source")
        }
        if (Files.exists(dst.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            throw ContainerFileException("目标已存在（不覆盖）: $destination")
        }
        dst.parentFile?.mkdirs()
        try {
            Files.move(src.toPath(), dst.toPath())
        } catch (e: java.nio.file.FileAlreadyExistsException) {
            throw ContainerFileException("目标已存在（不覆盖）: $destination")
        } catch (e: Exception) {
            if (isSymlinkOrReparsePoint(src.toPath())) {
                throw ContainerFileException("不支持跨卷移动符号链接或目录联接: $source")
            }
            if (Files.exists(dst.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                throw ContainerFileException("目标已存在（不覆盖）: $destination")
            }
            // 跨挂载点退化为无符号链接跟随复制+删源（拒绝覆盖既有目标）
            if (src.isDirectory) {
                if (!copyTreeNoFollow(src, dst)) {
                    deleteTreeNoFollow(dst)
                    throw ContainerFileException("移动失败: ${e.message ?: e.javaClass.simpleName}")
                }
                deleteTreeNoFollow(src)
            } else {
                try {
                    src.copyTo(dst, overwrite = false)
                    src.delete()
                } catch (e2: Exception) {
                    throw ContainerFileException("移动失败: ${e2.message ?: e2.javaClass.simpleName}")
                }
            }
        }
    }

    private fun copyTreeNoFollow(src: File, dst: File, depth: Int = 0): Boolean {
        if (depth > 32) return false
        val srcPath = src.toPath()
        if (isSymlinkOrReparsePoint(srcPath)) return false
        if (src.isDirectory) {
            if (!dst.exists() && !dst.mkdirs()) return false
            val children = src.listFiles() ?: return true
            for (child in children) {
                if (!copyTreeNoFollow(child, File(dst, child.name), depth + 1)) return false
            }
            return true
        }
        return try {
            Files.copy(srcPath, dst.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)
            true
        } catch (_: Exception) {
            false
        }
    }

    // 用户侧导入落位（SAF 字节 → 工作区内新文件）：名称消毒取 basename、同名自动后缀、超限拒绝
    fun importBytes(root: File, relDir: String, name: String, bytes: ByteArray): String {
        val safeName = File(name).name.trim()
        if (safeName.isEmpty() || safeName == "." || safeName == "..") {
            throw ContainerFileException("文件名非法: $name")
        }
        if (bytes.size.toLong() > ContainerLimits.IMPORT_MAX_BYTES) {
            throw ContainerFileException(
                "文件过大：${bytes.size} 字节，超过导入上限 ${ContainerLimits.IMPORT_MAX_BYTES} 字节"
            )
        }
        val dir = if (relDir.isBlank()) root.canonicalFile else resolveOrThrow(root, relDir)
        if (dir.exists() && !dir.isDirectory) throw ContainerFileException("目标不是目录: $relDir")
        dir.mkdirs()
        val target = uniqueFile(dir, safeName)
        target.writeBytes(bytes)
        return PathGuard.relativeTo(root, target)
    }

    // 体量快照：递归实算文件数与字节和（目录不计入 fileCount，不跟随符号链接且限深防环）
    fun stats(root: File): ContainerStats {
        if (!root.isDirectory) return ContainerStats(0, 0L)
        var count = 0
        var bytes = 0L
        fun walk(dir: File, depth: Int) {
            if (depth > 64) return
            val children = dir.listFiles() ?: return
            for (child in children) {
                if (isSymlinkOrReparsePoint(child.toPath())) continue
                if (child.isDirectory) {
                    walk(child, depth + 1)
                } else if (child.isFile) {
                    count++
                    bytes += child.length()
                }
            }
        }
        walk(root, 0)
        return ContainerStats(count, bytes)
    }

    // ---- 内部 ----

    // 文本通道准入门：归一化分类非 Text 即拒（可读错误带型名与大小）；Text 型自带 NUL 准入带，
    // 改名的二进制（.txt 挂 mp4 内容）同样被拦。readText / readTextRange / edit 共用。
    private fun requireTextual(file: File, relPath: String) {
        val cls = FileClassifier.classify(file)
        if (cls.kind != FileKind.Text) {
            throw ContainerFileException(
                "不是文本文件（${cls.kind.label}，${FileFormats.fmtBytes(file.length())}）: $relPath——二进制内容不支持文本读取",
            )
        }
    }

    internal fun clampLineChars(line: String, maxLineChars: Int): Pair<String, Boolean> {
        if (maxLineChars <= 0 || line.length <= maxLineChars) return line to false
        return "${line.take(maxLineChars)}…（该行共 ${line.length} 字符，已行内截断）" to true
    }

    // 截断头部字节时丢弃末尾不完整的 UTF-8 序列，避免拦腰截断多字节中文产生乱码
    internal fun decodeUtf8TrimmingIncompleteTail(bytes: ByteArray): String {
        if (bytes.isEmpty()) return ""
        var end = bytes.size
        var cont = 0
        while (end > 0 && cont < 4 && (bytes[end - 1].toInt() and 0xC0) == 0x80) {
            end--
            cont++
        }
        if (end > 0) {
            val lead = bytes[end - 1].toInt() and 0xFF
            val expectedLen = when {
                lead < 0x80 -> 1
                (lead and 0xE0) == 0xC0 -> 2
                (lead and 0xF0) == 0xE0 -> 3
                (lead and 0xF8) == 0xF0 -> 4
                else -> 1
            }
            val actualLen = bytes.size - (end - 1)
            if (actualLen < expectedLen) {
                end--
            } else {
                end = bytes.size
            }
        }
        return String(bytes, 0, end.coerceAtLeast(0), Charsets.UTF_8)
    }

    private fun clipToUtf8Bytes(text: String, maxBytes: Int): String {
        val raw = text.toByteArray(Charsets.UTF_8)
        if (raw.size <= maxBytes) return text
        return decodeUtf8TrimmingIncompleteTail(raw.copyOf(maxBytes))
    }

    // 相对路径 → 根内文件；空串 = 根本身；非法/越界抛可读异常
    fun resolveOrThrow(root: File, relPath: String): File {
        val normalized = relPath.trim().replace('\\', '/')
        if (normalized.isEmpty() || normalized == ".") return root.canonicalFile
        return PathGuard.resolve(root, normalized)
            ?: throw ContainerFileException("路径非法或越界: $relPath")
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

    private fun toEntry(root: File, file: File) = ContainerFileEntry(
        name = file.name,
        relPath = PathGuard.relativeTo(root, file),
        isDirectory = file.isDirectory,
        sizeBytes = if (file.isFile) file.length() else 0L,
        lastModified = file.lastModified(),
    )

    private fun readUpTo(stream: java.io.InputStream, maxBytes: Int): ByteArray {
        val cap = maxBytes.coerceAtLeast(0)
        if (cap == 0) return ByteArray(0)
        val out = ByteArrayOutputStream(minOf(cap, 16 * 1024))
        val chunk = ByteArray(16 * 1024)
        var remaining = cap
        while (remaining > 0) {
            val read = stream.read(chunk, 0, minOf(chunk.size, remaining))
            if (read <= 0) break
            out.write(chunk, 0, read)
            remaining -= read
        }
        return out.toByteArray()
    }
}

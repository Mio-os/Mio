package com.mine.mio.core.container.env

import com.mine.mio.core.domain.attachment.filekind.FileClassifier
import com.mine.mio.core.domain.attachment.filekind.FileFormats
import com.mine.mio.core.domain.attachment.filekind.FileKind
import com.mine.mio.core.model.ContainerFileEntry
import com.mine.mio.core.model.ContainerFileText
import com.mine.mio.core.container.filecore.FileOps
import com.mine.mio.core.container.filecore.PathGuard
import com.mine.mio.core.container.filecore.ContainerFileException
import com.mine.mio.core.container.filecore.ContainerLimits
import java.io.File

// 跨 UID 文件元信息快照（由 AndroidPrivilegedFileBridge 按需返回）
data class PrivilegedFileStat(
    val exists: Boolean,
    val isDirectory: Boolean = false,
    val isFile: Boolean = false,
    val sizeBytes: Long = 0L,
    val lastModifiedMs: Long = 0L,
    val readable: Boolean = false,
    val writable: Boolean = false,
)

// 跨 UID 透明文件桥端口（纯 JVM 契约）：
// 仅在 App UID 本地 File IO 无权限时按需启用；普通用户目录 100% 直走 Java File，零额外开销。
interface PrivilegedFileBridge {
    fun isActive(): Boolean
    fun stat(path: String): PrivilegedFileStat
    fun listDir(dirPath: String, maxEntries: Int): List<ContainerFileEntry>
    fun readBytes(path: String, maxBytes: Int): Pair<ByteArray, Long>
    fun writeBytes(path: String, bytes: ByteArray)
    fun mkdir(path: String): Boolean
    fun delete(path: String): Int
    fun move(sourcePath: String, destPath: String)
    // 以高权限直接运行 App 自带 librg.so，返回 (exitCode, lines)；null 表示不可用
    fun runRipgrep(argv: List<String>, cwdPath: String, capLines: Int): Pair<Int, List<String>>? = null
    fun shutdown() = Unit
}

// 统一文件操作分流器：先走本地 Java File 零开销直通，仅当 App UID 不可达且特权桥就绪时透明切特权通道。
object PrivilegedFileOps {

    fun stat(file: File, bridge: PrivilegedFileBridge?): PrivilegedFileStat {
        if (file.exists()) {
            return PrivilegedFileStat(
                exists = true,
                isDirectory = file.isDirectory,
                isFile = file.isFile,
                sizeBytes = if (file.isFile) file.length() else 0L,
                lastModifiedMs = file.lastModified(),
                readable = file.canRead(),
                writable = file.canWrite(),
            )
        }
        return if (bridge?.isActive() == true) bridge.stat(file.path) else PrivilegedFileStat(exists = false)
    }

    fun list(root: File, relPath: String, bridge: PrivilegedFileBridge?): List<ContainerFileEntry> {
        val dir = FileOps.resolveOrThrow(root, relPath)
        if (dir.exists() && dir.isDirectory && dir.canRead()) {
            return FileOps.list(root, relPath)
        }
        if (bridge?.isActive() != true) return FileOps.list(root, relPath)
        val st = bridge.stat(dir.path)
        if (!st.exists) throw ContainerFileException("路径不存在: $relPath")
        if (!st.isDirectory) throw ContainerFileException("不是目录: $relPath")
        val prefix = relPath.trim().replace('\\', '/').trim('/')
        return bridge.listDir(dir.path, ContainerLimits.LIST_MAX_ENTRIES)
            .sortedWith(compareBy<ContainerFileEntry> { !it.isDirectory }.thenBy { it.name.lowercase() })
            .take(ContainerLimits.LIST_MAX_ENTRIES)
            .map { entry ->
                val rel = if (prefix.isEmpty()) entry.name else "$prefix/${entry.name}"
                entry.copy(relPath = rel)
            }
    }

    fun readText(
        root: File,
        relPath: String,
        maxBytes: Int = ContainerLimits.READ_MAX_BYTES,
        bridge: PrivilegedFileBridge? = null,
    ): ContainerFileText {
        val file = FileOps.resolveOrThrow(root, relPath)
        if (file.exists() && file.isFile && file.canRead()) {
            return FileOps.readText(root, relPath, maxBytes)
        }
        if (bridge?.isActive() != true) return FileOps.readText(root, relPath, maxBytes)
        val st = bridge.stat(file.path)
        if (!st.exists) throw ContainerFileException("文件不存在: $relPath")
        if (!st.isFile) throw ContainerFileException("不是文件: $relPath")
        val (bytes, total) = bridge.readBytes(file.path, maxBytes)
        requireTextualBytes(file.name, bytes, total, relPath)
        val truncated = total > bytes.size
        return ContainerFileText(
            text = if (truncated) FileOps.decodeUtf8TrimmingIncompleteTail(bytes) else String(bytes, Charsets.UTF_8),
            truncated = truncated,
            totalBytes = total,
        )
    }

    fun readTextRange(
        root: File,
        relPath: String,
        offset: Int,
        limit: Int,
        maxBytes: Int = ContainerLimits.READ_MAX_BYTES,
        maxLineChars: Int = Int.MAX_VALUE,
        bridge: PrivilegedFileBridge? = null,
    ): FileOps.TextRange {
        val file = FileOps.resolveOrThrow(root, relPath)
        if (file.exists() && file.isFile && file.canRead()) {
            return FileOps.readTextRange(root, relPath, offset, limit, maxBytes, maxLineChars)
        }
        if (bridge?.isActive() != true) return FileOps.readTextRange(root, relPath, offset, limit, maxBytes, maxLineChars)
        val st = bridge.stat(file.path)
        if (!st.exists) throw ContainerFileException("文件不存在: $relPath")
        if (!st.isFile) throw ContainerFileException("不是文件: $relPath")
        if (offset < 1) throw ContainerFileException("offset 必须 ≥ 1（1 = 第一行）")
        if (limit < 1) throw ContainerFileException("limit 必须 ≥ 1")
        val readCap = ContainerLimits.WRITE_MAX_BYTES.toInt()
        val (bytes, total) = bridge.readBytes(file.path, readCap)
        requireTextualBytes(file.name, bytes, total, relPath)
        val text = if (total > bytes.size) FileOps.decodeUtf8TrimmingIncompleteTail(bytes) else String(bytes, Charsets.UTF_8)
        val rawLines = if (text.isEmpty()) emptyList() else text.lineSequence().toList()
        val totalLines = rawLines.size
        if (offset > totalLines) {
            throw ContainerFileException("起始行 $offset 超出文件总行数 $totalLines${if (totalLines == 0) "（文件为空）" else ""}")
        }
        val lines = mutableListOf<String>()
        var usedBytes = 0
        var truncatedByBytes = total > bytes.size
        var truncatedLongLines = 0
        for (idx in (offset - 1) until totalLines) {
            if (lines.size >= limit) break
            val (displayLine, wasLineTruncated) = FileOps.clampLineChars(rawLines[idx], maxLineChars)
            val lineBytes = displayLine.toByteArray(Charsets.UTF_8).size + 1
            if (usedBytes + lineBytes > maxBytes) {
                if (lines.isEmpty()) {
                    val raw = displayLine.toByteArray(Charsets.UTF_8)
                    val clipped = FileOps.decodeUtf8TrimmingIncompleteTail(raw.copyOf(minOf(raw.size, maxBytes.coerceAtLeast(16))))
                    lines += "$clipped…（该行超单次读取上限，已按字节截断）"
                    truncatedLongLines++
                }
                truncatedByBytes = true
                break
            }
            if (wasLineTruncated) truncatedLongLines++
            usedBytes += lineBytes
            lines += displayLine
        }
        return FileOps.TextRange(
            lines = lines,
            startLine = offset,
            totalLines = totalLines,
            truncatedByBytes = truncatedByBytes,
            truncatedLongLines = truncatedLongLines,
        )
    }

    fun write(root: File, relPath: String, content: String, bridge: PrivilegedFileBridge?) {
        val bytes = content.toByteArray(Charsets.UTF_8)
        if (bytes.size > ContainerLimits.WRITE_MAX_BYTES) {
            throw ContainerFileException(
                "内容过大：${bytes.size} 字节，超过上限 ${ContainerLimits.WRITE_MAX_BYTES} 字节，请拆分写入",
            )
        }
        val target = FileOps.resolveOrThrow(root, relPath)
        if (isLocallyWritable(target)) {
            try {
                FileOps.write(root, relPath, content)
                return
            } catch (localErr: ContainerFileException) {
                if (bridge?.isActive() != true) throw localErr
            }
        }
        if (bridge?.isActive() != true) {
            FileOps.write(root, relPath, content)
            return
        }
        val st = bridge.stat(target.path)
        if (st.exists && st.isDirectory) throw ContainerFileException("目标是目录，不能写为文件: $relPath")
        bridge.writeBytes(target.path, bytes)
    }

    fun delete(root: File, relPath: String, bridge: PrivilegedFileBridge?): Int {
        val target = FileOps.resolveOrThrow(root, relPath)
        if (safeCanonical(target) == safeCanonical(root)) {
            throw ContainerFileException("不能删除工作区根目录")
        }
        if (target.exists() && target.parentFile?.canWrite() == true) {
            return FileOps.delete(root, relPath)
        }
        if (bridge?.isActive() != true) return FileOps.delete(root, relPath)
        val st = bridge.stat(target.path)
        if (!st.exists) throw ContainerFileException("路径不存在: $relPath")
        return bridge.delete(target.path)
    }

    fun move(root: File, source: String, destination: String, bridge: PrivilegedFileBridge?) {
        moveAcrossRoots(root, source, root, destination, bridge)
    }

    fun moveAcrossRoots(
        srcRoot: File,
        source: String,
        dstRoot: File,
        destination: String,
        bridge: PrivilegedFileBridge?,
    ) {
        val src = FileOps.resolveOrThrow(srcRoot, source)
        val dst = FileOps.resolveOrThrow(dstRoot, destination)
        val srcRootCanon = safeCanonical(srcRoot)
        val dstRootCanon = safeCanonical(dstRoot)
        val srcCanon = safeCanonical(src)
        val dstCanon = safeCanonical(dst)
        if (srcCanon == srcRootCanon || dstCanon == dstRootCanon) {
            throw ContainerFileException("不能移动工作区或已授权存储根目录")
        }
        val srcNorm = srcCanon.toPath().normalize()
        val dstNorm = dstCanon.toPath().normalize()
        if (dstNorm.startsWith(srcNorm) || dstRootCanon.toPath().normalize().startsWith(srcNorm)) {
            throw ContainerFileException("不能将目录移动到自身子目录或工作区祖先下: $destination")
        }
        if (srcCanon == dstCanon) throw ContainerFileException("源与目标相同")
        val srcExists = java.nio.file.Files.exists(src.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)
        if (srcRootCanon == dstRootCanon) {
            if (srcExists && src.parentFile?.canWrite() == true && nearestExistingParent(dst)?.canWrite() == true) {
                FileOps.move(srcRoot, source, destination)
                return
            }
            if (bridge?.isActive() != true) {
                FileOps.move(srcRoot, source, destination)
                return
            }
        } else if (srcExists && src.parentFile?.canWrite() == true && nearestExistingParent(dst)?.canWrite() == true) {
            FileOps.moveResolvedLocal(src, dst, source, destination)
            return
        } else if (bridge?.isActive() != true) {
            throw ContainerFileException("无权移动或目标目录不可写: $source → $destination")
        }
        if (!bridge.stat(src.path).exists) throw ContainerFileException("源不存在: $source")
        if (bridge.stat(dst.path).exists) throw ContainerFileException("目标已存在（不覆盖）: $destination")
        bridge.move(src.path, dst.path)
    }

    fun readAllLinesOrNull(file: File, bridge: PrivilegedFileBridge?): List<String>? {
        if (file.isFile && file.canRead()) {
            return runCatching {
                val cap = ContainerLimits.READ_MAX_BYTES
                val bytes = file.inputStream().use { input ->
                    val buf = java.io.ByteArrayOutputStream()
                    val chunk = ByteArray(8192)
                    var left = cap
                    while (left > 0) {
                        val n = input.read(chunk, 0, minOf(chunk.size, left))
                        if (n <= 0) break
                        buf.write(chunk, 0, n)
                        left -= n
                    }
                    buf.toByteArray()
                }
                String(bytes, Charsets.UTF_8).lineSequence().toList()
            }.getOrNull()
        }
        if (bridge?.isActive() != true) return null
        return runCatching {
            val (bytes, _) = bridge.readBytes(file.path, ContainerLimits.READ_MAX_BYTES)
            String(bytes, Charsets.UTF_8).lineSequence().toList()
        }.getOrNull()
    }

    private fun isLocallyWritable(target: File): Boolean = when {
        target.exists() -> target.isFile && target.canWrite() && target.parentFile?.canWrite() == true
        else -> nearestExistingParent(target)?.canWrite() == true
    }

    private fun nearestExistingParent(file: File): File? {
        var cur = file.parentFile
        while (cur != null && !cur.exists()) cur = cur.parentFile
        return cur
    }

    private fun requireTextualBytes(name: String, bytes: ByteArray, totalBytes: Long, relPath: String) {
        val head = if (bytes.size <= 8192) bytes else bytes.copyOf(8192)
        val cls = FileClassifier.classify(name, head)
        if (cls.kind != FileKind.Text) {
            throw ContainerFileException(
                "不是文本文件（${cls.kind.label}，${FileFormats.fmtBytes(totalBytes)}）: $relPath——二进制内容不支持文本读取",
            )
        }
    }

    internal fun safeCanonical(file: File): File =
        runCatching { file.canonicalFile }.getOrElse { file.toPath().normalize().toFile() }

    internal fun normalizeDisplay(file: File): String =
        safeCanonical(file).path.replace('\\', '/')

    internal fun relativeOrName(root: File, file: File): String =
        runCatching { PathGuard.relativeTo(root, file) }.getOrElse { file.name }
}

package com.mine.mio.core.workenv.env

import com.mine.mio.core.domain.attachment.LocalPathSecurity
import com.mine.mio.core.model.WorkEnvFileEntry
import com.mine.mio.core.model.WorkEnvFileText
import com.mine.mio.core.model.text.TextCodec
import com.mine.mio.core.model.text.TextEncoding
import com.mine.mio.core.model.text.WindowedTextSource
import com.mine.mio.core.workenv.filecore.FileOps
import com.mine.mio.core.workenv.filecore.FileWindowedTextSource
import com.mine.mio.core.workenv.filecore.PathGuard
import com.mine.mio.core.workenv.filecore.WorkEnvFileException
import com.mine.mio.core.workenv.filecore.WorkEnvLimits
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

private const val HOST_BINARY_SNIFF_BYTES = 8192

// 宿主机目录浏览视图（WorkEnvFileRepository 宿主机分流实现）：直接以工作区根目录为视野根
internal class HostDirectoryRootView(
    rootDir: File,
) : EnvironmentRootView {

    private val rootCanon = rootDir.canonicalFile

    override fun list(relPath: String, maxEntries: Int): List<WorkEnvFileEntry> {
        val dir = resolveTarget(relPath)
        if (!dir.isDirectory) return emptyList()
        return dir.listFiles()
            ?.map { entry ->
                WorkEnvFileEntry(
                    name = entry.name,
                    relPath = PathGuard.relativeTo(rootCanon, entry),
                    isDirectory = entry.isDirectory,
                    sizeBytes = if (entry.isFile) entry.length() else 0L,
                    lastModified = entry.lastModified(),
                )
            }
            ?.sortedWith(compareByDescending<WorkEnvFileEntry> { it.isDirectory }.thenBy { it.name.lowercase() })
            ?.take(maxEntries)
            .orEmpty()
    }

    override fun exportTo(relPath: String, dest: File): Boolean {
        val file = resolveTarget(relPath)
        if (!file.isFile) return false
        dest.parentFile?.mkdirs()
        file.inputStream().use { input -> dest.outputStream().use { input.copyTo(it) } }
        return true
    }

    override fun readText(relPath: String, maxBytes: Int): WorkEnvFileText {
        val file = resolveTarget(relPath)
        if (!file.exists()) throw WorkEnvFileException("文件不存在: $relPath")
        if (!file.isFile) throw WorkEnvFileException("不是文件: $relPath")
        val cap = (maxBytes.takeIf { it > 0 } ?: WorkEnvLimits.READ_MAX_BYTES).coerceAtMost(WorkEnvLimits.READ_MAX_BYTES)
        val total = file.length()
        val sample = file.inputStream().use { readUpTo(it, HOST_BINARY_SNIFF_BYTES) }
        if (sample.any { it == 0.toByte() }) {
            return WorkEnvFileText(text = "", truncated = false, totalBytes = total, binary = true)
        }
        val encoding = TextCodec.detect(sample)
        val raw = file.inputStream().use { readUpTo(it, cap) }
        return WorkEnvFileText(
            text = TextCodec.decode(raw, encoding),
            truncated = total > cap.toLong(),
            totalBytes = total,
            encoding = encoding.displayName,
        )
    }

    override fun openWindowed(relPath: String): WindowedTextSource {
        val file = resolveTarget(relPath)
        if (!file.exists()) throw WorkEnvFileException("文件不存在: $relPath")
        if (!file.isFile) throw WorkEnvFileException("不是文件: $relPath")
        val encoding = file.inputStream().use { TextCodec.detect(TextCodec.sniffBytes(it)) }
        return FileWindowedTextSource(file, encoding.displayName)
    }

    override fun importBytes(relDir: String, name: String, bytes: ByteArray): String {
        if (bytes.size > WorkEnvLimits.IMPORT_MAX_BYTES) {
            throw WorkEnvFileException("文件超过导入上限 ${WorkEnvLimits.IMPORT_MAX_BYTES / (1024 * 1024)}MB")
        }
        val safeName = sanitizeName(name)
        val dir = resolveTarget(relDir)
        if (!dir.exists()) dir.mkdirs()
        if (!dir.isDirectory) throw WorkEnvFileException("目标不是目录: $relDir")
        val target = uniqueFile(dir, safeName)
        target.writeBytes(bytes)
        return PathGuard.relativeTo(rootCanon, target)
    }

    override fun createEntry(relDir: String, name: String, isDirectory: Boolean): String {
        val safeName = sanitizeName(name)
        val dir = resolveTarget(relDir)
        if (!dir.exists()) dir.mkdirs()
        if (!dir.isDirectory) throw WorkEnvFileException("目标不是目录: $relDir")
        val target = File(dir, safeName)
        if (target.exists()) throw WorkEnvFileException("同名文件或文件夹已存在: $safeName")
        val ok = if (isDirectory) target.mkdir() else target.createNewFile()
        if (!ok) throw WorkEnvFileException("创建失败: $safeName")
        return PathGuard.relativeTo(rootCanon, target)
    }

    override fun delete(relPath: String): Int = FileOps.delete(rootCanon, relPath)

    override fun writeText(relPath: String, content: String, encoding: TextEncoding) {
        val bytes = TextCodec.encode(content, encoding)
        if (bytes.size.toLong() > WorkEnvLimits.EDITOR_WRITE_MAX_BYTES) {
            throw WorkEnvFileException("内容超过编辑器写入上限 ${WorkEnvLimits.EDITOR_WRITE_MAX_BYTES} 字节")
        }
        val target = resolveTarget(relPath)
        if (target == rootCanon) throw WorkEnvFileException("不能覆盖根目录")
        if (target.exists() && target.isDirectory) throw WorkEnvFileException("目标是目录: $relPath")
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

    private fun resolveTarget(relPath: String): File = FileOps.resolveOrThrow(rootCanon, relPath)

    private fun sanitizeName(name: String): String {
        if (!LocalPathSecurity.isValidDirectoryEntryName(name)) {
            throw WorkEnvFileException("名称非法: $name")
        }
        return name.trim()
    }

    private fun uniqueFile(dir: File, name: String): File {
        val stem = name.substringBeforeLast('.')
        val ext = if ('.' in name) name.substringAfterLast('.', "") else ""
        var candidate = File(dir, name)
        var n = 1
        while (candidate.exists()) {
            candidate = File(dir, if (ext.isNotEmpty()) "$stem ($n).$ext" else "$stem ($n)")
            n++
        }
        return candidate
    }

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

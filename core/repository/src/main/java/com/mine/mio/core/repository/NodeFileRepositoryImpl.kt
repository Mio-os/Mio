package com.mine.mio.core.repository

import com.mine.mio.core.domain.attachment.LocalPathSecurity
import com.mine.mio.core.domain.attachment.filekind.FileClassifier
import com.mine.mio.core.domain.attachment.filekind.FileKind
import com.mine.mio.core.domain.coroutines.runSuspendCatching
import com.mine.mio.core.domain.repository.AttachmentRepository
import com.mine.mio.core.domain.repository.NodeFileRepository
import com.mine.mio.core.model.NODE_FILE_READ_MAX_BYTES
import com.mine.mio.core.model.NodeFileStat
import com.mine.mio.core.model.NodeFileText
import com.mine.mio.core.model.log.MineLog
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.nio.file.Files
import java.nio.file.Path
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// 本机/服务端节点文件仓库实现：
// - 安全边界：规范化 canonicalPath 后仅放行 upload/、workenv/、已注册宿主机工作区目录与已登记的交付/文档路径；
// - 零拷贝：openLocalCopy 直接返回原 File，零额外内存与磁盘拷贝。
class NodeFileRepositoryImpl(
    private val filesDir: File,
    private val allowedRootsProvider: suspend () -> List<File> = { emptyList() },
    private val registeredPathChecker: suspend (String) -> Boolean = { false },
) : NodeFileRepository {

    override suspend fun stat(path: String): NodeFileStat? = withContext(Dispatchers.IO) {
        val file = resolveAllowedFile(path) ?: return@withContext null
        val classified = FileClassifier.classify(file)
        NodeFileStat(
            path = path,
            name = file.name,
            sizeBytes = file.length(),
            mimeType = classified.mime,
            isText = classified.kind == FileKind.Text,
            lastModified = file.lastModified(),
            etag = buildEtag(file),
        )
    }

    override suspend fun readText(path: String, maxBytes: Int): NodeFileText? = withContext(Dispatchers.IO) {
        val file = resolveAllowedFile(path) ?: return@withContext null
        val classified = FileClassifier.classify(file)
        if (classified.kind != FileKind.Text) return@withContext null
        val cap = (maxBytes.takeIf { it > 0 } ?: NODE_FILE_READ_MAX_BYTES).coerceAtMost(NODE_FILE_READ_MAX_BYTES)
        val totalBytes = file.length()
        val raw = readUpTo(file, cap)
        val (text, encoding) = decodeTextBytes(raw)
        NodeFileText(
            path = path,
            name = file.name,
            text = text,
            encoding = encoding,
            totalBytes = totalBytes,
            truncated = totalBytes > cap.toLong(),
        )
    }

    override suspend fun openLocalCopy(path: String): File? = withContext(Dispatchers.IO) {
        resolveAllowedFile(path)
    }

    private suspend fun resolveAllowedFile(rawPath: String): File? {
        val trimmed = rawPath.trim()
        if (trimmed.isEmpty()) return null
        val candidate = LocalPathSecurity.parseSafeLocalFile(trimmed) ?: return null
        val candidatePath = runCatching { candidate.toPath() }.getOrNull() ?: return null
        if (LocalPathSecurity.hasUncPathRoot(candidatePath) || LocalPathSecurity.hasNtfsAdsColon(candidatePath)) {
            return null
        }
        val realPath = runCatching { candidatePath.toRealPath() }.getOrNull() ?: return null
        if (LocalPathSecurity.hasNtfsAdsColon(realPath) || LocalPathSecurity.isDeniedInternalAssetFile(realPath)) {
            return null
        }
        if (!Files.isRegularFile(realPath) || !Files.isReadable(realPath)) return null
        if (isInsideManagedRoots(realPath)) return realPath.toFile()
        if (registeredPathChecker(realPath.toString())) return realPath.toFile()
        return null
    }

    private suspend fun isInsideManagedRoots(targetReal: Path): Boolean {
        val baseRoots = buildList {
            add(File(filesDir, AttachmentRepository.UploadDirName))
            add(File(filesDir, "workenv"))
            addAll(
                runSuspendCatching { allowedRootsProvider() }
                    .onFailure { MineLog.w("NodeFileRepository", "读取允许的文件根目录列表失败", it) }
                    .getOrDefault(emptyList()),
            )
        }
        return baseRoots.any { root ->
            if (LocalPathSecurity.hasUnsafeUncOrDevicePrefix(root.path)) return@any false
            val rootReal = runCatching { root.toPath().toRealPath() }.getOrNull() ?: return@any false
            targetReal.startsWith(rootReal) && targetReal != rootReal
        }
    }

    private fun readUpTo(file: File, maxBytes: Int): ByteArray {
        val initialCap = minOf(file.length().coerceAtLeast(0L), maxBytes.toLong(), 64L * 1024L).toInt()
        val out = ByteArrayOutputStream(initialCap)
        file.inputStream().use { input ->
            val buf = ByteArray(16 * 1024)
            var remaining = maxBytes
            while (remaining > 0) {
                val n = input.read(buf, 0, minOf(buf.size, remaining))
                if (n <= 0) break
                out.write(buf, 0, n)
                remaining -= n
            }
        }
        return out.toByteArray()
    }

    private fun decodeTextBytes(bytes: ByteArray): Pair<String, String> {
        if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) {
            return String(bytes, 3, bytes.size - 3, Charsets.UTF_8) to "UTF-8"
        }
        if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
            return String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE) to "UTF-16LE"
        }
        if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
            return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE) to "UTF-16BE"
        }
        val utf8 = decodeStrict(bytes, Charsets.UTF_8)
        if (utf8 != null) return utf8 to "UTF-8"
        val gbkCharset = runCatching { Charset.forName("GB18030") }.getOrNull()
        if (gbkCharset != null) {
            val gbk = decodeStrict(bytes, gbkCharset)
            if (gbk != null) return gbk to "GB18030"
        }
        return String(bytes, Charsets.UTF_8) to "UTF-8"
    }

    private fun decodeStrict(bytes: ByteArray, charset: Charset): String? = runCatching {
        val decoder = charset.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        decoder.decode(ByteBuffer.wrap(bytes)).toString()
    }.getOrNull()

    private fun buildEtag(file: File): String = "\"${file.lastModified()}-${file.length()}\""
}

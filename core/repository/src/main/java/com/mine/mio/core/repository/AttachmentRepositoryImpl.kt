package com.mine.mio.core.repository

import com.mine.mio.core.database.dao.MessagePartDao
import com.mine.mio.core.domain.MaintenanceGate
import com.mine.mio.core.domain.attachment.AttachmentPaths
import com.mine.mio.core.domain.attachment.filekind.FileClassifier
import com.mine.mio.core.domain.attachment.filekind.FileKind
import com.mine.mio.core.domain.repository.AttachmentRepository
import com.mine.mio.core.domain.repository.MediaRepository
import com.mine.mio.core.model.StoredDocument
import java.io.File
import java.io.InputStream
import java.net.URI
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// 附件文件仓库实现：差集清扫失去引用的孤儿附件文件；文件操作全走 IO
class AttachmentRepositoryImpl(
    private val filesDir: File,
    private val messagePartDao: MessagePartDao,
    private val media: MediaRepository,
) : AttachmentRepository {
    override suspend fun retainExistingImages() = media.retainExistingImages()

    override suspend fun sweepOrphans(keepYoungerThanMs: Long): Int {
        // 备份/恢复维护期不删任何附件：快照可能正在复制同一批文件。
        if (MaintenanceGate.isActive()) return 0
        retainExistingImages()
        // 引用集合：只认本地文件路径（远端 url 引用不到本地文件，不能拿来「保住」同名文件）
        val referenced = HashSet<String>()
        messagePartDao.loadAllAttachmentPaths(attachmentTypes).forEach { url ->
            AttachmentPaths.localPathOf(url)?.let(referenced::add)
        }
        val dir = File(filesDir, AttachmentRepository.UploadDirName)
        val cutoff = System.currentTimeMillis() - keepYoungerThanMs
        return withContext(Dispatchers.IO) {
            dir.listFiles()?.count { file ->
                file.isFile &&
                    file.absolutePath !in referenced &&
                    file.lastModified() < cutoff &&
                    !media.ownsLocalImage(file) &&
                    file.delete()
            } ?: 0
        }
    }

    override suspend fun storeDocument(fileName: String, input: InputStream): StoredDocument? = withContext(Dispatchers.IO) {
        val dir = File(filesDir, AttachmentRepository.UploadDirName).apply { if (!exists()) mkdirs() }
        val ext = fileName.substringAfterLast('.', "")
            .lowercase()
            .filter { it.isLetterOrDigit() }
            .take(12)
            .ifBlank { "bin" }
        val temp = File(dir, ".tmp_${System.currentTimeMillis()}_${System.nanoTime()}.$ext")
        try {
            val md = MessageDigest.getInstance("SHA-256")
            var written = 0L
            temp.outputStream().use { out ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    md.update(buf, 0, read)
                    out.write(buf, 0, read)
                    written += read
                }
            }
            if (written <= 0L) {
                temp.delete()
                return@withContext null
            }
            val hex16 = md.digest().take(8).joinToString("") { "%02x".format(it) }
            val target = File(dir, "upload_$hex16.$ext")
            val finalFile = when {
                target.exists() -> {
                    temp.delete()
                    target
                }
                temp.renameTo(target) -> target
                target.exists() -> {
                    temp.delete()
                    target
                }
                else -> {
                    temp.copyTo(target, overwrite = true)
                    temp.delete()
                    target
                }
            }
            StoredDocument(
                url = finalFile.toFileUrl(),
                name = fileName.ifBlank { finalFile.name },
                sizeBytes = finalFile.length(),
                lastModified = finalFile.lastModified(),
            )
        } catch (_: Throwable) {
            temp.delete()
            null
        }
    }

    override suspend fun listDocuments(): List<StoredDocument> = withContext(Dispatchers.IO) {
        val dir = File(filesDir, AttachmentRepository.UploadDirName)
        dir.listFiles().orEmpty()
            .filter { it.isFile && it.length() > 0L && !it.name.startsWith(".") }
            .sortedByDescending { it.lastModified() }
            .filter { file -> FileClassifier.classify(file).kind != FileKind.Image }
            .map { file ->
                StoredDocument(
                    url = file.toFileUrl(),
                    name = file.name,
                    sizeBytes = file.length(),
                    lastModified = file.lastModified(),
                )
            }
    }

    private fun File.toFileUrl(): String {
        val slashPath = absolutePath.replace('\\', '/').let { if (it.startsWith("/")) it else "/$it" }
        return URI("file", "", slashPath, null).toASCIIString()
    }
}

// 只取图片/文件两类分片；必须非空（Room 对空集合生成 IN () 是非法 SQL）
private val attachmentTypes = listOf("image", "document")

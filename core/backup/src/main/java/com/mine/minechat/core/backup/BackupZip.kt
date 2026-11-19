package com.mine.minechat.core.backup

import com.mine.minechat.core.domain.repository.DataBackupException
import com.mine.minechat.core.model.DataBackupManifest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.BufferedOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

// 备份 zip 读写：manifest 必须是第一个 entry，导入侧先校验再消费
object BackupZip {
    const val MANIFEST = "manifest.json"
    private const val MAX_MANIFEST_BYTES = 2 * 1024 * 1024
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun write(stagingDir: File, manifest: DataBackupManifest, output: OutputStream) {
        val zip = ZipOutputStream(BufferedOutputStream(output, 64 * 1024))
        zip.use { out ->
            out.putNextEntry(ZipEntry(MANIFEST))
            out.write(json.encodeToString(DataBackupManifest.serializer(), manifest).toByteArray())
            out.closeEntry()

            val files = stagingDir.walkTopDown()
                .filter { it.isFile && it.name != MANIFEST }
                .sortedBy { relativeName(stagingDir, it) }
            for (file in files) {
                ensureBackupNotCancelled()
                val name = relativeName(stagingDir, file)
                if (name.isEmpty()) continue
                out.putNextEntry(ZipEntry(name))
                file.inputStream().use { it.copyTo(out, 64 * 1024) }
                out.closeEntry()
            }
        }
    }

    fun readManifest(zip: ZipInputStream): DataBackupManifest {
        val entry = zip.nextEntry ?: throw DataBackupException("备份为空")
        if (entry.name != MANIFEST) {
            throw DataBackupException("备份格式错误：manifest.json 不是第一个条目")
        }
        val bytes = readLimited(zip, MAX_MANIFEST_BYTES)
        zip.closeEntry()
        val manifest = runCatching {
            json.decodeFromString(DataBackupManifest.serializer(), bytes.toString(Charsets.UTF_8))
        }.getOrElse { throw DataBackupException("manifest.json 无法解析", it) }
        if (manifest.formatVersion != 2) {
            throw DataBackupException("不支持的备份格式版本：${manifest.formatVersion}")
        }
        return manifest
    }

    fun relativeName(root: File, file: File): String =
        file.relativeTo(root).invariantSeparatorsPath

    fun sectionOf(name: String): String? = when {
        name == MANIFEST -> null
        name.startsWith("db/") -> "db"
        name.startsWith("datastore/") -> "datastore"
        name.startsWith("shared_prefs/") -> "shared_prefs"
        name.startsWith("files/upload/") -> "files/upload"
        name.startsWith("files/avatars/") -> "files/avatars"
        name.startsWith("files/backgrounds/") -> "files/backgrounds"
        name.startsWith("files/videos/works/") -> "files/videos/works"
        name.startsWith("files/fonts/") -> "files/fonts"
        else -> null
    }

    fun sha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                md.update(buffer, 0, read)
            }
        }
        return md.digest().toHex()
    }

    private fun readLimited(input: InputStream, max: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        var total = 0
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            total += read
            if (total > max) throw DataBackupException("manifest.json 过大")
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }
}

// 段哈希：排序后的 (相对名, 字节数, 内容) 逐条喂 SHA-256，导入侧同算法复算
object SectionHasher {
    fun hash(files: List<File>, root: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        files.sortedBy { BackupZip.relativeName(root, it) }.forEach { file ->
            val name = BackupZip.relativeName(root, file).toByteArray(Charsets.UTF_8)
            md.update(name)
            md.update(byteArrayOf(0))
            md.update(longBytes(file.length()))
            file.inputStream().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    md.update(buffer, 0, read)
                }
            }
        }
        return md.digest().toHex()
    }

    private fun longBytes(value: Long): ByteArray = ByteArray(8) { index ->
        (value ushr (56 - index * 8)).toByte()
    }
}

internal fun ByteArray.toHex(): String = joinToString("") { byte ->
    (byte.toInt() and 0xFF).toString(16).padStart(2, '0')
}
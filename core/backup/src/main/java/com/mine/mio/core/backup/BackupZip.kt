package com.mine.mio.core.backup

import com.mine.mio.core.domain.repository.DataBackupException
import com.mine.mio.core.model.DATA_BACKUP_FORMAT_VERSION
import com.mine.mio.core.model.DataBackupManifest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.BufferedOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

// 标准 ZIP 备份读写：manifest.json 必须是第一个条目，导入侧先校验再解包
object BackupZip {
    const val MANIFEST = "manifest.json"
    private const val MAX_MANIFEST_BYTES = 2 * 1024 * 1024
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val mediaSectionPrefixes: List<Pair<String, String>> = BackupPaths.MEDIA_DIR_NAMES
        .map { "files/$it/" to "files/$it" }
        .sortedByDescending { it.first.length }

    fun write(
        stagingDir: File,
        manifest: DataBackupManifest,
        output: OutputStream,
        onProgress: (Long) -> Unit = {},
    ) {
        val zip = ZipOutputStream(BufferedOutputStream(output, 64 * 1024))
        var doneBytes = 0L
        val buffer = ByteArray(64 * 1024)
        zip.putNextEntry(ZipEntry(MANIFEST))
        zip.write(json.encodeToString(DataBackupManifest.serializer(), manifest).toByteArray())
        zip.closeEntry()

        val files = stagingDir.walkTopDown()
            .filter { it.isFile && it.name != MANIFEST }
            .sortedBy { relativeName(stagingDir, it) }
        for (file in files) {
            ensureBackupNotCancelled()
            val name = relativeName(stagingDir, file)
            if (name.isEmpty()) continue
            zip.putNextEntry(ZipEntry(name))
            file.inputStream().use { input ->
                while (true) {
                    ensureBackupNotCancelled()
                    val read = input.read(buffer)
                    if (read < 0) break
                    zip.write(buffer, 0, read)
                    doneBytes += read
                    onProgress(doneBytes)
                }
            }
            zip.closeEntry()
        }
        // 只写 ZIP 结束尾并刷出缓冲，不关闭调用方持有的底层输出流（SAF / Ktor 响应流等）。
        zip.finish()
        zip.flush()
    }

    fun readManifest(zip: ZipInputStream): DataBackupManifest {
        val entry = try {
            zip.nextEntry
        } catch (e: ZipException) {
            throw DataBackupException("不是有效的 Mio ZIP 备份文件", e)
        } ?: throw DataBackupException("不是有效的 Mio ZIP 备份文件（或备份为空）")
        if (entry.name != MANIFEST) {
            throw DataBackupException("备份格式错误：manifest.json 不是第一个条目")
        }
        val bytes = readLimited(zip, MAX_MANIFEST_BYTES)
        zip.closeEntry()
        val manifest = runCatching {
            json.decodeFromString(DataBackupManifest.serializer(), bytes.toString(Charsets.UTF_8))
        }.getOrElse { throw DataBackupException("manifest.json 无法解析", it) }
        if (manifest.formatVersion != DATA_BACKUP_FORMAT_VERSION) {
            throw DataBackupException("不支持的备份格式版本：v${manifest.formatVersion}（当前仅支持 v$DATA_BACKUP_FORMAT_VERSION）")
        }
        return manifest
    }

    fun relativeName(root: File, file: File): String =
        file.relativeTo(root).invariantSeparatorsPath

    private val rustExtraFileSections: List<Pair<String, String>> = listOf(
        "files/skills/" to "files/skills",
        "files/plugins/" to "files/plugins",
        "files/media/" to "files/media",
        "files/assistant_assets/" to "files/assistant_assets",
        "files/creation/" to "files/creation",
        "files/videos/" to "files/videos",
        "files/session-log/" to "files/session-log",
        "files/session_logs/" to "files/session_logs",
        "files/context-views/" to "files/context-views",
        "files/subagents/" to "files/subagents",
        "files/todo/" to "files/todo",
        "files/workenv/" to "files/workenv",
        "files/workenvs/" to "files/workenvs",
        "files/attachments/" to "files/attachments",
    )

    private val rustTopConfigFiles: Set<String> = setOf(
        "user_profile.json",
        "tool_settings.json",
        "tool_descriptions.json",
        "web_search.json",
        "creation_tasks.json",
    )

    // 统一跨核分段名：Rust 旧/跨核清单中的 "databases" 归一为 "db"
    fun canonicalSection(section: String): String =
        if (section == "databases") "db" else section

    fun sectionOf(name: String): String? = when {
        name == MANIFEST -> null
        name.startsWith("db/") -> "db"
        name.startsWith("databases/") -> "db"
        name.startsWith("datastore/") -> "datastore"
        name.startsWith("shared_prefs/") -> "shared_prefs"
        name in rustTopConfigFiles -> "config"
        else -> mediaSectionPrefixes.firstOrNull { (prefix, _) -> name.startsWith(prefix) }?.second
            ?: rustExtraFileSections.firstOrNull { (prefix, _) -> name.startsWith(prefix) }?.second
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
    fun hash(files: List<File>, root: File): String =
        hashEntries(files.map { BackupZip.relativeName(root, it) to it })

    fun hashEntries(entries: List<Pair<String, File>>): String {
        val md = MessageDigest.getInstance("SHA-256")
        entries.sortedBy { it.first }.forEach { (relName, file) ->
            val name = relName.toByteArray(Charsets.UTF_8)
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
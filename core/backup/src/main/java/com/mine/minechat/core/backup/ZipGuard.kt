package com.mine.minechat.core.backup

import com.mine.minechat.core.domain.repository.DataBackupException
import com.mine.minechat.core.model.BackupDatabaseInfo
import com.mine.minechat.core.model.BackupSection
import com.mine.minechat.core.model.DataBackupManifest
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream

// 不可信 zip 解包：路径穿越/重复名/绝对路径/超限/压缩比，落盘前全部拒绝
object ZipGuard {
    const val MAX_ENTRIES = 200_000
    const val MAX_TOTAL_BYTES = 50L * 1024 * 1024 * 1024
    const val MAX_ENTRY_BYTES = 20L * 1024 * 1024 * 1024
    const val MAX_COMPRESSION_RATIO = 200L

    val SECTIONS = listOf(
        "db",
        "datastore",
        "shared_prefs",
        "files/upload",
        "files/avatars",
        "files/backgrounds",
        "files/fonts",
        "files/videos/works",
        "files/comfy-workflows",
        "files/comfy-image-jobs",
    )

    fun extract(
        zip: ZipInputStream,
        stagingDir: File,
        manifest: DataBackupManifest,
    ): ExtractedBackup {
        val root = stagingDir.canonicalFile
        val seen = mutableSetOf<String>()
        val sectionFiles = SECTIONS.associateWith { mutableListOf<File>() }.toMutableMap()
        var totalBytes = 0L
        var entries = 0

        // 空段也要有目录与哈希，导入侧才能和 manifest 的 sections 一一对上。
        SECTIONS.forEach { File(root, it).mkdirs() }

        while (true) {
            ensureBackupNotCancelled()
            val entry = zip.nextEntry ?: break
            entries++
            if (entries > MAX_ENTRIES) throw DataBackupException("备份条目过多")
            val name = normalize(entry.name)
            if (name == BackupZip.MANIFEST) {
                zip.closeEntry()
                continue
            }
            if (!seen.add(name)) throw DataBackupException("备份包含重复条目：$name")
            val section = BackupZip.sectionOf(name)
                ?: throw DataBackupException("备份包含未知条目：$name")
            validateSectionPath(section, name)
            val target = File(root, name)
            ensureInside(root, target)
            if (entry.isDirectory) {
                target.mkdirs()
                zip.closeEntry()
                continue
            }
            target.parentFile?.mkdirs()
            val written = copyEntry(zip, target, entry)
            totalBytes += written
            if (totalBytes > MAX_TOTAL_BYTES) throw DataBackupException("备份解压后体积超限")
            sectionFiles.getValue(section).add(target)
            zip.closeEntry()
        }

        val sections = sectionFiles.map { (name, files) ->
            BackupSection(
                name = name,
                fileCount = files.size,
                bytes = files.sumOf { it.length() },
                sha256 = SectionHasher.hash(files, root),
            )
        }.sortedBy { it.name }

        verifySections(sections, manifest.sections)
        val dbFiles = sectionFiles.getValue("db").associateBy { it.name }
        if (("video.db" in dbFiles) != manifest.databases.any { it.name == "video.db" }) throw DataBackupException("视频数据库清单不一致")
        verifyDatabases(dbFiles, manifest.databases)
        return ExtractedBackup(sections, dbFiles, totalBytes)
    }

    private fun copyEntry(zip: ZipInputStream, target: File, entry: ZipEntry): Long {
        val declared = entry.size
        if (declared > MAX_ENTRY_BYTES) throw DataBackupException("备份单条目过大：${entry.name}")
        val compressed = entry.compressedSize
        if (declared > 10L * 1024 * 1024 && compressed > 0 && declared / compressed > MAX_COMPRESSION_RATIO) {
            throw DataBackupException("备份条目压缩比异常：${entry.name}")
        }
        var total = 0L
        target.outputStream().buffered(64 * 1024).use { out ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                ensureBackupNotCancelled()
                val read = zip.read(buffer)
                if (read < 0) break
                total += read
                if (total > MAX_ENTRY_BYTES) throw DataBackupException("备份单条目过大：${entry.name}")
                out.write(buffer, 0, read)
            }
        }
        if (declared >= 0 && total != declared) {
            throw DataBackupException("备份条目长度异常：${entry.name}")
        }
        return total
    }

    private fun verifySections(actual: List<BackupSection>, expected: List<BackupSection>) {
        val actualMap = actual.filter { it.name !in setOf("files/videos/works","files/comfy-workflows","files/comfy-image-jobs") || it.fileCount > 0 || expected.any { section -> section.name == it.name } }.associateBy { it.name }
        val expectedMap = expected.associateBy { it.name }
        if (actualMap.keys != expectedMap.keys) {
            throw DataBackupException("备份段清单不一致")
        }
        expectedMap.forEach { (name, section) ->
            val got = actualMap.getValue(name)
            if (got.fileCount != section.fileCount || got.bytes != section.bytes || got.sha256 != section.sha256) {
                throw DataBackupException("备份段校验失败：$name")
            }
        }
    }

    private fun verifyDatabases(files: Map<String, File>, expected: List<BackupDatabaseInfo>) {
        expected.forEach { info ->
            val file = files[info.name] ?: throw DataBackupException("备份缺少数据库：${info.name}")
            if (file.length() != info.bytes || BackupZip.sha256(file) != info.sha256) {
                throw DataBackupException("数据库校验失败：${info.name}")
            }
        }
    }

    private fun validateSectionPath(section: String, name: String) {
        val rest = name.removePrefix("$section/")
        when (section) {
            "db" -> if (rest !in setOf(
                    "minechat.db", "minechat.db-wal", "minechat.db-shm",
                    "memory.db", "memory.db-wal", "memory.db-shm",
                    "video.db",
                    "knowledge.db", "knowledge.db-wal", "knowledge.db-shm",
                )
            ) {
                throw DataBackupException("备份数据库条目非法：$name")
            }

            "files/videos/works" -> if (!rest.matches(Regex("[a-f0-9-]{36}\\.mp4"))) throw DataBackupException("视频作品路径非法")
            "datastore" -> if (rest.contains('/') || !rest.endsWith(".preferences_pb")) {
                throw DataBackupException("备份 DataStore 条目非法：$name")
            }

            "shared_prefs" -> if (rest.contains('/') || !rest.endsWith(".xml")) {
                throw DataBackupException("备份 SharedPreferences 条目非法：$name")
            }

            else -> Unit
        }
    }

    private fun normalize(raw: String): String {
        if (raw.isBlank() || raw.startsWith("/") || raw.startsWith("\\") || raw.contains('\u0000')) {
            throw DataBackupException("备份包含非法路径")
        }
        val parts = raw.replace('\\', '/').split('/')
        if (parts.any { it.isEmpty() || it == "." || it == ".." || it.contains(':') }) {
            throw DataBackupException("备份包含非法路径：$raw")
        }
        return parts.joinToString("/")
    }

    private fun ensureInside(root: File, target: File) {
        val canonical = target.canonicalFile
        if (canonical != root && !canonical.path.startsWith(root.path + File.separator)) {
            throw DataBackupException("备份路径越界：${target.name}")
        }
    }
}

data class ExtractedBackup(
    val sections: List<BackupSection>,
    val dbFiles: Map<String, File>,
    val totalBytes: Long,
)
package com.mine.mio.core.backup

import com.mine.mio.core.domain.repository.DataBackupException
import com.mine.mio.core.model.BackupDatabaseInfo
import com.mine.mio.core.model.BackupSection
import com.mine.mio.core.model.DataBackupManifest
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream

// 不可信 zip 解包：路径穿越/重复名/绝对路径/超限/压缩比，落盘前全部拒绝
object ZipGuard {
    const val MAX_ENTRIES = 200_000
    const val MAX_TOTAL_BYTES = 50L * 1024 * 1024 * 1024
    const val MAX_ENTRY_BYTES = 20L * 1024 * 1024 * 1024
    const val MAX_COMPRESSION_RATIO = 200L

    val SECTIONS: List<String> = listOf("db", "datastore", "shared_prefs") +
        BackupPaths.MEDIA_DIR_NAMES.map { "files/$it" }

    val ALL_KNOWN_SECTIONS: Set<String> = SECTIONS.toSet() + setOf(
        "databases",
        "config",
        "files/skills",
        "files/plugins",
        "files/media",
        "files/assistant_assets",
        "files/creation",
        "files/videos",
        "files/session-log",
        "files/session_logs",
        "files/context-views",
        "files/subagents",
        "files/todo",
        "files/workenv",
        "files/workenvs",
        "files/attachments",
    )

    fun extract(
        zip: ZipInputStream,
        stagingDir: File,
        manifest: DataBackupManifest,
    ): ExtractedBackup {
        val root = stagingDir.canonicalFile
        val seen = mutableSetOf<String>()
        val sectionFiles = (SECTIONS + manifest.sections.map { it.name })
            .distinct()
            .associateWith { mutableListOf<File>() }
            .toMutableMap()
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
            val stagedName = if (name.startsWith("databases/")) "db/${name.removePrefix("databases/")}" else name
            val target = File(root, stagedName)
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
            sectionFiles.getOrPut(section) { mutableListOf() }.add(target)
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
        val actualMap = actual.associateBy { it.name }
        val expectedMap = expected.associateBy { it.name }
        // 允许跨核备份省略空分段（fileCount == 0），但非空实际分段必须出现在 manifest 中且哈希精确匹配。
        actualMap.forEach { (name, got) ->
            if (got.fileCount > 0 && name !in expectedMap) {
                throw DataBackupException("备份段清单不一致：缺少 $name")
            }
        }
        expectedMap.forEach { (name, section) ->
            val got = actualMap[name]
                ?: throw DataBackupException("备份段清单不一致：未解出 $name")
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

    private val allowedDbEntries: Set<String> = BackupPaths.DB_NAMES
        .flatMap { name -> listOf(name, "$name-wal", "$name-shm") }
        .toSet()

    private fun validateSectionPath(section: String, name: String) {
        val rest = when {
            section == "db" && name.startsWith("databases/") -> name.removePrefix("databases/")
            section == "config" -> name
            else -> name.removePrefix("$section/")
        }
        when (section) {
            "db" -> if (rest !in allowedDbEntries) {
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
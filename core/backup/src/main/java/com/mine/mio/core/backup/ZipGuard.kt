package com.mine.mio.core.backup

import com.mine.mio.core.domain.repository.DataBackupException
import com.mine.mio.core.model.BackupDatabaseInfo
import com.mine.mio.core.model.BackupSection
import com.mine.mio.core.model.DataBackupManifest
import java.io.File
import java.io.InputStream
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream

// 记录底层输入流已消费的压缩字节数，供 ZipGuard 在流式 ZIP（entry.size/compressedSize == -1）下实时执行压缩比熔断。
class CountingInputStream(private val delegate: InputStream) : InputStream() {
    var count: Long = 0L
        private set

    override fun read(): Int {
        val value = delegate.read()
        if (value >= 0) count++
        return value
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        val n = delegate.read(b, off, len)
        if (n > 0) count += n
        return n
    }

    override fun skip(n: Long): Long {
        val skipped = delegate.skip(n)
        if (skipped > 0) count += skipped
        return skipped
    }

    override fun available(): Int = delegate.available()

    override fun close() = delegate.close()
}

// 包装 CountingInputStream 的 ZipInputStream，使解包循环始终能读到实时已消费压缩字节。
class CountingZipInputStream private constructor(
    private val counter: CountingInputStream,
) : ZipInputStream(counter) {
    constructor(input: InputStream) : this(CountingInputStream(input))

    val compressedBytesRead: Long
        get() = counter.count
}

// 不可信 zip 解包：路径穿越/重复名/绝对路径/超限/实时压缩比，落盘前全部拒绝
object ZipGuard {
    const val MAX_ENTRIES = 200_000
    const val MAX_TOTAL_BYTES = 50L * 1024 * 1024 * 1024
    const val MAX_ENTRY_BYTES = 20L * 1024 * 1024 * 1024
    const val MAX_COMPRESSION_RATIO = 200L
    const val RATIO_CHECK_MIN_BYTES = 10L * 1024 * 1024
    // ZipInputStream 内部 PushbackInputStream 默认 512B 预读缓冲，计入余量避免贴近阈值时误报
    private const val ZIP_PUSHBACK_SLACK = 512L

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

    private val flatDirectorySections: Set<String> = setOf(
        "db",
        "databases",
        "datastore",
        "shared_prefs",
        "config",
        "files/videos/works",
    )

    fun extract(
        zip: ZipInputStream,
        stagingDir: File,
        manifest: DataBackupManifest,
        compressedBytesRead: (() -> Long)? = null,
    ): ExtractedBackup {
        val root = stagingDir.canonicalFile
        val seenEntries = mutableSetOf<String>()
        val seenStaged = mutableSetOf<String>()
        val compressedSource = compressedBytesRead
            ?: (zip as? CountingZipInputStream)?.let { stream -> { stream.compressedBytesRead } }
        val archiveStartCompressed = compressedSource?.invoke()
        val sectionEntries = (SECTIONS + manifest.sections.map { BackupZip.canonicalSection(it.name) })
            .distinct()
            .associateWith { mutableListOf<Pair<String, File>>() }
            .toMutableMap()
        var totalBytes = 0L
        var totalDeclaredCompressed = 0L
        var entries = 0

        // 空段也要有目录与哈希，导入侧才能和 manifest 的 sections 一一对上。
        SECTIONS.forEach { File(root, it).mkdirs() }

        while (true) {
            ensureBackupNotCancelled()
            val entry = zip.nextEntry ?: break
            entries++
            if (entries > MAX_ENTRIES) throw DataBackupException("备份条目过多")
            val name = normalize(entry.name, isDirectory = entry.isDirectory)
            if (name == BackupZip.MANIFEST) {
                zip.closeEntry()
                continue
            }
            if (entry.isDirectory) {
                if (!seenEntries.add(normEntryKey("$name/"))) throw DataBackupException("备份包含重复条目：$name/")
                validateDirectoryEntry(name)
                val stagedDir = stageRelativePath(name)
                val target = File(root, stagedDir)
                ensureInside(root, target)
                target.mkdirs()
                zip.closeEntry()
                continue
            }
            if (!seenEntries.add(normEntryKey(name))) throw DataBackupException("备份包含重复条目：$name")
            val stagedName = stageRelativePath(name)
            if (!seenStaged.add(normEntryKey(stagedName))) throw DataBackupException("备份包含重复条目：$name")
            val section = BackupZip.sectionOf(name)
                ?: throw DataBackupException("备份包含未知条目：$name")
            validateSectionPath(section, name)
            val target = File(root, stagedName)
            ensureInside(root, target)
            target.parentFile?.mkdirs()
            val written = copyEntry(
                zip = zip,
                target = target,
                entry = entry,
                compressedBytesRead = compressedSource,
                archiveStartCompressed = archiveStartCompressed,
                totalWrittenBeforeEntry = totalBytes,
                totalDeclaredCompressedBeforeEntry = totalDeclaredCompressed,
            )
            totalBytes += written
            val entryCompressed = entry.compressedSize
            if (totalDeclaredCompressed >= 0L) {
                totalDeclaredCompressed = if (entryCompressed >= 0L) totalDeclaredCompressed + entryCompressed else -1L
            }
            if (totalBytes > MAX_TOTAL_BYTES) throw DataBackupException("备份解压后体积超限")
            sectionEntries.getOrPut(section) { mutableListOf() }.add(name to target)
            zip.closeEntry()
        }

        val sections = sectionEntries.map { (name, pairs) ->
            BackupSection(
                name = name,
                fileCount = pairs.size,
                bytes = pairs.sumOf { (_, file) -> file.length() },
                sha256 = SectionHasher.hashEntries(pairs),
            )
        }.sortedBy { it.name }

        verifySections(sections, manifest.sections)
        val dbFiles = sectionEntries.getValue("db").associate { (_, file) -> file.name to file }
        verifyDatabases(dbFiles, manifest.databases)
        return ExtractedBackup(sections, dbFiles, totalBytes)
    }

    private fun copyEntry(
        zip: ZipInputStream,
        target: File,
        entry: ZipEntry,
        compressedBytesRead: (() -> Long)?,
        archiveStartCompressed: Long?,
        totalWrittenBeforeEntry: Long,
        totalDeclaredCompressedBeforeEntry: Long,
    ): Long {
        val declared = entry.size
        if (declared > MAX_ENTRY_BYTES) throw DataBackupException("备份单条目过大：${entry.name}")
        val declaredCompressed = entry.compressedSize
        if (declared > RATIO_CHECK_MIN_BYTES && declaredCompressed > 0 && declared / declaredCompressed > MAX_COMPRESSION_RATIO) {
            throw DataBackupException("备份条目压缩比异常：${entry.name}")
        }
        val startCompressed = compressedBytesRead?.invoke()
        var total = 0L
        try {
            target.outputStream().buffered(64 * 1024).use { out ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    ensureBackupNotCancelled()
                    val read = zip.read(buffer)
                    if (read < 0) break
                    total += read
                    if (total > MAX_ENTRY_BYTES) throw DataBackupException("备份单条目过大：${entry.name}")
                    val cumulativeUncompressed = totalWrittenBeforeEntry + total
                    if (cumulativeUncompressed > MAX_TOTAL_BYTES) throw DataBackupException("备份解压后体积超限")
                    checkLiveCompressionRatio(entry, total, startCompressed, compressedBytesRead)
                    checkCumulativeCompressionRatio(
                        entryName = entry.name,
                        cumulativeUncompressed = cumulativeUncompressed,
                        entryCompressedSize = entry.compressedSize,
                        totalDeclaredCompressedBeforeEntry = totalDeclaredCompressedBeforeEntry,
                        archiveStartCompressed = archiveStartCompressed,
                        compressedBytesRead = compressedBytesRead,
                    )
                    out.write(buffer, 0, read)
                }
            }
            if (declared >= 0 && total != declared) {
                throw DataBackupException("备份条目长度异常：${entry.name}")
            }
            val finalCompressed = entry.compressedSize
            if (total > RATIO_CHECK_MIN_BYTES && finalCompressed > 0 && total / finalCompressed > MAX_COMPRESSION_RATIO) {
                throw DataBackupException("备份条目压缩比异常：${entry.name}")
            }
            checkCumulativeCompressionRatio(
                entryName = entry.name,
                cumulativeUncompressed = totalWrittenBeforeEntry + total,
                entryCompressedSize = finalCompressed,
                totalDeclaredCompressedBeforeEntry = totalDeclaredCompressedBeforeEntry,
                archiveStartCompressed = archiveStartCompressed,
                compressedBytesRead = compressedBytesRead,
            )
            return total
        } catch (e: Throwable) {
            target.delete()
            throw e
        }
    }

    private fun checkLiveCompressionRatio(
        entry: ZipEntry,
        uncompressedSoFar: Long,
        startCompressed: Long?,
        compressedBytesRead: (() -> Long)?,
    ) {
        if (uncompressedSoFar <= RATIO_CHECK_MIN_BYTES) return
        val compressedSoFar = when {
            entry.compressedSize > 0L -> entry.compressedSize
            startCompressed != null && compressedBytesRead != null ->
                (compressedBytesRead() - startCompressed + ZIP_PUSHBACK_SLACK).coerceAtLeast(1L)
            else -> return
        }
        if (uncompressedSoFar / compressedSoFar > MAX_COMPRESSION_RATIO) {
            throw DataBackupException("备份条目压缩比异常：${entry.name}")
        }
    }

    private fun checkCumulativeCompressionRatio(
        entryName: String,
        cumulativeUncompressed: Long,
        entryCompressedSize: Long,
        totalDeclaredCompressedBeforeEntry: Long,
        archiveStartCompressed: Long?,
        compressedBytesRead: (() -> Long)?,
    ) {
        if (cumulativeUncompressed <= RATIO_CHECK_MIN_BYTES) return
        val cumulativeCompressed = when {
            archiveStartCompressed != null && compressedBytesRead != null ->
                (compressedBytesRead() - archiveStartCompressed + ZIP_PUSHBACK_SLACK).coerceAtLeast(1L)
            entryCompressedSize >= 0L && totalDeclaredCompressedBeforeEntry >= 0L ->
                (totalDeclaredCompressedBeforeEntry + entryCompressedSize).coerceAtLeast(1L)
            else -> return
        }
        if (cumulativeUncompressed / cumulativeCompressed > MAX_COMPRESSION_RATIO) {
            throw DataBackupException("备份累计压缩比异常：$entryName")
        }
    }

    private fun normEntryKey(path: String): String = path.lowercase(Locale.ROOT)

    private fun verifySections(actual: List<BackupSection>, expected: List<BackupSection>) {
        val actualMap = actual.associateBy { it.name }
        val expectedMap = linkedMapOf<String, BackupSection>()
        expected.forEach { section ->
            val canonical = BackupZip.canonicalSection(section.name)
            if (expectedMap.put(canonical, section) != null) {
                throw DataBackupException("备份段清单存在重复分段：$canonical")
            }
        }
        // 允许跨核备份省略空分段（fileCount == 0），但非空实际分段必须出现在 manifest 中且哈希精确匹配。
        actualMap.forEach { (name, got) ->
            if (got.fileCount > 0 && name !in expectedMap) {
                throw DataBackupException("备份段清单不一致：缺少 $name")
            }
        }
        expectedMap.forEach { (canonical, section) ->
            val got = actualMap[canonical]
                ?: throw DataBackupException("备份段清单不一致：未解出 ${section.name}")
            if (got.fileCount != section.fileCount || got.bytes != section.bytes || got.sha256 != section.sha256) {
                throw DataBackupException("备份段校验失败：${section.name}")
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

    private fun stageRelativePath(name: String): String = when {
        name == "databases" -> "db"
        name.startsWith("databases/") -> "db/${name.removePrefix("databases/")}"
        else -> name
    }

    private fun validateDirectoryEntry(name: String) {
        if (name == "files" || name == "db" || name == "databases" || name == "datastore" || name == "shared_prefs") {
            return
        }
        val section = BackupZip.sectionOf("$name/")
            ?: throw DataBackupException("备份包含未知目录：$name/")
        if (section in flatDirectorySections && name != section) {
            throw DataBackupException("备份包含非法目录：$name/")
        }
    }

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

    private fun normalize(raw: String, isDirectory: Boolean = false): String {
        if (raw.isBlank() || raw.startsWith("/") || raw.startsWith("\\") || raw.contains('\u0000')) {
            throw DataBackupException("备份包含非法路径")
        }
        val unified = raw.replace('\\', '/')
        val trimmed = if (isDirectory && unified.endsWith('/')) unified.dropLast(1) else unified
        val parts = trimmed.split('/')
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

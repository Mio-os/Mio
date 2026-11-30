package com.mine.mio.core.backup

import com.mine.mio.core.database.db.MioDatabase
import com.mine.mio.core.database.db.UsageDatabase
import com.mine.mio.core.database.db.VideoDatabase
import com.mine.mio.core.knowledge.db.KnowledgeDatabase
import com.mine.mio.core.memory.db.MemoryDatabase
import com.mine.mio.core.model.BackupSection
import com.mine.mio.core.model.DataBackupManifest
import com.mine.mio.core.model.DataBackupProgress
import java.io.File

// 冻结窗口内快照：五库 checkpoint/复制/自校验 + 设置 + 媒体目录文件
class SnapshotTaker(
    private val hostInfo: BackupHostInfo,
    private val paths: BackupPaths,
    private val mainDb: MioDatabase,
    private val memoryDb: MemoryDatabase,
    private val knowledgeDb: KnowledgeDatabase,
    private val videoDb: VideoDatabase,
    private val usageDb: UsageDatabase,
) {

    data class Result(
        val manifest: DataBackupManifest,
        val totalBytes: Long,
    )

    suspend fun snapshot(
        stagingRoot: File,
        encrypted: Boolean,
        onProgress: (DataBackupProgress) -> Unit,
    ): Result {
        if (stagingRoot.exists()) stagingRoot.deleteRecursively()
        stagingRoot.mkdirs()
        val dbDir = File(stagingRoot, "db").also { it.mkdirs() }
        val datastoreDir = File(stagingRoot, "datastore").also { it.mkdirs() }
        val prefsDir = File(stagingRoot, "shared_prefs").also { it.mkdirs() }

        val dbResults = listOf(
            DbSnapshot.snapshot(mainDb, paths.database(BackupPaths.MAIN_DB), BackupPaths.MAIN_DB, dbDir),
            DbSnapshot.snapshot(memoryDb, paths.database(BackupPaths.MEMORY_DB), BackupPaths.MEMORY_DB, dbDir),
            DbSnapshot.snapshot(videoDb, paths.database(BackupPaths.VIDEO_DB), BackupPaths.VIDEO_DB, dbDir),
            DbSnapshot.snapshot(knowledgeDb, paths.database(BackupPaths.KNOWLEDGE_DB), BackupPaths.KNOWLEDGE_DB, dbDir),
            DbSnapshot.snapshot(usageDb, paths.database(BackupPaths.USAGE_DB), BackupPaths.USAGE_DB, dbDir),
        )
        onProgress(DataBackupProgress.Snapshot("db", dbResults.sumOf { it.info.bytes }, 0))

        copyFiles(paths.datastoreDir, datastoreDir) { it.name.endsWith(".preferences_pb") }
        onProgress(DataBackupProgress.Snapshot("datastore", 0, 0))
        copyFiles(paths.sharedPrefsDir, prefsDir) { it.name.endsWith(".xml") }
        onProgress(DataBackupProgress.Snapshot("shared_prefs", 0, 0))

        paths.mediaDirs.forEach { (name, source) ->
            val target = File(stagingRoot, "files/$name").also { it.mkdirs() }
            copyTree(source, target)
            onProgress(DataBackupProgress.Snapshot("files/$name", 0, 0))
        }

        val sections = ZipGuard.SECTIONS.map { section ->
            val files = filesOf(File(stagingRoot, section))
            BackupSection(
                name = section,
                fileCount = files.size,
                bytes = files.sumOf { it.length() },
                sha256 = SectionHasher.hash(files, stagingRoot),
            )
        }
        val databases = dbResults.map { it.info }
        val manifest = DataBackupManifest(
            formatVersion = 2,
            appVersionName = hostInfo.appVersionName,
            appVersionCode = hostInfo.appVersionCode,
            exportedAt = System.currentTimeMillis(),
            device = hostInfo.device,
            filesDir = paths.filesDir.absolutePath,
            encrypted = encrypted,
            databases = databases,
            sections = sections,
        )
        val total = sections.sumOf { it.bytes }
        return Result(manifest, total)
    }

    private fun copyFiles(source: File?, target: File, predicate: (File) -> Boolean) {
        if (source == null || !source.isDirectory) return
        source.listFiles()?.filter { it.isFile && predicate(it) }?.forEach { file ->
            ensureBackupNotCancelled()
            file.copyTo(File(target, file.name), overwrite = true)
        }
    }

    private fun copyTree(source: File, target: File) {
        if (!source.isDirectory) return
        source.walkTopDown().forEach { file ->
            ensureBackupNotCancelled()
            val relative = file.relativeTo(source).invariantSeparatorsPath
            if (relative.isEmpty()) return@forEach
            val dest = File(target, relative)
            if (file.isDirectory) {
                dest.mkdirs()
            } else if (file.isFile) {
                dest.parentFile?.mkdirs()
                file.copyTo(dest, overwrite = true)
            }
        }
    }

    private fun filesOf(sectionDir: File): List<File> =
        if (!sectionDir.isDirectory) emptyList()
        else sectionDir.walkTopDown().filter { it.isFile }.toList()
}
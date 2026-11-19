package com.mine.minechat.core.backup

import android.content.Context
import android.os.Build
import com.mine.minechat.core.database.db.MineChatDatabase
import com.mine.minechat.core.domain.repository.DataBackupException
import com.mine.minechat.core.knowledge.db.KnowledgeDatabase
import com.mine.minechat.core.memory.db.MemoryDatabase
import com.mine.minechat.core.model.BackupDatabaseInfo
import com.mine.minechat.core.model.BackupSection
import com.mine.minechat.core.model.DataBackupManifest
import com.mine.minechat.core.model.DataBackupProgress
import java.io.File

// 冻结窗口内快照：三库 checkpoint/复制/自校验 + 设置 + 四目录文件
class SnapshotTaker(
    private val context: Context,
    private val paths: BackupPaths,
    private val mainDb: MineChatDatabase,
    private val memoryDb: MemoryDatabase,
    private val knowledgeDb: KnowledgeDatabase,
    private val videoDb: com.mine.minechat.core.database.db.VideoDatabase,
) {

    data class Result(
        val manifest: DataBackupManifest,
        val totalBytes: Long,
    )

    fun snapshot(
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
            DbSnapshot.snapshot(mainDb.openHelper.writableDatabase, BackupPaths.MAIN_DB, dbDir),
            DbSnapshot.snapshot(memoryDb.openHelper.writableDatabase, BackupPaths.MEMORY_DB, dbDir),
            DbSnapshot.snapshot(videoDb.openHelper.writableDatabase, BackupPaths.VIDEO_DB, dbDir),
            DbSnapshot.snapshot(knowledgeDb.openHelper.writableDatabase, BackupPaths.KNOWLEDGE_DB, dbDir),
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
            appVersionName = appVersionName(),
            appVersionCode = appVersionCode(),
            exportedAt = System.currentTimeMillis(),
            device = "${Build.MANUFACTURER} ${Build.MODEL}".trim(),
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

    private fun appVersionName(): String = runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: ""
    }.getOrDefault("")

    private fun appVersionCode(): Long = runCatching {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode
        else @Suppress("DEPRECATION") info.versionCode.toLong()
    }.getOrDefault(0L)
}
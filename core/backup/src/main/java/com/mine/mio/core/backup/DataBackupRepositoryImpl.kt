package com.mine.mio.core.backup

import com.mine.mio.core.database.db.MioDatabase
import com.mine.mio.core.database.db.RuntimeLogDatabase
import com.mine.mio.core.database.db.UsageDatabase
import com.mine.mio.core.domain.MaintenanceGate
import com.mine.mio.core.domain.repository.DataBackupException
import com.mine.mio.core.domain.repository.DataBackupRepository
import com.mine.mio.core.knowledge.db.KnowledgeDatabase
import com.mine.mio.core.memory.db.MemoryDatabase
import com.mine.mio.core.model.BackupDatabaseInfo
import com.mine.mio.core.model.BackupSectionEstimate
import com.mine.mio.core.model.DATA_BACKUP_FORMAT_VERSION
import com.mine.mio.core.model.DataBackupEstimate
import com.mine.mio.core.model.DataBackupInspection
import com.mine.mio.core.model.DataBackupManifest
import com.mine.mio.core.model.DataBackupProgress
import com.mine.mio.core.model.DataBackupResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipInputStream

// 四核心业务库 + 设置 + 附件的整机备份/覆盖恢复（纯 JVM 标准 ZIP，Android 与无头服务端共用；runtime.db 运行日志默认不备份）
class DataBackupRepositoryImpl(
    private val paths: BackupPaths,
    private val mainDb: MioDatabase,
    private val memoryDb: MemoryDatabase,
    private val knowledgeDb: KnowledgeDatabase,
    private val usageDb: UsageDatabase,
    private val snapshotTaker: SnapshotTaker,
    private val runtimeLogDb: RuntimeLogDatabase? = null,
) : DataBackupRepository {

    private val mutex = Mutex()
    private val stateMachine = RestoreStateMachine(paths)

    override suspend fun estimate(): DataBackupEstimate = withContext(Dispatchers.IO) {
        val sections = mutableListOf<BackupSectionEstimate>()
        val dbFiles = BackupPaths.DB_NAMES.flatMap { name ->
            listOf(
                paths.database(name),
                File(paths.databasesDir, "$name-wal"),
                File(paths.databasesDir, "$name-shm"),
            )
        }.filter { it.isFile }
        sections += section("db", dbFiles)
        sections += section("datastore", filesUnder(paths.datastoreDir, ".preferences_pb"))
        sections += section("shared_prefs", filesUnder(paths.sharedPrefsDir, ".xml"))
        paths.mediaDirs.forEach { (name, dir) ->
            sections += section("files/$name", filesUnder(dir, null))
        }
        DataBackupEstimate(
            totalBytes = sections.sumOf { it.bytes },
            sections = sections,
        )
    }

    override suspend fun inspect(input: InputStream): DataBackupInspection =
        withContext(Dispatchers.IO) {
            val zip = ZipInputStream(BufferedInputStream(input, 64 * 1024))
            val manifest = try {
                BackupZip.readManifest(zip)
            } finally {
                // 预览只消费 manifest；不关闭底层流（由调用方 use 关闭）。
                runCatching { zip.closeEntry() }
            }
            validateManifest(manifest)
            DataBackupInspection(
                manifest = manifest,
                formatVersion = manifest.formatVersion,
            )
        }

    override suspend fun exportTo(
        output: OutputStream,
        onProgress: (DataBackupProgress) -> Unit,
    ): DataBackupResult = withContext(Dispatchers.IO) {
        mutex.withLock {
            MaintenanceGate.enter()
            val work = paths.newWorkDir(paths.backupRoot)
            try {
                val staging = File(work, "staging")
                ensureBackupNotCancelled()
                onProgress(DataBackupProgress.Preparing)
                val snapshot = com.mine.mio.core.domain.generation.VideoMaintenance.lock.withLock {
                    snapshotTaker.snapshot(
                        stagingRoot = staging,
                        onProgress = onProgress,
                    )
                }
                onProgress(DataBackupProgress.Freezing)
                val counting = CountingOutputStream(output)
                BackupZip.write(
                    stagingDir = staging,
                    manifest = snapshot.manifest,
                    output = counting,
                    onProgress = { done ->
                        onProgress(DataBackupProgress.Packing(done, snapshot.totalBytes))
                    },
                )
                counting.flush()
                DataBackupResult.Exported(counting.count)
            } finally {
                runCatching { work.deleteRecursively() }
                MaintenanceGate.exit()
            }
        }
    }

    override suspend fun importFrom(
        input: InputStream,
        onProgress: (DataBackupProgress) -> Unit,
    ): DataBackupResult = withContext(Dispatchers.IO) {
        mutex.withLock {
            MaintenanceGate.enter()
            val work = paths.newWorkDir(paths.restoreRoot)
            val staging = File(work, "staging")
            var dbsClosed = false
            try {
                onProgress(DataBackupProgress.Preparing)
                val zip = CountingZipInputStream(BufferedInputStream(input, 64 * 1024))
                val manifest = BackupZip.readManifest(zip)
                validateManifest(manifest)
                onProgress(DataBackupProgress.Freezing)
                val extracted = try {
                    ZipGuard.extract(zip, staging, manifest)
                } finally {
                    runCatching { zip.close() }
                }
                ensureBackupNotCancelled()
                verifyStagedDatabases(extracted.dbFiles, manifest.databases)
                pauseRestoredImageJobs(staging.resolve("files/comfy-image-jobs"))
                extracted.dbFiles[BackupPaths.MAIN_DB]?.let(::pauseRestoredVideos)
                val restoreDbs = manifest.databases.map { it.name }.toSet()
                // 关库前先按 manifest 校验暂存目标与恢复锁状态，避免关掉在线 Room 后才发现缺少必需库。
                stateMachine.validateStaging(staging, restoreDbs)
                onProgress(DataBackupProgress.Packing(extracted.totalBytes, extracted.totalBytes))
                ensureBackupNotCancelled()

                // 关键：先关库，再替换文件；DataStore 在进程退出前不再写。
                // 从这一行起无论成败都不能再返回普通 Failed —— Room 已关闭，必须重启。
                com.mine.mio.core.domain.generation.VideoMaintenance.lock.withLock {
                    com.mine.mio.core.domain.generation.VideoMaintenance.imageRecords.withLock {
                        dbsClosed = true
                        runtimeLogDb?.close()
                        usageDb.close()
                        mainDb.close()
                        memoryDb.close()
                        knowledgeDb.close()
                        val applied = runCatching { stateMachine.apply(staging, restoreDbs) }
                        if (applied.isSuccess) {
                            DataBackupResult.NeedsRestart()
                        } else {
                            val phase = RestoreFiles.readState(paths)?.phase
                            val rolledBack = phase == com.mine.mio.core.model.RestorePhase.COMMITTED ||
                                runCatching { stateMachine.rollback() }.isSuccess
                            DataBackupResult.NeedsRestart(
                                message = if (rolledBack) {
                                    "恢复失败，已回滚到恢复前数据；请重新打开应用"
                                } else {
                                    "恢复失败且回滚未完成；请重新打开应用检查数据"
                                },
                            )
                        }
                    }
                }
            } catch (e: Exception) {
                runCatching { RestoreFiles.deleteRecursively(staging) }
                if (dbsClosed) {
                    runCatching { stateMachine.rollback() }
                    DataBackupResult.NeedsRestart("恢复中断，已尝试回滚；请重新打开应用")
                } else {
                    if (e is CancellationException) throw e
                    if (e is DataBackupException) throw e
                    throw DataBackupException("恢复失败：${e.message ?: e.javaClass.simpleName}", e)
                }
            } finally {
                MaintenanceGate.exit()
            }
        }
    }

    override fun cancel() {
        MaintenanceGate.cancel()
    }

    private suspend fun validateManifest(manifest: DataBackupManifest) {
        if (manifest.formatVersion != DATA_BACKUP_FORMAT_VERSION) {
            throw DataBackupException("不支持的备份格式版本：v${manifest.formatVersion}")
        }
        val knownDbs = BackupPaths.DB_NAMES.toSet()
        val got = manifest.databases.map { it.name }.toSet()
        if (got.isEmpty() || !got.all { it in knownDbs }) {
            throw DataBackupException("备份数据库清单不合法：$got")
        }
        val missingCore = BackupPaths.CORE_DB_NAMES.filter { it !in got }
        if (missingCore.isNotEmpty()) {
            throw DataBackupException("备份缺少核心数据库：$missingCore")
        }
        val live = mapOf<String, androidx.room.RoomDatabase>(
            BackupPaths.MAIN_DB to mainDb,
            BackupPaths.MEMORY_DB to memoryDb,
            BackupPaths.KNOWLEDGE_DB to knowledgeDb,
            BackupPaths.USAGE_DB to usageDb,
        )
        manifest.databases.forEach { info ->
            val db = live[info.name] ?: throw DataBackupException("未知数据库：${info.name}")
            val (version, identity) = DbSnapshot.readVersionAndIdentity(db)
            val identityMismatch = info.identityHash.isNotEmpty() && identity != info.identityHash
            if (version != info.schemaVersion || identityMismatch) {
                throw DataBackupException(
                    "备份版本不匹配：${info.name} 备份 v${info.schemaVersion}，当前 v$version",
                )
            }
        }
        val knownSections = ZipGuard.ALL_KNOWN_SECTIONS
        val gotSections = manifest.sections.map { it.name }.toSet()
        if (!gotSections.all { it in knownSections }) {
            throw DataBackupException("备份段清单包含未知分段：$gotSections")
        }
        val canonicalSections = manifest.sections.map { BackupZip.canonicalSection(it.name) }
        if (canonicalSections.size != canonicalSections.toSet().size) {
            throw DataBackupException("备份段清单存在重复分段：$gotSections")
        }
    }

    private fun verifyStagedDatabases(files: Map<String, File>, expected: List<BackupDatabaseInfo>) {
        expected.forEach { info ->
            val file = files[info.name] ?: throw DataBackupException("备份缺少数据库：${info.name}")
            DbSnapshot.verify(file, info.schemaVersion, info.identityHash)
        }
    }

    private fun section(name: String, files: List<File>): BackupSectionEstimate =
        BackupSectionEstimate(
            name = name,
            bytes = files.sumOf { it.length() },
            fileCount = files.size,
        )

    private fun filesUnder(dir: File, suffix: String?): List<File> {
        if (!dir.isDirectory) return emptyList()
        return dir.walkTopDown()
            .filter { it.isFile && (suffix == null || it.name.endsWith(suffix)) }
            .toList()
    }

    private class CountingOutputStream(private val delegate: OutputStream) : OutputStream() {
        var count: Long = 0
            private set

        override fun write(b: Int) {
            delegate.write(b)
            count++
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            delegate.write(b, off, len)
            count += len
        }

        override fun flush() = delegate.flush()

        override fun close() = delegate.close()
    }
}

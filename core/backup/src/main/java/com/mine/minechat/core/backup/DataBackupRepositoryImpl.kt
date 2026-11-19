package com.mine.minechat.core.backup

import android.content.Context
import com.mine.minechat.core.database.db.MineChatDatabase
import com.mine.minechat.core.domain.MaintenanceGate
import com.mine.minechat.core.domain.repository.DataBackupException
import com.mine.minechat.core.domain.repository.DataBackupRepository
import com.mine.minechat.core.knowledge.db.KnowledgeDatabase
import com.mine.minechat.core.memory.db.MemoryDatabase
import com.mine.minechat.core.model.BackupDatabaseInfo
import com.mine.minechat.core.model.BackupSection
import com.mine.minechat.core.model.BackupSectionEstimate
import com.mine.minechat.core.model.DataBackupEstimate
import com.mine.minechat.core.model.DataBackupInspection
import com.mine.minechat.core.model.DataBackupManifest
import com.mine.minechat.core.model.DataBackupPeek
import com.mine.minechat.core.model.DataBackupProgress
import com.mine.minechat.core.model.DataBackupResult
import com.mine.minechat.core.model.RestoreReport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipInputStream

// 三库 + 设置 + 附件的整机备份/覆盖恢复
class DataBackupRepositoryImpl(
    private val context: Context,
    private val paths: BackupPaths,
    private val mainDb: MineChatDatabase,
    private val memoryDb: MemoryDatabase,
    private val knowledgeDb: KnowledgeDatabase,
    private val videoDb: com.mine.minechat.core.database.db.VideoDatabase,
    private val snapshotTaker: SnapshotTaker,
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

    override suspend fun peek(input: InputStream): DataBackupPeek = withContext(Dispatchers.IO) {
        val header = BackupCrypto.peek(input)
        DataBackupPeek(encrypted = header.encrypted, formatVersion = header.formatVersion)
    }

    override suspend fun inspect(input: InputStream, passphrase: String?): DataBackupInspection =
        withContext(Dispatchers.IO) {
            val opened = BackupCrypto.open(input, passphrase)
            val zip = ZipInputStream(opened.payload)
            val manifest = try {
                BackupZip.readManifest(zip)
            } finally {
                // 预览只消费 manifest；不关闭 zip，避免把整包解密/排干，底层流由调用方 use 关闭。
                runCatching { zip.closeEntry() }
            }
            if (manifest.encrypted != opened.header.encrypted) {
                throw DataBackupException("备份头与 manifest 的加密标识不一致")
            }
            validateManifest(manifest)
            DataBackupInspection(
                manifest = manifest,
                encrypted = opened.header.encrypted,
                formatVersion = opened.header.formatVersion,
            )
        }

    override suspend fun exportTo(
        output: OutputStream,
        passphrase: String?,
        onProgress: (DataBackupProgress) -> Unit,
    ): DataBackupResult = withContext(Dispatchers.IO) {
        mutex.withLock {
            MaintenanceGate.enter()
            val work = paths.newWorkDir(paths.backupRoot)
            try {
                val staging = File(work, "staging")
                val payload = File(work, "payload.zip")
                ensureBackupNotCancelled()
                onProgress(DataBackupProgress.Preparing)
                val snapshot = com.mine.minechat.core.domain.generation.VideoMaintenance.lock.withLock {
                    snapshotTaker.snapshot(
                        stagingRoot = staging,
                        encrypted = !passphrase.isNullOrBlank(),
                        onProgress = onProgress,
                    )
                }
                onProgress(DataBackupProgress.Freezing)
                FileOutputStream(payload).use { fileOut ->
                    BackupZip.write(staging, snapshot.manifest, fileOut)
                }
                val counting = CountingOutputStream(output)
                payload.inputStream().use { input ->
                    BackupCrypto.write(
                        input = input,
                        inputSize = payload.length(),
                        output = counting,
                        passphrase = passphrase ?: "",
                        onProgress = { done ->
                            onProgress(DataBackupProgress.Encrypting(done, payload.length()))
                        },
                    )
                }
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
        passphrase: String?,
        onProgress: (DataBackupProgress) -> Unit,
    ): DataBackupResult = withContext(Dispatchers.IO) {
        mutex.withLock {
            MaintenanceGate.enter()
            val work = paths.newWorkDir(paths.restoreRoot)
            val staging = File(work, "staging")
            var dbsClosed = false
            try {
                onProgress(DataBackupProgress.Preparing)
                val opened = BackupCrypto.open(input, passphrase)
                val zip = ZipInputStream(opened.payload)
                val manifest = BackupZip.readManifest(zip)
                if (manifest.encrypted != opened.header.encrypted) {
                    throw DataBackupException("备份头与 manifest 的加密标识不一致")
                }
                validateManifest(manifest)
                onProgress(DataBackupProgress.Freezing)
                val extracted = try {
                    val result = ZipGuard.extract(zip, staging, manifest)
                    // 解包成功后必须验尾；失败（尾部截断/多余密文）在关库之前中止，绝不落库。
                    opened.finish()
                    result
                } finally {
                    runCatching { zip.close() }
                }
                ensureBackupNotCancelled()
                verifyStagedDatabases(extracted.dbFiles, manifest.databases)
                pauseRestoredImageJobs(staging.resolve("files/comfy-image-jobs"))
                extracted.dbFiles[BackupPaths.VIDEO_DB]?.let(::pauseRestoredVideos)
                onProgress(DataBackupProgress.Packing(extracted.totalBytes, extracted.totalBytes))
                ensureBackupNotCancelled()

                // 关键：先关库，再替换文件；DataStore 在进程退出前不再写。
                // 从这一行起无论成败都不能再返回普通 Failed —— Room 已关闭，必须重启。
                com.mine.minechat.core.domain.generation.VideoMaintenance.lock.withLock {
                    dbsClosed = true
                    videoDb.close()
                    mainDb.close()
                    memoryDb.close()
                    knowledgeDb.close()
                    val applied = runCatching { stateMachine.apply(staging) }
                    if (applied.isSuccess) {
                        DataBackupResult.NeedsRestart()
                    } else {
                        val phase = RestoreFiles.readState(paths)?.phase
                        val rolledBack = phase == com.mine.minechat.core.model.RestorePhase.COMMITTED ||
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

    override fun lastRestoreReport(): RestoreReport? = RestoreFiles.readReport(paths)

    private fun validateManifest(manifest: DataBackupManifest) {
        if (manifest.formatVersion != 2) {
            throw DataBackupException("不支持的备份格式版本：${manifest.formatVersion}")
        }
        if (manifest.filesDir != paths.filesDir.absolutePath) {
            throw DataBackupException("备份来自不同的应用数据目录，不能直接恢复")
        }
        val expected = setOf(BackupPaths.MAIN_DB, BackupPaths.MEMORY_DB, BackupPaths.KNOWLEDGE_DB)
        val got = manifest.databases.map { it.name }.toSet()
        if (got != expected && got != expected + BackupPaths.VIDEO_DB) {
            throw DataBackupException("备份数据库清单不完整：$got")
        }
        val live = mapOf(
            BackupPaths.MAIN_DB to mainDb.openHelper.writableDatabase,
            BackupPaths.MEMORY_DB to memoryDb.openHelper.writableDatabase,
            BackupPaths.VIDEO_DB to videoDb.openHelper.writableDatabase,
            BackupPaths.KNOWLEDGE_DB to knowledgeDb.openHelper.writableDatabase,
        )
        manifest.databases.forEach { info ->
            val db = live[info.name] ?: throw DataBackupException("未知数据库：${info.name}")
            val (version, identity) = DbSnapshot.readVersionAndIdentity(db)
            if (version != info.schemaVersion || identity != info.identityHash) {
                throw DataBackupException(
                    "备份版本不匹配：${info.name} 备份 v${info.schemaVersion}，当前 v$version",
                )
            }
        }
        val expectedSections = ZipGuard.SECTIONS.toSet().let { if (BackupPaths.VIDEO_DB in got) it else it - "files/videos/works" }
        val gotSections = manifest.sections.map { it.name }.toSet()
        if (gotSections != expectedSections) {
            throw DataBackupException("备份段清单不完整：$gotSections")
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
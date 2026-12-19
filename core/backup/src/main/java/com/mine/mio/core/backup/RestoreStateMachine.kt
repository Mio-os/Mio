package com.mine.mio.core.backup

import com.mine.mio.core.domain.repository.DataBackupException
import com.mine.mio.core.model.RestorePhase
import com.mine.mio.core.model.RestoreReport
import java.io.File

// 日志式文件替换：先移旧到 .rollback 再移新到目标；每步先写状态/日志再执行，
// 崩溃后由 RestoreReconciler 逆序回放，保证要么完整旧态、要么完整新态
class RestoreStateMachine(private val paths: BackupPaths) {

    data class Result(
        val phase: RestorePhase,
        val report: RestoreReport,
    )

    fun validateStaging(
        stagingRoot: File,
        requiredDatabases: Set<String> = BackupPaths.DB_NAMES.toSet(),
    ) {
        if (RestoreFiles.readState(paths) != null) {
            throw DataBackupException("存在未完成的恢复，请先重启应用")
        }
        if (requiredDatabases.isEmpty() || !requiredDatabases.all { it in BackupPaths.DB_NAMES }) {
            throw DataBackupException("恢复数据库清单不合法：$requiredDatabases")
        }
        requiredDatabases.forEach { name ->
            val staged = File(stagingRoot, "db/$name")
            if (!staged.isFile) {
                throw DataBackupException("暂存缺少必需文件：$name")
            }
        }
    }

    fun apply(
        stagingRoot: File,
        requiredDatabases: Set<String> = BackupPaths.DB_NAMES.toSet(),
    ): Result {
        validateStaging(stagingRoot, requiredDatabases)
        // 新恢复不应继承上一次失败留下的日志。
        paths.journalFile.delete()
        val ts = System.currentTimeMillis()
        val rollbackRoot = File(paths.rollbackRoot, ts.toString()).also { it.mkdirs() }
        val targets = buildTargets(stagingRoot, rollbackRoot, requiredDatabases)

        var state = RestoreState(
            phase = RestorePhase.PREPARED,
            ts = ts,
            stagingDir = stagingRoot.absolutePath,
            rollbackDir = rollbackRoot.absolutePath,
            journalPath = paths.journalFile.absolutePath,
            reportPath = paths.lastReportFile.absolutePath,
        )
        RestoreFiles.writeState(paths, state)

        state = state.copy(phase = RestorePhase.ROLLBACK_READY)
        RestoreFiles.writeState(paths, state)
        targets.forEach { target ->
            if (target.target.exists()) {
                // 先记账再动文件：崩在 move 中途也能由日志逆序找回。
                RestoreFiles.appendJournal(
                    paths,
                    JournalEntry("MOVED", target.target.absolutePath, target.rollback.absolutePath),
                )
                move(target.target, target.rollback)
            }
        }

        state = state.copy(phase = RestorePhase.APPLYING)
        RestoreFiles.writeState(paths, state)
        targets.forEach { target ->
            if (target.staged.exists()) {
                RestoreFiles.appendJournal(paths, JournalEntry("ADDED", target.target.absolutePath))
                move(target.staged, target.target)
            }
        }

        state = state.copy(phase = RestorePhase.COMMITTED)
        RestoreFiles.writeState(paths, state)
        val report = RestoreReport(
            status = "success",
            message = "恢复完成，请重新打开应用",
            timestamp = System.currentTimeMillis(),
        )
        RestoreFiles.writeReport(paths, report)
        return Result(RestorePhase.COMMITTED, report)
    }

    fun rollback(reason: String = "恢复失败，已自动回滚到恢复前状态"): RestoreReport {
        val entries = RestoreFiles.readJournal(paths)
        entries.asReversed().forEach { entry ->
            val target = File(entry.target)
            when (entry.type) {
                "ADDED" -> if (target.exists()) target.deleteRecursively()
                "MOVED" -> {
                    val rollback = entry.rollback?.let(::File) ?: return@forEach
                    if (rollback.exists()) {
                        if (target.exists()) target.deleteRecursively()
                        target.parentFile?.mkdirs()
                        move(rollback, target)
                    }
                }
            }
        }
        val state = RestoreFiles.readState(paths)
        state?.let { RestoreFiles.deleteRecursively(File(it.stagingDir)) }
        state?.let { RestoreFiles.deleteRecursively(File(it.rollbackDir)) }
        paths.rollbackRoot.delete()
        RestoreFiles.clearState(paths)
        val report = RestoreReport(
            status = "rolled_back",
            message = reason,
            timestamp = System.currentTimeMillis(),
        )
        RestoreFiles.writeReport(paths, report)
        return report
    }

    fun cleanupCommitted(): RestoreReport {
        val state = RestoreFiles.readState(paths)
        state?.let {
            RestoreFiles.deleteRecursively(File(it.stagingDir))
            RestoreFiles.deleteRecursively(File(it.rollbackDir))
        }
        paths.rollbackRoot.delete()
        RestoreFiles.clearState(paths)
        return RestoreFiles.readReport(paths) ?: RestoreReport(
            status = "success",
            message = "恢复完成",
            timestamp = System.currentTimeMillis(),
        )
    }

    fun cleanupPrepared(): RestoreReport {
        val state = RestoreFiles.readState(paths)
        state?.let { RestoreFiles.deleteRecursively(File(it.stagingDir)) }
        RestoreFiles.clearState(paths)
        val report = RestoreReport(
            status = "aborted",
            message = "恢复未开始，现有数据未改动",
            timestamp = System.currentTimeMillis(),
        )
        RestoreFiles.writeReport(paths, report)
        return report
    }

    private data class Target(
        val target: File,
        val staged: File,
        val rollback: File,
        val required: Boolean,
    )

    private fun buildTargets(
        stagingRoot: File,
        rollbackRoot: File,
        requiredDatabases: Set<String>,
    ): List<Target> {
        val targets = mutableListOf<Target>()
        BackupPaths.DB_NAMES.forEach { name ->
            if (name !in requiredDatabases) return@forEach
            targets += Target(
                target = paths.database(name),
                staged = File(stagingRoot, "db/$name"),
                rollback = File(rollbackRoot, "db/$name"),
                required = true,
            )
            listOf("$name-wal", "$name-shm").forEach { sidecar ->
                targets += Target(
                    target = File(paths.databasesDir, sidecar),
                    staged = File(stagingRoot, "db/$sidecar"),
                    rollback = File(rollbackRoot, "db/$sidecar"),
                    required = false,
                )
            }
        }
        targets += Target(
            target = paths.datastoreDir,
            staged = File(stagingRoot, "datastore"),
            rollback = File(rollbackRoot, "datastore"),
            required = false,
        )
        targets += Target(
            target = paths.sharedPrefsDir,
            staged = File(stagingRoot, "shared_prefs"),
            rollback = File(rollbackRoot, "shared_prefs"),
            required = false,
        )
        paths.mediaDirs.forEach { (name, target) ->
            targets += Target(
                target = target,
                staged = File(stagingRoot, "files/$name"),
                rollback = File(rollbackRoot, "files/$name"),
                required = false,
            )
        }
        return targets
    }

    private fun move(source: File, target: File) {
        target.parentFile?.mkdirs()
        if (source.renameTo(target)) return
        if (source.isDirectory) {
            source.copyRecursively(target, overwrite = true)
            source.deleteRecursively()
        } else {
            source.copyTo(target, overwrite = true)
            source.delete()
        }
    }
}
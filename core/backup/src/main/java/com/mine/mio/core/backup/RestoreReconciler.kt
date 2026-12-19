package com.mine.mio.core.backup

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import com.mine.mio.core.domain.MaintenanceGate
import com.mine.mio.core.model.RestorePhase
import com.mine.mio.core.model.RestoreReport
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

// 导出/导入的协作取消点；只在关库替换前调用
internal fun ensureBackupNotCancelled() {
    if (MaintenanceGate.isCancelled()) throw CancellationException("已取消")
}

// 修改的是已验哈希的暂存副本。恢复事务随后把它与作品目录一起换入。
internal fun pauseRestoredVideos(file: File) {
    val conn = BundledSQLiteDriver().open(file.path)
    try {
        val hasTable = conn.prepare("SELECT 1 FROM sqlite_master WHERE type='table' AND name='video_task'")
            .use { it.step() }
        if (!hasTable) return
        conn.prepare("PRAGMA journal_mode=DELETE").use { it.step() }
        conn.execSQL(
            """UPDATE video_task SET next_at=NULL, phase=CASE WHEN remote_id='' THEN 'UNKNOWN' ELSE 'PAUSED' END,
            detail=CASE WHEN remote_id='' THEN '从备份恢复，请核对服务商记录' ELSE '从备份恢复，可继续查询原任务' END
            WHERE phase IN ('PENDING','SUBMITTING','QUEUED','RUNNING','DOWNLOADING','PAUSED')""",
        )
    } finally {
        conn.close()
        File("${file.path}-wal").delete()
        File("${file.path}-shm").delete()
    }
}

internal fun pauseRestoredImageJobs(directory: File) {
    for (file in directory.listFiles { f -> f.extension == "json" }.orEmpty()) {
        val record = Json.parseToJsonElement(file.readText()).jsonObject
        val job = record.getValue("job").jsonObject
        if (job["state"]?.jsonPrimitive?.content !in setOf("待提交", "生成中")) continue
        val paused = JsonObject(job + mapOf("state" to JsonPrimitive("已暂停"), "detail" to JsonPrimitive("从备份恢复，可手动继续")))
        file.writeText(JsonObject(record + ("job" to paused)).toString())
    }
}

// 启动对账：Koin/Room/DataStore 初始化前调用，只做文件 rename/delete；
// 返回最近一次恢复结果（无则 null），异常收敛成报告、不阻断启动
class RestoreReconciler(private val paths: BackupPaths) {

    fun reconcile(): RestoreReport? {
        val state = RestoreFiles.readState(paths)
        if (state == null) return pendingReport()
        return try {
            val machine = RestoreStateMachine(paths)
            when (state.phase) {
                RestorePhase.COMMITTED -> {
                    machine.cleanupCommitted()
                    RestoreFiles.clearReport(paths)
                    null
                }
                RestorePhase.APPLYING, RestorePhase.ROLLBACK_READY -> machine.rollback()
                RestorePhase.PREPARED -> machine.cleanupPrepared()
            }
        } catch (e: Exception) {
            val report = RestoreReport(
                status = "failed",
                message = "启动对账失败：${e.message ?: e.javaClass.simpleName}",
                timestamp = System.currentTimeMillis(),
            )
            runCatching { RestoreFiles.writeReport(paths, report) }
            report
        }
    }

    // 无状态文件时只留失败/回滚报告；旧 success 报告顺手清掉
    private fun pendingReport(): RestoreReport? {
        val report = RestoreFiles.readReport(paths) ?: return null
        if (report.status == "success") {
            RestoreFiles.clearReport(paths)
            return null
        }
        return report
    }
}

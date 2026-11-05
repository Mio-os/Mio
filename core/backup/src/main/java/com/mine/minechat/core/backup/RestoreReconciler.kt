package com.mine.minechat.core.backup

import com.mine.minechat.core.model.RestorePhase
import com.mine.minechat.core.model.RestoreReport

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
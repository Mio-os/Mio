package com.mine.minechat.core.backup

import com.mine.minechat.core.model.RestorePhase
import com.mine.minechat.core.model.RestoreReport

/**
 * 启动对账：必须在 Koin/Room/DataStore 初始化之前调用，只做文件 rename/delete。
 * 返回最近一次恢复结果（没有则 null）；任何异常都收敛成报告，不阻断启动。
 *
 * 成功走完 COMMITTED 清理后不再回显「请重新打开应用」：那条提示是给重启前看的，
 * 启动后已经完成。失败/回滚报告保留，供数据管理页提示。
 */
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

    /** 没有状态文件时只留失败/回滚/中止报告；旧版本遗留的 success 报告顺手清掉。 */
    private fun pendingReport(): RestoreReport? {
        val report = RestoreFiles.readReport(paths) ?: return null
        if (report.status == "success") {
            RestoreFiles.clearReport(paths)
            return null
        }
        return report
    }
}
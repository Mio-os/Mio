package com.mine.minechat.core.backup

import com.mine.minechat.core.model.RestorePhase
import com.mine.minechat.core.model.RestoreReport

/**
 * 启动对账：必须在 Koin/Room/DataStore 初始化之前调用，只做文件 rename/delete。
 * 返回最近一次恢复结果（没有则 null）；任何异常都收敛成报告，不阻断启动。
 */
class RestoreReconciler(private val paths: BackupPaths) {

    fun reconcile(): RestoreReport? {
        val state = RestoreFiles.readState(paths) ?: return RestoreFiles.readReport(paths)
        return try {
            val machine = RestoreStateMachine(paths)
            when (state.phase) {
                RestorePhase.COMMITTED -> machine.cleanupCommitted()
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
}
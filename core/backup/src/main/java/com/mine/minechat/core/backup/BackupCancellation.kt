package com.mine.minechat.core.backup

import com.mine.minechat.core.domain.MaintenanceGate
import kotlinx.coroutines.CancellationException

/** 导出/导入的协作取消点；只在关库替换前调用。 */
internal fun ensureBackupNotCancelled() {
    if (MaintenanceGate.isCancelled()) throw CancellationException("已取消")
}
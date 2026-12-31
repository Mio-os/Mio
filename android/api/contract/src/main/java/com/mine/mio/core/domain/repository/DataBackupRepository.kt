package com.mine.mio.core.domain.repository

import com.mine.mio.core.model.DataBackupEstimate
import com.mine.mio.core.model.DataBackupInspection
import com.mine.mio.core.model.DataBackupProgress
import com.mine.mio.core.model.DataBackupResult
import java.io.InputStream
import java.io.OutputStream

// 整机备份/恢复仓库：纯标准 ZIP，覆盖恢复语义，恢复成功后必须重启；库版本/identityHash 校验失败一律拒绝
// SAF 流由调用方打开，仓库不持有 Uri
interface DataBackupRepository {

    // 统计当前范围（四库 + 设置 + 附件）的原始字节数，用于预检与空间判断
    suspend fun estimate(): DataBackupEstimate

    // 只读 ZIP 首个条目 manifest.json；失败抛 DataBackupException（可读中文）
    suspend fun inspect(input: InputStream): DataBackupInspection

    // 导出为标准 ZIP 到 output
    suspend fun exportTo(
        output: OutputStream,
        onProgress: (DataBackupProgress) -> Unit,
    ): DataBackupResult

    // 从标准 ZIP 覆盖恢复；成功返回 NeedsRestart，校验失败在动现有数据前抛错
    suspend fun importFrom(
        input: InputStream,
        onProgress: (DataBackupProgress) -> Unit,
    ): DataBackupResult

    // 请求取消当前导出/导入；导入进入关库替换阶段后不可取消
    fun cancel()
}

// 备份域的可读异常；UI 直接展示 message
class DataBackupException(message: String, cause: Throwable? = null) : Exception(message, cause)
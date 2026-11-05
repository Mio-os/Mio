package com.mine.minechat.core.domain.repository

import com.mine.minechat.core.model.DataBackupEstimate
import com.mine.minechat.core.model.DataBackupInspection
import com.mine.minechat.core.model.DataBackupPeek
import com.mine.minechat.core.model.DataBackupProgress
import com.mine.minechat.core.model.DataBackupResult
import com.mine.minechat.core.model.RestoreReport
import java.io.InputStream
import java.io.OutputStream

// 整机备份/恢复仓库：覆盖恢复语义，恢复成功后必须重启；库版本/identityHash 校验失败一律拒绝
// SAF 流由调用方打开，仓库不持有 Uri
interface DataBackupRepository {

    // 编译当前范围（三库 + 设置 + 附件）的体积，用于预检与空间判断
    suspend fun estimate(): DataBackupEstimate

    // 只读公开头；用于在输入口令前判断备份是否加密
    suspend fun peek(input: InputStream): DataBackupPeek

    // 只读公开头 + manifest；失败抛 DataBackupException（可读中文）
    suspend fun inspect(input: InputStream, passphrase: String?): DataBackupInspection

    // 导出到 output；passphrase 为空 = 明文导出（调用方须先确认）
    suspend fun exportTo(
        output: OutputStream,
        passphrase: String?,
        onProgress: (DataBackupProgress) -> Unit,
    ): DataBackupResult

    // 从 input 覆盖恢复；成功返回 NeedsRestart，校验失败在动现有数据前抛错
    suspend fun importFrom(
        input: InputStream,
        passphrase: String?,
        onProgress: (DataBackupProgress) -> Unit,
    ): DataBackupResult

    // 请求取消当前导出/导入；导入进入关库替换阶段后不可取消
    fun cancel()

    // 最近一次启动对账结果（没有则 null）
    fun lastRestoreReport(): RestoreReport?
}

// 备份域的可读异常；UI 直接展示 message
class DataBackupException(message: String, cause: Throwable? = null) : Exception(message, cause)
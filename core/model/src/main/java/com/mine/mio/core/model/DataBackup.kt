package com.mine.mio.core.model

import kotlinx.serialization.Serializable

// 备份容器格式版本；1 = 已作废的行级 JSON 设计，编号不复用
const val DATA_BACKUP_FORMAT_VERSION = 2

// 单个 Room 库在备份里的身份信息；恢复前逐库比对
@Serializable
data class BackupDatabaseInfo(
    val name: String,
    val schemaVersion: Int,
    val identityHash: String,
    val bytes: Long,
    val sha256: String,
)

// 备份段（db / datastore / shared_prefs / files/<dir>）的清单与哈希
@Serializable
data class BackupSection(
    val name: String,
    val fileCount: Int,
    val bytes: Long,
    val sha256: String,
)

// 备份自述；第一个 zip entry，导入侧先读它再决定是否动现有数据
@Serializable
data class DataBackupManifest(
    val formatVersion: Int = DATA_BACKUP_FORMAT_VERSION,
    val appVersionName: String = "",
    val appVersionCode: Long = 0,
    val exportedAt: Long = 0,
    val device: String = "",
    val filesDir: String = "",
    val encrypted: Boolean = false,
    val databases: List<BackupDatabaseInfo> = emptyList(),
    val sections: List<BackupSection> = emptyList(),
    val refs: Map<String, Int> = emptyMap(),
)

// 导出前体积预估
@Serializable
data class DataBackupEstimate(
    val totalBytes: Long,
    val sections: List<BackupSectionEstimate>,
)

@Serializable
data class BackupSectionEstimate(
    val name: String,
    val bytes: Long,
    val fileCount: Int,
)

// 只读公开头的结果：用于在不知道口令时判断是否需要口令弹窗
@Serializable
data class DataBackupPeek(
    val encrypted: Boolean,
    val formatVersion: Int,
)

// 只读备份头 + manifest 的结果；manifest 已认证
@Serializable
data class DataBackupInspection(
    val manifest: DataBackupManifest,
    val encrypted: Boolean,
    val formatVersion: Int,
)

// 导出/导入过程中的可观察阶段
sealed interface DataBackupProgress {
    data object Preparing : DataBackupProgress
    data object Freezing : DataBackupProgress
    data class Snapshot(
        val section: String,
        val doneBytes: Long,
        val totalBytes: Long,
    ) : DataBackupProgress

    data class Packing(
        val doneBytes: Long,
        val totalBytes: Long,
    ) : DataBackupProgress

    data class Encrypting(
        val doneBytes: Long,
        val totalBytes: Long,
    ) : DataBackupProgress
}

// 导出/导入结果；导入成功一律要求重启，不做运行中热替换
@Serializable
sealed interface DataBackupResult {
    @Serializable
    @kotlinx.serialization.SerialName("exported")
    data class Exported(val bytes: Long) : DataBackupResult

    // 数据文件已动过（成功或回滚），进程必须重启；message 非空表示需向用户解释的异常结果
    @Serializable
    @kotlinx.serialization.SerialName("needs_restart")
    data class NeedsRestart(val message: String? = null) : DataBackupResult

    @Serializable
    @kotlinx.serialization.SerialName("failed")
    data class Failed(val message: String) : DataBackupResult
}

// 启动对账写下的最近一次结果，页面打开时展示一次
@Serializable
data class RestoreReport(
    val status: String,
    val message: String,
    val timestamp: Long,
)

// 恢复状态机的持久化阶段
enum class RestorePhase {
    PREPARED,
    ROLLBACK_READY,
    APPLYING,
    COMMITTED,
}

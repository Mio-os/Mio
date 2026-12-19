package com.mine.mio.core.backup

import java.io.File

// 宿主元信息（写入 manifest.json，解耦 Android Context / Build，支持纯 JVM 服务端复用）
data class BackupHostInfo(
    val appVersionName: String = "",
    val appVersionCode: Long = 0L,
    val device: String = "${System.getProperty("os.name").orEmpty()} ${System.getProperty("os.arch").orEmpty()}".trim(),
)

// 备份/恢复用到的全部路径；RestoreReconciler 只用文件，不碰 Koin/Room/DataStore
class BackupPaths(
    val filesDir: File,
    val databasesDir: File,
    val sharedPrefsDir: File,
    val datastoreDir: File = File(filesDir, DATASTORE_DIR),
) {
    val mediaDirs: Map<String, File> = MEDIA_DIR_NAMES.associateWith { File(filesDir, it) }

    val backupRoot: File = File(filesDir, BACKUP_DIR)
    val restoreRoot: File = File(filesDir, RESTORE_DIR)
    val rollbackRoot: File = File(filesDir, ROLLBACK_DIR)
    val stateRoot: File = File(filesDir, STATE_DIR)

    val stateFile: File = File(stateRoot, "state.json")
    val journalFile: File = File(stateRoot, "journal.ndjson")
    val lastReportFile: File = File(stateRoot, "last-result.json")

    fun database(name: String): File = File(databasesDir, name)

    fun newWorkDir(root: File, ts: Long = System.currentTimeMillis()): File =
        File(root, ts.toString())

    companion object {
        const val MAIN_DB = "mio.db"
        const val MEMORY_DB = "memory.db"
        const val KNOWLEDGE_DB = "knowledge.db"
        const val USAGE_DB = "usage.db"
        // 四大核心业务真相库（原 video.db 已并入 mio.db；runtime.db 为可裁剪运行轨迹日志，默认不进备份包）
        val DB_NAMES = listOf(MAIN_DB, MEMORY_DB, KNOWLEDGE_DB, USAGE_DB)
        // 跨核必需核心业务库（Rust 真核备份含此 3 库，不含 JVM 专用 usage.db）
        val CORE_DB_NAMES = listOf(MAIN_DB, MEMORY_DB, KNOWLEDGE_DB)

        const val DATASTORE_DIR = "datastore"
        const val BACKUP_DIR = ".backup"
        const val RESTORE_DIR = ".restore"
        const val ROLLBACK_DIR = ".rollback"
        const val STATE_DIR = ".backup-state"

        val MEDIA_DIR_NAMES = listOf(
            "upload",
            "avatars",
            "workspace-avatars",
            "backgrounds",
            "fonts",
            "videos/works",
            "comfy-workflows",
            "comfy-image-jobs",
            "part_blobs",
            "pet_packs",
        )
    }
}

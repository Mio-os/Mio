package com.mine.minechat.core.backup

import android.content.Context
import java.io.File

// 备份/恢复用到的全部路径；RestoreReconciler 只用文件，不碰 Koin/Room/DataStore
class BackupPaths(
    val filesDir: File,
    val databasesDir: File,
    val sharedPrefsDir: File,
) {
    val datastoreDir: File = File(filesDir, DATASTORE_DIR)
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
        const val MAIN_DB = "minechat.db"
        const val MEMORY_DB = "memory.db"
        const val KNOWLEDGE_DB = "knowledge.db"
        const val VIDEO_DB = "video.db"
        val DB_NAMES = listOf(MAIN_DB, MEMORY_DB, KNOWLEDGE_DB, VIDEO_DB)

        const val DATASTORE_DIR = "datastore"
        const val BACKUP_DIR = ".backup"
        const val RESTORE_DIR = ".restore"
        const val ROLLBACK_DIR = ".rollback"
        const val STATE_DIR = ".backup-state"

        val MEDIA_DIR_NAMES = listOf("upload", "avatars", "backgrounds", "fonts", "videos/works", "comfy-workflows", "comfy-image-jobs")

        fun from(context: Context): BackupPaths = BackupPaths(
            filesDir = context.filesDir,
            databasesDir = context.getDatabasePath(MAIN_DB).parentFile
                ?: File(context.filesDir.parentFile, "databases"),
            sharedPrefsDir = File(context.applicationInfo.dataDir, "shared_prefs"),
        )
    }
}
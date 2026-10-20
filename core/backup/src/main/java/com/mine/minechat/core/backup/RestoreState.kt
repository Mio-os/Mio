package com.mine.minechat.core.backup

import com.mine.minechat.core.domain.repository.DataBackupException
import com.mine.minechat.core.model.RestorePhase
import com.mine.minechat.core.model.RestoreReport
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream

@Serializable
data class RestoreState(
    val phase: RestorePhase,
    val ts: Long,
    val stagingDir: String,
    val rollbackDir: String,
    val journalPath: String,
    val reportPath: String,
)

@Serializable
data class JournalEntry(
    val type: String,
    val target: String,
    val rollback: String? = null,
)

/** 状态文件 / 日志 / 报告的原子写入；全部是纯文件操作，启动对账可零依赖使用。 */
object RestoreFiles {
    private val json = Json { prettyPrint = true; encodeDefaults = true; ignoreUnknownKeys = true }
    private val journalJson = Json { encodeDefaults = true; ignoreUnknownKeys = true }

    fun readState(paths: BackupPaths): RestoreState? {
        val file = paths.stateFile
        if (!file.isFile) return null
        return runCatching {
            json.decodeFromString(RestoreState.serializer(), file.readText())
        }.getOrNull()
    }

    fun writeState(paths: BackupPaths, state: RestoreState) {
        paths.stateRoot.mkdirs()
        atomicWrite(paths.stateFile, json.encodeToString(RestoreState.serializer(), state).toByteArray())
    }

    fun appendJournal(paths: BackupPaths, entry: JournalEntry) {
        paths.stateRoot.mkdirs()
        FileOutputStream(paths.journalFile, true).use { output ->
            output.write(journalJson.encodeToString(JournalEntry.serializer(), entry).toByteArray())
            output.write('\n'.code)
            output.fd.sync()
        }
    }

    fun readJournal(paths: BackupPaths): List<JournalEntry> {
        val file = paths.journalFile
        if (!file.isFile) return emptyList()
        return file.readLines().mapNotNull { line ->
            if (line.isBlank()) null
            else runCatching { journalJson.decodeFromString(JournalEntry.serializer(), line) }.getOrNull()
        }
    }

    fun writeReport(paths: BackupPaths, report: RestoreReport) {
        paths.stateRoot.mkdirs()
        atomicWrite(paths.lastReportFile, json.encodeToString(RestoreReport.serializer(), report).toByteArray())
    }

    fun readReport(paths: BackupPaths): RestoreReport? {
        val file = paths.lastReportFile
        if (!file.isFile) return null
        return runCatching {
            json.decodeFromString(RestoreReport.serializer(), file.readText())
        }.getOrNull()
    }

    fun clearReport(paths: BackupPaths) {
        paths.lastReportFile.delete()
    }

    fun clearState(paths: BackupPaths) {
        paths.stateFile.delete()
        paths.journalFile.delete()
    }

    fun atomicWrite(file: File, bytes: ByteArray) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, "${file.name}.tmp")
        FileOutputStream(tmp).use { output ->
            output.write(bytes)
            output.fd.sync()
        }
        if (!tmp.renameTo(file)) {
            tmp.copyTo(file, overwrite = true)
            tmp.delete()
        }
    }

    fun deleteRecursively(file: File) {
        if (file.exists() && !file.deleteRecursively()) {
            throw DataBackupException("无法清理暂存目录：${file.name}")
        }
    }
}
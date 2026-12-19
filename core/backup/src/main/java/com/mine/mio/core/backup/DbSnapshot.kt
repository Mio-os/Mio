package com.mine.mio.core.backup

import androidx.room.PooledConnection
import androidx.room.RoomDatabase
import androidx.room.useReaderConnection
import androidx.room.useWriterConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.mine.mio.core.domain.repository.DataBackupException
import com.mine.mio.core.model.BackupDatabaseInfo
import kotlinx.coroutines.delay
import java.io.File

// Room KMP 库冻结快照：checkpoint + 复制 + BundledSQLiteDriver 副本自校验
internal object DbSnapshot {

    data class Result(
        val info: BackupDatabaseInfo,
        val files: List<File>,
    )

    suspend fun snapshot(db: RoomDatabase, source: File, name: String, targetDir: File): Result {
        return db.useWriterConnection { conn ->
            val (version, identity) = readVersionAndIdentity(conn)
            // 关掉自动 checkpoint，避免复制主库期间 SQLite 把 WAL 页回写主库导致半旧半新；
            // 显式 TRUNCATE 后主库即完整快照，不再携带 -wal/-shm（旧 WAL 会在恢复时被移走）。
            conn.usePrepared("PRAGMA wal_autocheckpoint = 0") { it.step() }
            try {
                checkpoint(conn, name)
                if (!source.isFile) throw DataBackupException("数据库文件不存在：$name")
                targetDir.mkdirs()
                val target = File(targetDir, name)
                copy(source, target)
                verify(target, version, identity)
                val info = BackupDatabaseInfo(
                    name = name,
                    schemaVersion = version,
                    identityHash = identity,
                    bytes = target.length(),
                    sha256 = BackupZip.sha256(target),
                )
                Result(info, listOf(target))
            } finally {
                runCatching { conn.usePrepared("PRAGMA wal_autocheckpoint = 1000") { it.step() } }
            }
        }
    }

    suspend fun readVersionAndIdentity(db: RoomDatabase): Pair<Int, String> =
        db.useReaderConnection { conn -> readVersionAndIdentity(conn) }

    private suspend fun readVersionAndIdentity(conn: PooledConnection): Pair<Int, String> {
        val version = conn.usePrepared("PRAGMA user_version") { stmt ->
            if (!stmt.step()) throw DataBackupException("无法读取数据库版本")
            stmt.getInt(0)
        }
        val identity = conn.usePrepared("SELECT identity_hash FROM room_master_table LIMIT 1") { stmt ->
            if (!stmt.step()) throw DataBackupException("数据库缺少 room_master_table")
            if (stmt.isNull(0)) throw DataBackupException("数据库 identityHash 为空")
            stmt.getText(0)
        }
        return version to identity
    }

    fun verify(file: File, expectedVersion: Int, expectedIdentity: String) {
        // 副本在暂存区，走 BundledSQLiteDriver 打开校验，关闭后清理副作用 -wal/-shm。
        val conn = BundledSQLiteDriver().open(file.path)
        try {
            val rows = mutableListOf<String>()
            conn.prepare("PRAGMA integrity_check").use { stmt ->
                while (stmt.step()) {
                    rows += stmt.getText(0)
                }
            }
            val ok = rows.size == 1 && rows[0].equals("ok", ignoreCase = true)
            if (!ok) throw DataBackupException("数据库快照完整性校验失败：${file.name}")
            val version = conn.prepare("PRAGMA user_version").use { stmt ->
                if (!stmt.step()) -1 else stmt.getInt(0)
            }
            if (version != expectedVersion) {
                throw DataBackupException("数据库快照版本不一致：${file.name}（$version != $expectedVersion）")
            }
            if (expectedIdentity.isNotEmpty()) {
                val identity = conn.prepare("SELECT identity_hash FROM room_master_table LIMIT 1").use { stmt ->
                    if (!stmt.step() || stmt.isNull(0)) null else stmt.getText(0)
                }
                if (identity != expectedIdentity) {
                    throw DataBackupException("数据库快照结构不一致：${file.name}")
                }
            }
        } finally {
            conn.close()
            File("${file.path}-wal").delete()
            File("${file.path}-shm").delete()
        }
    }

    private suspend fun checkpoint(conn: PooledConnection, name: String) {
        repeat(3) { attempt ->
            val ok = conn.usePrepared("PRAGMA wal_checkpoint(TRUNCATE)") { stmt ->
                if (!stmt.step()) {
                    false
                } else {
                    stmt.getInt(0) == 0 && stmt.getInt(1) == stmt.getInt(2)
                }
            }
            if (ok) return
            if (attempt < 2) delay(100)
        }
        throw DataBackupException("数据库正忙，无法生成一致快照：$name")
    }

    private fun copy(source: File, target: File) {
        source.inputStream().use { input ->
            target.outputStream().use { output ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    ensureBackupNotCancelled()
                    val read = input.read(buffer)
                    if (read < 0) break
                    output.write(buffer, 0, read)
                }
            }
        }
    }
}

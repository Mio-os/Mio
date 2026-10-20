package com.mine.minechat.core.backup

import android.database.sqlite.SQLiteDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import com.mine.minechat.core.domain.repository.DataBackupException
import com.mine.minechat.core.model.BackupDatabaseInfo
import java.io.File

/** Room 库的冻结快照：checkpoint 结果行校验 + 复制 + 副本自校验。 */
internal object DbSnapshot {

    data class Result(
        val info: BackupDatabaseInfo,
        val files: List<File>,
    )

    fun snapshot(db: SupportSQLiteDatabase, name: String, targetDir: File): Result {
        val (version, identity) = readVersionAndIdentity(db)
        // 关掉自动 checkpoint，避免复制主库期间 SQLite 把 WAL 页回写主库导致半旧半新；
        // 显式 TRUNCATE 后主库即完整快照，不再携带 -wal/-shm（旧 WAL 会在恢复时被移走）。
        pragma(db, "PRAGMA wal_autocheckpoint = 0")
        try {
            checkpoint(db, name)
            val source = db.path?.let(::File)
                ?: throw DataBackupException("数据库路径为空：$name")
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
            return Result(info, listOf(target))
        } finally {
            runCatching { pragma(db, "PRAGMA wal_autocheckpoint = 1000") }
        }
    }

    fun readVersionAndIdentity(db: SupportSQLiteDatabase): Pair<Int, String> {
        val version = db.query("PRAGMA user_version").use { cursor ->
            if (!cursor.moveToFirst()) throw DataBackupException("无法读取数据库版本")
            cursor.getInt(0)
        }
        val identity = db.query("SELECT identity_hash FROM room_master_table LIMIT 1").use { cursor ->
            if (!cursor.moveToFirst()) throw DataBackupException("数据库缺少 room_master_table")
            cursor.getString(0)
        } ?: throw DataBackupException("数据库 identityHash 为空")
        return version to identity
    }

    fun verify(file: File, expectedVersion: Int, expectedIdentity: String) {
        // 副本在暂存区，允许读写打开：WAL 库无 -shm 时只读打开可能失败，读写打开后立即清理副作用。
        val db = SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE)
        try {
            val ok = db.rawQuery("PRAGMA quick_check", null).use { cursor ->
                cursor.moveToFirst() && cursor.getString(0).equals("ok", ignoreCase = true)
            }
            if (!ok) throw DataBackupException("数据库快照完整性校验失败：${file.name}")
            val version = db.rawQuery("PRAGMA user_version", null).use { cursor ->
                if (!cursor.moveToFirst()) -1 else cursor.getInt(0)
            }
            if (version != expectedVersion) {
                throw DataBackupException("数据库快照版本不一致：${file.name}（$version != $expectedVersion）")
            }
            val identity = db.rawQuery(
                "SELECT identity_hash FROM room_master_table LIMIT 1",
                null,
            ).use { cursor ->
                if (!cursor.moveToFirst()) null else cursor.getString(0)
            }
            if (identity != expectedIdentity) {
                throw DataBackupException("数据库快照结构不一致：${file.name}")
            }
        } finally {
            db.close()
            File("${file.path}-wal").delete()
            File("${file.path}-shm").delete()
        }
    }

    /**
     * PRAGMA 在 Android 上被 DatabaseUtils 判定为只读语句，走 execSQL 会抛
     * “Queries can be performed using SQLiteDatabase query or rawQuery methods only.”；
     * 必须走 query()，并用 moveToFirst() 真正执行（SQLiteCursor 是惰性的）。
     */
    private fun pragma(db: SupportSQLiteDatabase, sql: String) {
        db.query(sql).use { it.moveToFirst() }
    }

    private fun checkpoint(db: SupportSQLiteDatabase, name: String) {
        repeat(3) { attempt ->
            val ok = db.query("PRAGMA wal_checkpoint(TRUNCATE)").use { cursor ->
                if (!cursor.moveToFirst()) {
                    false
                } else {
                    cursor.getInt(0) == 0 && cursor.getInt(1) == cursor.getInt(2)
                }
            }
            if (ok) return
            if (attempt < 2) Thread.sleep(100)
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
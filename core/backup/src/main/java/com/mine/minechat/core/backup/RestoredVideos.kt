package com.mine.minechat.core.backup

import android.database.sqlite.SQLiteDatabase
import java.io.File

// 修改的是已验哈希的暂存副本。恢复事务随后把它与作品目录一起换入。
internal fun pauseRestoredVideos(file: File) {
    SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
        db.rawQuery("PRAGMA journal_mode=DELETE", null).use { it.moveToFirst() }
        db.execSQL("""UPDATE video_task SET nextAt=NULL, phase=CASE WHEN remoteId='' THEN 'UNKNOWN' ELSE 'PAUSED' END,
            detail=CASE WHEN remoteId='' THEN '从备份恢复，请核对服务商记录' ELSE '从备份恢复，可继续查询原任务' END
            WHERE phase IN ('PENDING','SUBMITTING','QUEUED','RUNNING','DOWNLOADING','PAUSED')""")
    }
}

package com.mine.mio.core.backup

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File

// 修改的是已验哈希的暂存副本。恢复事务随后把它与作品目录一起换入。
internal fun pauseRestoredVideos(file: File) {
    val conn = BundledSQLiteDriver().open(file.path)
    try {
        conn.prepare("PRAGMA journal_mode=DELETE").use { it.step() }
        conn.execSQL(
            """UPDATE video_task SET next_at=NULL, phase=CASE WHEN remote_id='' THEN 'UNKNOWN' ELSE 'PAUSED' END,
            detail=CASE WHEN remote_id='' THEN '从备份恢复，请核对服务商记录' ELSE '从备份恢复，可继续查询原任务' END
            WHERE phase IN ('PENDING','SUBMITTING','QUEUED','RUNNING','DOWNLOADING','PAUSED')""",
        )
    } finally {
        conn.close()
    }
}

internal fun pauseRestoredImageJobs(directory: File) {
    for (file in directory.listFiles { f -> f.extension == "json" }.orEmpty()) {
        val record = Json.parseToJsonElement(file.readText()).jsonObject
        val job = record.getValue("job").jsonObject
        if (job["state"]?.jsonPrimitive?.content !in setOf("待提交", "生成中")) continue
        val paused = JsonObject(job + mapOf("state" to JsonPrimitive("已暂停"), "detail" to JsonPrimitive("从备份恢复，可手动继续")))
        file.writeText(JsonObject(record + ("job" to paused)).toString())
    }
}

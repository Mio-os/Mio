package com.mine.minechat.core.agent.orchestrate

import com.mine.minechat.core.model.ChatMessagePart
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

/** An unfinished claim is deliberately ambiguous: never submit tools a second time after a crash. */
class InterventionStepStore(private val root: File) {
    private fun key(value: String) = UUID.nameUUIDFromBytes(value.toByteArray()).toString()

    suspend fun deleteSession(session: String) = withContext(Dispatchers.IO) {
        val dir = File(root, key(session))
        check(!dir.exists() || dir.deleteRecursively()) { "无法清理会话步骤记录" }
    }

    suspend fun once(session: String, run: String, step: String, execute: suspend () -> List<ChatMessagePart>): List<ChatMessagePart> =
        withContext(Dispatchers.IO) {
            val dir = File(root, "${key(session)}/${key(run)}").apply { mkdirs() }
            val receipt = File(dir, key(step))
            if (!receipt.createNewFile()) {
                val saved = receipt.readText()
                check(saved.isNotEmpty()) { "步骤曾启动但结果尚未确认，已停止以避免重复调用工具" }
                return@withContext Json.decodeFromString<List<ChatMessagePart>>(saved)
            }
            val parts = execute()
            val temp = File(dir, receipt.name + ".tmp")
            temp.outputStream().use { file ->
                file.write(Json.encodeToString(parts).toByteArray())
                file.fd.sync()
            }
            Files.move(temp.toPath(), receipt.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            parts
        }
}

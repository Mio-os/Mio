package com.mine.minechat.core.repository.generation

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import kotlinx.serialization.json.*

/** Immutable documents are published before the atomic preference that references them. */
internal class ComfyWorkflowStore(private val root: File) {
    private val json = Json { ignoreUnknownKeys = true }
    fun archive(record: JsonObject): JsonObject {
        val graph = record["workflow"] as? JsonObject ?: return record
        val bytes = graph.toString().toByteArray()
        val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        root.mkdirs()
        val path = root.resolve("$hash.json")
        if (!path.exists()) {
            val tmp = File.createTempFile("draft-", ".tmp",root)
            try {
                tmp.outputStream().use { it.write(bytes); it.fd.sync() }
                Files.move(tmp.toPath(),path.toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING)
            } finally { tmp.delete() }
        }
        return JsonObject(record - "workflow" + ("workflowVersion" to JsonPrimitive(hash)))
    }
    fun restore(record: JsonObject): JsonObject {
        val hash = record["workflowVersion"]?.jsonPrimitive?.content ?: return record
        require(hash.matches(Regex("[0-9a-f]{64}")))
        val graph = json.parseToJsonElement(root.resolve("$hash.json").readText())
        return JsonObject(record - "workflowVersion" + ("workflow" to graph))
    }
}

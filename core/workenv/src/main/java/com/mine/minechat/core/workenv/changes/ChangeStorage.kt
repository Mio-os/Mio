package com.mine.minechat.core.workenv.changes

import com.mine.minechat.core.domain.workspace.ChangeAnchor
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.UUID

@Serializable internal data class Version(val kind: String, val sha256: String = "", val bytes: Long = 0)
internal val directory = Version("directory")
@Serializable internal data class Operation(
    val paths: List<String>,
    val before: Map<String, Version>,
    val after: Map<String, Version>,
    val parents: Set<String> = emptySet(),
    val move: Boolean = false,
)
@Serializable internal data class Manifest(
    val sessionId: String,
    val replyId: String,
    val workenvId: String,
    val workenvNameAtWrite: String,
    val changeSetId: String = UUID.randomUUID().toString(),
    val parentId: String? = null,
    val regenerateId: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val linked: Boolean = false,
    val summary: List<StoredRow>? = null,
    val type: String = "workspace_changes",
    val version: Int = 1,
    val operations: List<Operation> = emptyList(),
    val pending: Operation? = null,
    val state: String = "ready",
    val conflict: String? = null,
)

internal fun ByteArray.hex() = joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }

internal class ChangeStorage(val root: File) {
    private val json = Json { encodeDefaults = true }
    private fun key(value: String) = MessageDigest.getInstance("SHA-256").digest(value.toByteArray()).hex()
    fun reply(anchor: ChangeAnchor) = File(File(root, key(anchor.sessionId)), key(anchor.replyId))
    fun manifest(anchor: ChangeAnchor, env: String) = File(reply(anchor), key(env) + ".json")
    fun read(file: File): Manifest = json.decodeFromString(file.readText())
    fun save(file: File, record: Manifest) {
        atomicContent(file) { it.write(json.encodeToString(record).toByteArray()) }
    }
    fun blobs(file: File) = File(file.parentFile.parentFile, "blobs")
    fun blob(folder: File, version: Version): File {
        require(version.sha256.length == 64 && version.sha256.all { it in '0'..'9' || it in 'a'..'f' })
        return File(folder, version.sha256)
    }
    /** Exclusive archive lock held by caller: a snapshot may exist before its manifest is published. */
    fun prune(session: File) {
        val replies = session.listFiles().orEmpty().filter { it.isDirectory && it.name != "blobs" }
        val retained = hashSetOf<String>()
        for (reply in replies) {
            for (file in reply.listFiles().orEmpty()) {
                if (file.extension == "json") {
                    val record = read(file)
                    for (op in record.operations + listOfNotNull(record.pending)) {
                        for (version in op.before.values + op.after.values) retained += version.sha256
                    }
                } else if (file.extension == "part") check(file.delete())
            }
            reply.delete() // succeeds only for an empty directory
        }
        val blobs = File(session, "blobs")
        blobs.listFiles()?.filterNot { it.name in retained }?.forEach { check(it.delete()) }
        blobs.delete()
        session.delete()
    }

    fun capture(input: java.io.InputStream, folder: File?, size: Long): Version {
        val digest = MessageDigest.getInstance("SHA-256")
        folder?.mkdirs()
        val temp = folder?.let { File.createTempFile("capture-", ".part", it) }
        try {
            DigestInputStream(input, digest).use { source ->
                if (temp != null) FileOutputStream(temp).use { out -> source.copyTo(out); out.fd.sync() }
                else {
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (source.read(buffer) >= 0) { /* hash without retaining bytes */ }
                }
            }
            val version = Version("file", digest.digest().hex(), size)
            if (temp != null && folder != null) {
                val target = blob(folder, version)
                if (!target.exists()) Files.move(temp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
            }
            return version
        } finally { temp?.delete() }
    }
}

internal fun atomicContent(file: File, createParents: Boolean = true, write: (FileOutputStream) -> Unit) {
    if (createParents) file.parentFile.mkdirs()
    val temp = File.createTempFile(".mc-", ".part", file.parentFile)
    try {
        FileOutputStream(temp).use { out -> write(out); out.fd.sync() }
        Files.move(temp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    } finally { temp.delete() }
}

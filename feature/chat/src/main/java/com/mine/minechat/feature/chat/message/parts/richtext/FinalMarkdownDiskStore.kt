package com.mine.minechat.feature.chat.message.parts.richtext

import java.io.File
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

internal const val FinalMarkdownDiskBudget = 16L * 1024 * 1024
private const val MarkdownIndexReserve = 1024L * 1024
internal const val FinalMarkdownMaxEntry = FinalMarkdownDiskBudget - MarkdownIndexReserve
private const val MaxFiles = 2_048

internal data class FinalMarkdownKey(val session: String, val digest: String) {
    val fileName: String get() = "$session-$digest.mdpack"

    companion object {
        fun sessionId(id: String): String = sha256("", id)

        fun of(session: String, message: String, part: Int, latex: Boolean, content: String): FinalMarkdownKey =
            FinalMarkdownKey(sessionId(session), sha256("${FinalMarkdownCodec.VERSION}|$message|$part|$latex|", content))

        private fun sha256(prefix: String, content: String): String {
            val digest = MessageDigest.getInstance("SHA-256")
            digest.update(prefix.toByteArray(Charsets.UTF_8))
            return digest.digest(content.toByteArray(Charsets.UTF_8)).toHexString()
        }
    }
}

internal data class MarkdownDiskUsage(val bytes: Long, val sessionBytes: Long, val charged: Long, val peakCharged: Long)

// Filenames are the index. The store serializes admission, staging and promotion under one lock.
internal class FinalMarkdownDiskStore(
    private val dir: File,
    private val budget: Long = FinalMarkdownDiskBudget,
    private val blockSize: Long = 4096,
) {
    private var peakCharged = 0L
    private var preferredSession: String? = null
    private val indexReserve = MarkdownIndexReserve.coerceAtMost(budget / 16)

    private fun charge(length: Long): Long = ((length + blockSize - 1) / blockSize) * blockSize

    @Synchronized
    fun contains(key: FinalMarkdownKey): Boolean = File(dir, key.fileName).isFile

    @Synchronized
    fun invalidate(key: FinalMarkdownKey) {
        File(dir, key.fileName).delete()
    }

    @Synchronized
    fun read(key: FinalMarkdownKey): ByteArray? {
        val file = File(dir, key.fileName)
        return try {
            if (!file.isFile || file.length() !in 1..budget) return null
            file.readBytes().also { file.setLastModified(System.currentTimeMillis()) }
        } catch (_: IOException) {
            null
        }
    }

    @Synchronized
    fun prefer(session: String) {
        preferredSession = session
    }

    @Synchronized
    fun write(key: FinalMarkdownKey, bytes: ByteArray): Boolean {
        val newCharge = charge(bytes.size.toLong())
        if (newCharge + indexReserve > budget || !dir.isDirectory && !dir.mkdirs()) return false
        val target = File(dir, key.fileName)
        val staging = File(dir, "pending.tmp")
        try {
            if (staging.exists() && !staging.delete()) return false
            val files = dir.listFiles()?.filter(File::isFile) ?: return false
            var occupied = indexReserve + files.sumOf { charge(it.length()) }
            var count = files.size
            peakCharged = maxOf(peakCharged, occupied)
            if (occupied + newCharge > budget || count >= MaxFiles) {
                val victims = files.filter { it.name.endsWith(".mdpack") }.sortedWith(
                    compareBy<File> { preferredSession?.let { session -> it.name.startsWith("$session-") } == true }
                        .thenBy(File::lastModified),
                )
                for (file in victims) {
                    val size = charge(file.length())
                    if (file.delete()) {
                        occupied -= size
                        count--
                        if (occupied + newCharge <= budget && count < MaxFiles) break
                    }
                }
                if (occupied + newCharge > budget || count >= MaxFiles) return false
            }
            staging.writeBytes(bytes)
            peakCharged = maxOf(peakCharged, occupied + newCharge)
            try {
                Files.move(staging.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(staging.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
            return true
        } catch (_: IOException) {
            return false
        } finally {
            staging.delete()
        }
    }

    @Synchronized
    fun usage(session: String): MarkdownDiskUsage {
        var total = 0L
        var charged = if (dir.isDirectory) indexReserve else 0L
        var sessionBytes = 0L
        val prefix = "$session-"
        for (file in dir.listFiles().orEmpty()) {
            if (!file.isFile) continue
            val length = file.length()
            total += length
            charged += charge(length)
            if (file.name.startsWith(prefix)) sessionBytes += length
        }
        return MarkdownDiskUsage(total, sessionBytes, charged, maxOf(peakCharged, charged))
    }
}

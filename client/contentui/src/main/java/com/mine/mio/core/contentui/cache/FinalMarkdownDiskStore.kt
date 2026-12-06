package com.mine.mio.core.contentui.cache

import java.io.File
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

const val FinalMarkdownDiskBudget = 96L * 1024 * 1024
private const val MarkdownIndexReserve = 1024L * 1024
const val FinalMarkdownMaxEntry = 15L * 1024 * 1024
private const val MaxFiles = 4_096

data class FinalMarkdownKey(val session: String, val digest: String) {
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

data class MarkdownDiskUsage(val bytes: Long, val sessionBytes: Long, val charged: Long, val peakCharged: Long)

// Filenames are the index. The store serializes admission, staging and promotion under one lock,
// keeping a lazy in-memory LRU size index to avoid scanning up to 2,048 files per write or mutating mtime on read.
class FinalMarkdownDiskStore(
    private val dir: File,
    private val budget: Long = FinalMarkdownDiskBudget,
    private val blockSize: Long = 4096,
) {
    private var peakCharged = 0L
    private var preferredSession: String? = null
    private val indexReserve = MarkdownIndexReserve.coerceAtMost(budget / 16)
    // fileName -> charged bytes, accessOrder=true (oldest first)
    private var index: LinkedHashMap<String, Long>? = null
    private var indexedCharged = 0L

    private fun charge(length: Long): Long = ((length + blockSize - 1) / blockSize) * blockSize

    private fun ensureIndex(): LinkedHashMap<String, Long> {
        index?.let { return it }
        val map = LinkedHashMap<String, Long>(64, 0.75f, true)
        var charged = 0L
        val files = dir.listFiles()?.filter { it.isFile && it.name.endsWith(".mdpack") }.orEmpty()
        for (file in files.sortedBy(File::lastModified)) {
            val c = charge(file.length())
            map[file.name] = c
            charged += c
        }
        indexedCharged = charged
        index = map
        return map
    }

    @Synchronized
    fun contains(key: FinalMarkdownKey): Boolean {
        val loaded = index
        return if (loaded != null) key.fileName in loaded else File(dir, key.fileName).isFile
    }

    @Synchronized
    fun invalidate(key: FinalMarkdownKey) {
        File(dir, key.fileName).delete()
        index?.remove(key.fileName)?.let { indexedCharged -= it }
    }

    @Synchronized
    fun read(key: FinalMarkdownKey): ByteArray? {
        val file = File(dir, key.fileName)
        return try {
            if (!file.isFile || file.length() !in 1..budget) {
                index?.remove(key.fileName)?.let { indexedCharged -= it }
                return null
            }
            // Touch in-memory LRU order without mutating filesystem mtime on pure reads.
            index?.get(key.fileName)
            file.readBytes()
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
            val map = ensureIndex()
            var occupied = indexReserve + indexedCharged
            peakCharged = maxOf(peakCharged, occupied)
            val replacing = key.fileName in map
            if (occupied + newCharge > budget || (!replacing && map.size >= MaxFiles)) {
                val victims = buildList(map.size) {
                    val pref = preferredSession?.let { "$it-" }
                    if (pref != null) {
                        for (name in map.keys) if (!name.startsWith(pref)) add(name)
                        for (name in map.keys) if (name.startsWith(pref)) add(name)
                    } else {
                        addAll(map.keys)
                    }
                }
                for (name in victims) {
                    val size = map[name] ?: continue
                    val file = File(dir, name)
                    if (file.delete() || !file.exists()) {
                        map.remove(name)
                        indexedCharged -= size
                        occupied -= size
                        if (occupied + newCharge <= budget && (key.fileName in map || map.size < MaxFiles)) break
                    }
                }
                if (occupied + newCharge > budget || (key.fileName !in map && map.size >= MaxFiles)) return false
            }
            staging.writeBytes(bytes)
            peakCharged = maxOf(peakCharged, occupied + newCharge)
            try {
                Files.move(staging.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(staging.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
            map.remove(key.fileName)?.let { indexedCharged -= it }
            map[key.fileName] = newCharge
            indexedCharged += newCharge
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

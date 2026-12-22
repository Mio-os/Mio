package com.mine.mio.core.remote

import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.TimelineWindow
import com.mine.mio.core.model.UserProfile
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.server.api.ServerProtocol
import java.io.File
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException

/**
 * 远端节点 L2 持久化 SWR 快照仓（纯 JVM，落 `cacheRoot/nodes/<safeNodeId>/swr/`）：
 * - 核心元数据分槽原子落盘（服务商 / 模型 / 助手 / 主会话列表 / 全局配置 / 选型 / 用户档案等），冷启/切节点 0ms 注水；
 * - 会话尾页消息窗默认保留最近活跃 **12 个会话**（`MAX_SWR_SESSIONS = 12`）且单节点总盘上限 **6 MiB**，LRU 淘汰；
 * - 全部文件均为可再生只读镜像：解析异常或版本不匹配即自动删除回退 null，永不阻塞启动、绝不反向覆盖服务端真相。
 */
internal class RemoteNodeSnapshotStore(
    private val swrDir: File,
    private val maxSessions: Int = DEFAULT_MAX_SWR_SESSIONS,
    private val maxSessionBytes: Long = DEFAULT_MAX_SESSION_BYTES,
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val asyncWrites: Boolean = true,
    private val readTextFn: (File) -> String = { file ->
        file.inputStream().use { input ->
            String(
                com.mine.mio.core.model.readStreamBounded(input, MAX_SWR_FILE_BYTES, "SWR 缓存"),
                Charsets.UTF_8,
            )
        }
    },
) : AutoCloseable {

    @Serializable
    internal data class Envelope<T>(
        val v: Int = SCHEMA_VERSION,
        val savedAtMs: Long,
        val data: T,
    )

    @Serializable
    internal data class CachedUserProfile(
        val name: String = UserProfile.DEFAULT_USER_NAME,
        val avatar: String = "",
        val persona: String = "",
    ) {
        fun toDomain(): UserProfile = UserProfile(name = name, avatar = avatar, persona = persona)

        companion object {
            fun fromDomain(profile: UserProfile): CachedUserProfile =
                CachedUserProfile(name = profile.name, avatar = profile.avatar, persona = profile.persona)
        }
    }

    private val writeScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private val sessionLock = Any()
    private val fileLocks = ConcurrentHashMap<String, Any>()
    private val sessionsDir: File get() = File(swrDir, "sessions")

    fun <T> metadataSlot(name: String, serializer: KSerializer<T>): SwrDiskSlot<T> {
        val file = File(swrDir, "$name.json")
        val envelopeSerializer = Envelope.serializer(serializer)
        val lock = lockForFile(file)
        return object : SwrDiskSlot<T> {
            override fun readCached(): T? = synchronized(lock) {
                readEnvelope(file, envelopeSerializer)
            }
            override fun writeCached(value: T) {
                dispatchWrite {
                    synchronized(lock) {
                        writeEnvelope(file, envelopeSerializer, Envelope(SCHEMA_VERSION, clockMs(), value))
                    }
                }
            }
        }
    }

    fun userProfileSlot(): SwrDiskSlot<UserProfile> {
        val raw = metadataSlot("user_profile", CachedUserProfile.serializer())
        return object : SwrDiskSlot<UserProfile> {
            override fun readCached(): UserProfile? = raw.readCached()?.toDomain()
            override fun writeCached(value: UserProfile) = raw.writeCached(CachedUserProfile.fromDomain(value))
        }
    }

    /** 云端节点背景 SWR 槽位：读取磁盘快照时核验横/竖屏本地缓存文件是否仍存在，避免系统清缓存后悬空路径被 StateFlow 去重吞掉。 */
    fun nodeBackgroundSlot(): SwrDiskSlot<com.mine.mio.core.model.NodeBackground> {
        val raw = metadataSlot("node_background", com.mine.mio.core.model.NodeBackground.serializer())
        return object : SwrDiskSlot<com.mine.mio.core.model.NodeBackground> {
            override fun readCached(): com.mine.mio.core.model.NodeBackground? {
                val cached = raw.readCached() ?: return null
                val validLand = cached.landscapePath.takeIf { it.isNotBlank() && File(it).let { f -> f.isFile && f.length() > 0L } }.orEmpty()
                val validPort = cached.portraitPath.takeIf { it.isNotBlank() && File(it).let { f -> f.isFile && f.length() > 0L } }.orEmpty()
                return cached.copy(landscapePath = validLand, portraitPath = validPort)
            }

            override fun writeCached(value: com.mine.mio.core.model.NodeBackground) = raw.writeCached(value)
        }
    }

    fun readSessionWindow(sessionId: String): TimelineWindow? {
        if (sessionId.isBlank()) return null
        val file = sessionFile(sessionId)
        val window = synchronized(lockForFile(file)) {
            readEnvelope(file, SESSION_ENVELOPE_SERIALIZER)
        } ?: return null
        try {
            file.setLastModified(clockMs())
        } catch (err: Throwable) {
            MineLog.w(TAG, "更新 SWR 会话缓存 mtime 失败 (${file.name}): ${err.message}")
        }
        return window
    }

    fun writeSessionWindow(sessionId: String, window: TimelineWindow) {
        if (sessionId.isBlank() || window.newerCount > 0) return
        dispatchWrite {
            val file = sessionFile(sessionId)
            synchronized(lockForFile(file)) {
                writeEnvelope(file, SESSION_ENVELOPE_SERIALIZER, Envelope(SCHEMA_VERSION, clockMs(), window))
                pruneSessionsLocked()
            }
        }
    }

    /**
     * 终态回复落库 SSE 抵达时原地更新该会话的尾页 SWR 快照（零 HTTP 重拉场景下冷重启仍能 0ms 见到最新回复）。
     */
    fun recordCommittedTailMessage(sessionId: String, message: ChatMessage, slotVersions: List<String>?) {
        if (sessionId.isBlank()) return
        dispatchWrite {
            val file = sessionFile(sessionId)
            synchronized(lockForFile(file)) {
                val existing = readEnvelope(file, SESSION_ENVELOPE_SERIALIZER) ?: return@synchronized
                if (existing.newerCount > 0) return@synchronized
                val nextMessages = existing.timeline.messages.toMutableList()
                val slotId = message.slotId
                val idx = nextMessages.indexOfFirst { it.id == message.id || (slotId != null && it.slotId == slotId) }
                if (idx >= 0) nextMessages[idx] = message else nextMessages += message
                val nextVersions = if (message.role == ChatRole.User) {
                    nextMessages.associate { it.id to listOf(it.id) }.toMutableMap()
                } else {
                    existing.timeline.versions.toMutableMap()
                }
                if (slotVersions != null && message.role != ChatRole.User) {
                    nextVersions[message.id] = slotVersions
                    if (!slotId.isNullOrBlank()) nextVersions[slotId] = slotVersions
                }
                val updated = existing.copy(
                    timeline = existing.timeline.copy(
                        messages = nextMessages,
                        versions = nextVersions,
                    ),
                )
                writeEnvelope(file, SESSION_ENVELOPE_SERIALIZER, Envelope(SCHEMA_VERSION, clockMs(), updated))
                pruneSessionsLocked()
            }
        }
    }

    fun removeSessionWindow(sessionId: String) {
        if (sessionId.isBlank()) return
        dispatchWrite {
            val file = sessionFile(sessionId)
            synchronized(lockForFile(file)) {
                deleteQuietly(file)
            }
        }
    }

    private fun pruneSessionsLocked() {
        synchronized(sessionLock) {
            val dir = sessionsDir
            val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".json") } ?: return
            if (files.size <= maxSessions && files.sumOf { it.length() } <= maxSessionBytes) return
            val sorted = files.sortedByDescending { it.lastModified() }
            var totalBytes = 0L
            for ((index, f) in sorted.withIndex()) {
                val size = f.length()
                if (index >= maxSessions || (index > 0 && totalBytes + size > maxSessionBytes)) {
                    deleteQuietly(f)
                } else {
                    totalBytes += size
                }
            }
        }
    }

    private fun <T> readEnvelope(file: File, serializer: KSerializer<Envelope<T>>): T? {
        if (!file.isFile) return null
        val raw = try {
            readTextFn(file)
        } catch (c: CancellationException) {
            throw c
        } catch (err: IOException) {
            MineLog.w(TAG, "读取 SWR 缓存 I/O 失败，保留磁盘文件 (${file.name}): ${err.message}")
            return null
        } catch (err: Throwable) {
            MineLog.w(TAG, "读取 SWR 缓存异常，保留磁盘文件 (${file.name}): ${err.javaClass.simpleName}: ${err.message}")
            return null
        }
        if (raw.isEmpty()) return null
        return try {
            val env = ServerProtocol.json.decodeFromString(serializer, raw)
            if (env.v != SCHEMA_VERSION) {
                MineLog.w(TAG, "SWR 缓存版本不匹配 (${file.name}, v=${env.v}, want=$SCHEMA_VERSION)，已清理")
                deleteQuietly(file)
                null
            } else {
                env.data
            }
        } catch (err: SerializationException) {
            MineLog.w(TAG, "SWR 缓存反序列化损坏，已删除 (${file.name}): ${err.message}")
            deleteQuietly(file)
            null
        } catch (err: IllegalArgumentException) {
            MineLog.w(TAG, "SWR 缓存内容格式非法，已删除 (${file.name}): ${err.message}")
            deleteQuietly(file)
            null
        }
    }

    private fun <T> writeEnvelope(file: File, serializer: KSerializer<Envelope<T>>, envelope: Envelope<T>) {
        val parent = file.parentFile
        if (parent != null && !parent.exists() && !parent.mkdirs() && !parent.isDirectory) {
            MineLog.w(TAG, "创建 SWR 缓存目录失败: ${parent.absolutePath}")
            return
        }
        val tmp = File(parent, "${file.name}.tmp")
        try {
            val encoded = ServerProtocol.json.encodeToString(serializer, envelope)
            tmp.writeText(encoded, Charsets.UTF_8)
            moveAtomicallyOrReplace(tmp, file)
        } catch (c: CancellationException) {
            deleteQuietly(tmp)
            throw c
        } catch (err: Throwable) {
            deleteQuietly(tmp)
            MineLog.w(TAG, "写入 SWR 缓存失败 (${file.name}): ${err.javaClass.simpleName}: ${err.message}")
        }
    }

    private fun moveAtomicallyOrReplace(tmp: File, dest: File) {
        val srcPath = tmp.toPath()
        val dstPath = dest.toPath()
        try {
            Files.move(srcPath, dstPath, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(srcPath, dstPath, StandardCopyOption.REPLACE_EXISTING)
        } catch (err: IOException) {
            try {
                Files.move(srcPath, dstPath, StandardCopyOption.REPLACE_EXISTING)
            } catch (fallbackErr: Throwable) {
                fallbackErr.addSuppressed(err)
                throw fallbackErr
            }
        }
    }

    private fun deleteQuietly(file: File) {
        try {
            if (file.exists() && !file.delete()) {
                MineLog.w(TAG, "删除 SWR 缓存文件返回 false (${file.name})")
            }
        } catch (err: Throwable) {
            MineLog.w(TAG, "删除 SWR 缓存文件失败 (${file.name}): ${err.message}")
        }
    }

    private fun sessionFile(sessionId: String): File {
        val safe = sessionId.replace(UNSAFE_CHARS, "_").ifBlank { "x" }
        return File(sessionsDir, "$safe.json")
    }

    private fun lockForFile(file: File): Any = fileLocks.computeIfAbsent(file.absolutePath) { Any() }

    private fun dispatchWrite(block: () -> Unit) {
        if (asyncWrites) {
            writeScope.launch { block() }
        } else {
            block()
        }
    }

    override fun close() {
        writeScope.cancel()
    }

    companion object {
        private const val TAG = "RemoteNodeSnapshotStore"
        const val SCHEMA_VERSION = 1
        const val DEFAULT_MAX_SWR_SESSIONS = 12
        const val DEFAULT_MAX_SESSION_BYTES = 6L * 1024L * 1024L
        const val MAX_SWR_FILE_BYTES = 8 * 1024 * 1024
        private val UNSAFE_CHARS = Regex("[^a-zA-Z0-9._-]")
        private val SESSION_ENVELOPE_SERIALIZER = Envelope.serializer(TimelineWindow.serializer())
    }
}

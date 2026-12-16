package com.mine.mio.core.remote

import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.TimelineWindow
import com.mine.mio.core.model.UserProfile
import com.mine.mio.core.server.api.ServerProtocol
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable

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
    private val sessionLocks = ConcurrentHashMap<String, Any>()
    private val sessionsDir: File get() = File(swrDir, "sessions")

    fun <T> metadataSlot(name: String, serializer: KSerializer<T>): SwrDiskSlot<T> {
        val file = File(swrDir, "$name.json")
        val envelopeSerializer = Envelope.serializer(serializer)
        return object : SwrDiskSlot<T> {
            override fun readCached(): T? = readEnvelope(file, envelopeSerializer)
            override fun writeCached(value: T) {
                dispatchWrite {
                    writeEnvelope(file, envelopeSerializer, Envelope(SCHEMA_VERSION, clockMs(), value))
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

    fun readSessionWindow(sessionId: String): TimelineWindow? {
        if (sessionId.isBlank()) return null
        val file = sessionFile(sessionId)
        val window = synchronized(lockFor(sessionId)) {
            readEnvelope(file, SESSION_ENVELOPE_SERIALIZER)
        } ?: return null
        runCatching { file.setLastModified(clockMs()) }
        return window
    }

    fun writeSessionWindow(sessionId: String, window: TimelineWindow) {
        if (sessionId.isBlank() || window.newerCount > 0) return
        dispatchWrite {
            synchronized(lockFor(sessionId)) {
                val file = sessionFile(sessionId)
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
            synchronized(lockFor(sessionId)) {
                val file = sessionFile(sessionId)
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
            synchronized(lockFor(sessionId)) {
                runCatching { sessionFile(sessionId).delete() }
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
                    runCatching { f.delete() }
                } else {
                    totalBytes += size
                }
            }
        }
    }

    private fun <T> readEnvelope(file: File, serializer: KSerializer<Envelope<T>>): T? {
        if (!file.isFile || file.length() <= 0L) return null
        return runCatching {
            val env = ServerProtocol.json.decodeFromString(serializer, file.readText(Charsets.UTF_8))
            if (env.v != SCHEMA_VERSION) {
                file.delete()
                null
            } else {
                env.data
            }
        }.getOrElse {
            runCatching { file.delete() }
            null
        }
    }

    private fun <T> writeEnvelope(file: File, serializer: KSerializer<Envelope<T>>, envelope: Envelope<T>) {
        runCatching {
            file.parentFile?.mkdirs()
            val encoded = ServerProtocol.json.encodeToString(serializer, envelope)
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.writeText(encoded, Charsets.UTF_8)
            if (file.exists()) file.delete()
            if (!tmp.renameTo(file)) {
                tmp.delete()
            }
        }
    }

    private fun sessionFile(sessionId: String): File {
        val safe = sessionId.replace(UNSAFE_CHARS, "_").ifBlank { "x" }
        return File(sessionsDir, "$safe.json")
    }

    private fun lockFor(sessionId: String): Any = sessionLocks.computeIfAbsent(sessionId) { Any() }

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
        const val SCHEMA_VERSION = 1
        const val DEFAULT_MAX_SWR_SESSIONS = 12
        const val DEFAULT_MAX_SESSION_BYTES = 6L * 1024L * 1024L
        private val UNSAFE_CHARS = Regex("[^a-zA-Z0-9._-]")
        private val SESSION_ENVELOPE_SERIALIZER = Envelope.serializer(TimelineWindow.serializer())
    }
}

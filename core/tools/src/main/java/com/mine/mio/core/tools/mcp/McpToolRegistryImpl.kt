package com.mine.mio.core.tools.mcp

import com.mine.mio.core.domain.repository.MediaRepository
import com.mine.mio.core.domain.repository.ToolSettingsRepository
import com.mine.mio.core.domain.tool.McpAppResource
import com.mine.mio.core.domain.tool.McpConnectionState
import com.mine.mio.core.domain.tool.McpOAuthCoordinator
import com.mine.mio.core.domain.tool.McpServerStatus
import com.mine.mio.core.domain.tool.McpToolRegistry
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.McpServer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

// 每个服务器的 Entry 是一次连接代次：客户端、工具缓存及诊断只能由当前代次发布。
// 失效立即撤下目录；已接纳的调用仍用原客户端完成，最后一个调用退出后关闭原会话。
class McpToolRegistryImpl(
    base: OkHttpClient,
    private val settings: ToolSettingsRepository,
    private val oauth: McpOAuthCoordinator = McpOAuthCoordinator.Noop,
    private val imageOutDir: File? = null,
    private val backgroundTasks: McpBackgroundTaskManager? = null,
    private val media: MediaRepository? = null,
) : McpToolRegistry {
    private data class CachedTools(val tools: List<Tool>, val expiresAtMs: Long?)

    private class Entry(val id: String, val signature: String, val client: McpClient) {
        val discovery = Mutex()
        var cached: CachedTools? = null
        var status: McpServerStatus? = null
        var connection: McpConnectionState? = null
        var users = 0
        var retired = false
    }

    private val http = base.newBuilder().readTimeout(0, TimeUnit.MILLISECONDS).build()
    private val json = Json { ignoreUnknownKeys = true }
    private val gate = Any()
    private val entries = mutableMapOf<String, Entry>()
    private val _connectionStates = MutableStateFlow<Map<String, McpConnectionState>>(emptyMap())
    override val connectionStates: StateFlow<Map<String, McpConnectionState>> = _connectionStates.asStateFlow()
    private val _serverStatuses = MutableStateFlow<Map<String, McpServerStatus>>(emptyMap())
    override val serverStatuses: StateFlow<Map<String, McpServerStatus>> = _serverStatuses.asStateFlow()

    override suspend fun listTools(server: McpServer): List<Tool> = discover(entryFor(server))

    private suspend fun discover(entry: Entry): List<Tool> = useEntry(entry) {
        entry.discovery.withLock {
            val now = System.currentTimeMillis()
            val cached = synchronized(gate) {
                requireCurrent(entry)
                entry.cached?.takeIf { it.expiresAtMs == null || now < it.expiresAtMs }
            }
            if (cached != null) return@withLock cached.tools
            try {
                val snapshot = entry.client.listTools()
                val supportsBg = backgroundTasks != null && snapshot.status.supportsTasks
                val tools = snapshot.tools.filter { it.mcpUi?.visibleToModel != false }.map { definition ->
                    val delegate = McpTool(entry.client, definition, supportsBackgroundTask = supportsBg)
                    object : Tool {
                        override val definition = delegate.definition
                        override suspend fun invoke(arguments: JsonObject, call: ToolCallContext) =
                            useEntry(entry) { delegate.invoke(arguments, call) }
                    }
                }
                synchronized(gate) {
                    requireCurrent(entry)
                    entry.cached = CachedTools(tools, snapshot.ttlMs?.let { now + it })
                    entry.status = snapshot.status
                    publishLocked()
                }
                tools
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                synchronized(gate) {
                    if (entries[entry.id] === entry) {
                        entry.status = if (e is McpException && e.isAuthRequired) {
                            McpServerStatus(authRequired = true, authChallenge = e.wwwAuthenticate, errorMessage = e.message)
                        } else entry.client.status.copy(errorMessage = e.message ?: "连接失败")
                        publishLocked()
                    }
                }
                throw e
            }
        }
    }

    private fun entryFor(server: McpServer): Entry = synchronized(gate) {
        val signature = server.connectionSignature()
        entries[server.id]?.takeIf { it.signature == signature }?.let { return@synchronized it }
        val entry = Entry(server.id, signature,
            McpClient(http, json, server, longTaskOf(server.id), oauth, imageOutDir, backgroundTasks, media))
        entries.put(server.id, entry)?.let(::retireLocked)
        publishLocked()
        entry
    }

    private suspend fun <T> useEntry(entry: Entry, block: suspend () -> T): T {
        synchronized(gate) { requireCurrent(entry); entry.users++ }
        return try { block() } finally {
            synchronized(gate) {
                entry.users--
                if (entry.retired && entry.users == 0) entry.client.close()
            }
        }
    }

    private fun requireCurrent(entry: Entry) {
        if (entries[entry.id] !== entry) throw McpException(-1, "MCP 服务器配置已变更，请重新发现工具")
    }

    private fun retireLocked(entry: Entry) {
        entry.retired = true
        if (entry.users == 0) entry.client.close()
    }

    private fun publishLocked() {
        _connectionStates.value = entries.mapNotNull { (id, e) -> e.connection?.let { id to it } }.toMap()
        _serverStatuses.value = entries.mapNotNull { (id, e) -> e.status?.let { id to it } }.toMap()
    }

    private fun McpServer.connectionSignature(): String =
        "${transport.name}\u0000$url\u0000$command\u0000${args.joinToString("\u0001")}\u0000$headersJson"

    override suspend fun readResource(server: McpServer, uri: String): McpAppResource {
        val entry = entryFor(server)
        return useEntry(entry) { entry.client.readResource(uri) }
    }

    override suspend fun callAppTool(server: McpServer, name: String, arguments: JsonObject): JsonElement {
        val entry = entryFor(server)
        return useEntry(entry) { entry.client.callToolRaw(name, arguments) }
    }

    private fun longTaskOf(serverId: String): suspend () -> Boolean =
        { serverId in settings.mcpLongTaskServerIds.first() }

    override fun cachedTools(): List<Tool> = synchronized(gate) {
        entries.values.flatMap { it.cached?.tools.orEmpty() }
    }

    override fun cachedToolCounts(): Map<String, Int> = synchronized(gate) {
        entries.mapNotNull { (id, e) -> e.cached?.let { id to it.tools.size } }.toMap()
    }

    override suspend fun check(server: McpServer) {
        val entry = entryFor(server)
        synchronized(gate) {
            if (entries[entry.id] !== entry) return
            entry.connection = McpConnectionState.Checking
            publishLocked()
        }
        if (server.url.isBlank()) {
            synchronized(gate) {
                if (entries[entry.id] === entry) {
                    entry.connection = McpConnectionState.Failed
                    entry.status = McpServerStatus(errorMessage = "请填写服务器地址")
                    publishLocked()
                }
            }
            return
        }
        try {
            discover(entry)
            synchronized(gate) {
                if (entries[entry.id] === entry) {
                    entry.connection = McpConnectionState.Connected
                    publishLocked()
                }
            }
        } catch (e: CancellationException) {
            synchronized(gate) {
                if (entries[entry.id] === entry) {
                    entry.connection = McpConnectionState.Idle
                    publishLocked()
                }
            }
            throw e
        } catch (_: Exception) {
            synchronized(gate) {
                if (entries[entry.id] === entry) {
                    entry.cached = null
                    entry.connection = McpConnectionState.Failed
                    publishLocked()
                }
            }
        }
    }

    internal fun lastWwwAuthenticate(serverId: String): String? = synchronized(gate) {
        entries[serverId]?.client?.lastWwwAuthenticate
    }

    override fun invalidate(serverId: String) = synchronized(gate) {
        entries.remove(serverId)?.let(::retireLocked)
        publishLocked()
    }
}

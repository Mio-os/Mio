package com.mine.mio.core.tools.local.appconfig

import com.mine.mio.core.domain.coroutines.runSuspendCatching
import com.mine.mio.core.domain.repository.McpServerRepository
import com.mine.mio.core.domain.repository.WebSearchSettingsRepository
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.McpServer
import com.mine.mio.core.model.McpTransport
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.WebSearchConnection
import com.mine.mio.core.model.WebSearchEngine
import com.mine.mio.core.model.WebSearchService
import com.mine.mio.core.model.WebSearchToolNamePattern
import com.mine.mio.core.model.validateOptionalHttpUrl
import com.mine.mio.core.model.validateWebSearchInstanceUrl
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

private val INTEGRATION_META_KEYS = setOf("domain", "id", "parent_id", "fields")

/** MCP 服务器配置域（headers_json 按值脱敏，patch 省略保留原值）。 */
internal class McpServerDomainHandler(private val servers: McpServerRepository) : ConfigDomainHandler {
    override val domain = "mcp_server"
    override val label = "MCP 服务器"
    override val summary = "管理 MCP 服务器连接配置（名称、传输协议、URL/命令、请求头与启停）。"
    override val supportedOps = setOf(ConfigOp.GET, ConfigOp.CREATE, ConfigOp.PATCH, ConfigOp.DELETE)
    override val fields = listOf(
        FieldSpec("name", "string", "服务器名称", requiredOnCreate = true),
        FieldSpec("transport", "string", "传输协议（默认 HTTP）", enumValues = McpTransport.entries.map { it.name }),
        FieldSpec("url", "string", "HTTP / SSE 端点地址"),
        FieldSpec("command", "string", "STDIO 本地命令"),
        FieldSpec("args", "string[]", "STDIO 命令行参数数组"),
        FieldSpec("headers_json", "string", "HTTP 自定义请求头 JSON 对象（查询按值脱敏，patch 省略保留原值）", secret = true),
        FieldSpec("enabled", "boolean", "是否启用（默认 true）"),
    )

    private val allowedKeys = fields.map { it.name }.toSet()

    override suspend fun get(args: JsonObject, call: ToolCallContext): ToolResultContent {
        val id = args.strOrNull("id")
        if (id != null) {
            val s = servers.getById(id) ?: return errResult("MCP 服务器不存在（$id）。")
            return okResult(renderDetail(s))
        }
        val all = servers.servers.first()
        if (all.isEmpty()) return okResult("当前没有配置任何 MCP 服务器。")
        return okResult(
            "MCP 服务器 ${all.size} 个：\n" + all.joinToString("\n") { s ->
                val target = if (s.transport == McpTransport.STDIO) s.command else s.url
                "· ${s.id}｜${s.name}｜${s.transport}｜${if (s.enabled) "启用" else "停用"}｜${target.ifBlank { "（空）" }}"
            },
        )
    }

    override suspend fun create(args: JsonObject, call: ToolCallContext): ToolResultContent {
        val payload = args.fieldsPayload(INTEGRATION_META_KEYS)
        validatePayloadKeys(payload, forCreate = true)?.let { return it }
        val name = payload.strOrNull("name") ?: return errResult("缺少 name（MCP 服务器名称必填）。")
        val base = McpServer(id = UUID.randomUUID().toString(), name = name)
        val (applied, _, err) = applyPatch(base, payload)
        if (err != null) return errResult(err)
        return runSuspendCatching { servers.upsert(applied) }.fold(
            onSuccess = { okResult("✅ 已创建 MCP 服务器 ${applied.id}（${applied.name}，${applied.transport}）。") },
            onFailure = { errResult("创建失败：${it.message}") },
        )
    }

    override suspend fun patch(args: JsonObject, call: ToolCallContext): ToolResultContent {
        val id = args.strOrNull("id") ?: return errResult("缺少 MCP 服务器 id。")
        val old = servers.getById(id) ?: return errResult("MCP 服务器不存在（$id）。")
        val payload = args.fieldsPayload(INTEGRATION_META_KEYS)
        validatePayloadKeys(payload, forCreate = false)?.let { return it }
        val (next, changed, err) = applyPatch(old, payload)
        if (err != null) return errResult(err)
        if (changed.isEmpty()) return errResult("没有可应用的字段。合法字段：${allowedKeys.joinToString(", ")}")
        return runSuspendCatching { servers.upsert(next) }.fold(
            onSuccess = {
                okResult("✅ 已更新 MCP 服务器 ${next.id}（${next.name}）：${changed.joinToString(", ")}。")
            },
            onFailure = { errResult("写入失败：${it.message}") },
        )
    }

    override suspend fun delete(args: JsonObject, call: ToolCallContext): ToolResultContent {
        val id = args.strOrNull("id") ?: return errResult("缺少 MCP 服务器 id。")
        if (servers.getById(id) == null) return errResult("MCP 服务器不存在（$id）。")
        return runSuspendCatching { servers.delete(id) }.fold(
            onSuccess = { okResult("✅ 已删除 MCP 服务器 $id。") },
            onFailure = { errResult("删除失败：${it.message}") },
        )
    }

    private fun applyPatch(base: McpServer, payload: JsonObject): Triple<McpServer, List<String>, String?> {
        var next = base
        val changed = mutableListOf<String>()
        payload.strOrNull("name")?.let { next = next.copy(name = it); changed += "name" }
        payload.strOrNull("transport")?.let { raw ->
            val t = McpTransport.entries.firstOrNull { it.name.equals(raw, ignoreCase = true) }
                ?: return Triple(base, emptyList(), "transport 非法：$raw（HTTP|SSE|STDIO）。")
            next = next.copy(transport = t); changed += "transport"
        }
        payload.rawStrOrNull("url")?.let { next = next.copy(url = it.trim()); changed += "url" }
        payload.rawStrOrNull("command")?.let { next = next.copy(command = it.trim()); changed += "command" }
        payload.listOrNull("args")?.let { next = next.copy(args = it); changed += "args" }
        payload.rawStrOrNull("headers_json")?.let { raw ->
            val trimmed = raw.trim()
            if (trimmed.isNotEmpty() && runCatching { Json.parseToJsonElement(trimmed).jsonObject }.isFailure) {
                return Triple(base, emptyList(), "headers_json 必须为空串或合法 JSON 对象。")
            }
            next = next.copy(headersJson = trimmed); changed += "headers_json"
        }
        payload.boolOrNull("enabled")?.let { next = next.copy(enabled = it); changed += "enabled" }
        if (next.transport != McpTransport.STDIO) {
            validateOptionalHttpUrl(next.url, "MCP 服务 URL")?.let { return Triple(base, emptyList(), it) }
        }
        return Triple(next, changed, null)
    }

    private fun renderDetail(s: McpServer): String = buildString {
        appendLine("MCP 服务器 ${s.id}｜${s.name}")
        appendLine("· transport: ${s.transport} · enabled: ${s.enabled}")
        appendLine("· url: ${s.url.ifBlank { "（空）" }}")
        appendLine("· command: ${s.command.ifBlank { "（空）" }} · args: ${s.args.ifEmpty { listOf("（无）") }.joinToString(" ")}")
        appendLine("· headers_json: ${SecretMask.maskHeadersJson(s.headersJson)}")
    }
}

/** 联网搜索实例配置域（api_key 只写不读，patch 省略保留原密钥）。 */
internal class WebSearchDomainHandler(
    private val settings: WebSearchSettingsRepository,
) : ConfigDomainHandler {
    override val domain = "web_search"
    override val label = "联网搜索实例"
    override val summary = "管理 web_search_api 工具组下的联网搜索服务实例（引擎、工具名、地址、API Key 与启停）。"
    override val supportedOps = setOf(ConfigOp.GET, ConfigOp.CREATE, ConfigOp.PATCH, ConfigOp.DELETE)
    override val fields = listOf(
        FieldSpec("tool_name", "string", "暴露给模型的工具名（字母开头，仅含字母/数字/_/-，≤64字）", requiredOnCreate = true),
        FieldSpec("display_name", "string", "显示名称", requiredOnCreate = true),
        FieldSpec("engine", "string", "搜索引擎类型", requiredOnCreate = true, enumValues = WebSearchEngine.entries.map { it.name }, modelProperty = "connection"),
        FieldSpec("api_key", "string", "搜索 API Key（SearXNG 可空；查询恒脱敏，patch 省略保留原值）", secret = true, modelProperty = "connection"),
        FieldSpec("instance_url", "string", "SearXNG 实例 HTTP(S) 地址", modelProperty = "connection"),
        FieldSpec("zhipu_engine", "string", "智谱搜索档位（默认 search_pro）", modelProperty = "connection"),
        FieldSpec("description", "string", "工具描述补充"),
        FieldSpec("enabled", "boolean", "是否启用（默认 true）"),
    )

    private val allowedKeys = fields.map { it.name }.toSet()

    override suspend fun get(args: JsonObject, call: ToolCallContext): ToolResultContent {
        val all = settings.settings.first().services
        val id = args.strOrNull("id")
        if (id != null) {
            val s = all.firstOrNull { it.id == id } ?: return errResult("联网搜索实例不存在（$id）。")
            return okResult(renderDetail(s))
        }
        if (all.isEmpty()) return okResult("当前没有配置任何联网搜索实例。")
        return okResult(
            "联网搜索实例 ${all.size} 个：\n" + all.joinToString("\n") { s ->
                "· ${s.id}｜${s.displayName}（tool=${s.toolName}）｜${s.connection.engine}" +
                    "｜${if (s.enabled) "启用" else "停用"}｜ready=${s.available}｜api_key=${SecretMask.maskValue(s.connection.apiKey)}"
            },
        )
    }

    override suspend fun create(args: JsonObject, call: ToolCallContext): ToolResultContent {
        val payload = args.fieldsPayload(INTEGRATION_META_KEYS)
        validatePayloadKeys(payload, forCreate = true)?.let { return it }
        val toolName = payload.strOrNull("tool_name") ?: return errResult("缺少 tool_name。")
        if (!WebSearchToolNamePattern.matches(toolName)) {
            return errResult("tool_name 格式非法（须字母开头，仅含字母/数字/_/-，≤64字符）。")
        }
        val displayName = payload.strOrNull("display_name") ?: return errResult("缺少 display_name。")
        val rawEngine = payload.strOrNull("engine") ?: return errResult("缺少 engine（${WebSearchEngine.entries.joinToString("|")}）。")
        val engine = WebSearchEngine.entries.firstOrNull { it.name.equals(rawEngine, ignoreCase = true) }
            ?: return errResult("engine 非法：$rawEngine（${WebSearchEngine.entries.joinToString("|")}）。")
        val instanceUrl = payload.rawStrOrNull("instance_url")?.trim().orEmpty()
        validateWebSearchInstanceUrl(engine, instanceUrl)?.let { return errResult(it) }
        val service = WebSearchService(
            id = UUID.randomUUID().toString(),
            toolName = toolName,
            displayName = displayName,
            connection = WebSearchConnection(
                engine = engine,
                apiKey = payload.rawStrOrNull("api_key")?.trim().orEmpty(),
                instanceUrl = instanceUrl,
                zhipuEngine = payload.strOrNull("zhipu_engine") ?: "search_pro",
            ),
            description = payload.rawStrOrNull("description")?.trim().orEmpty(),
            enabled = payload.boolOrNull("enabled") ?: true,
        )
        return runSuspendCatching { settings.save(service, creating = true) }.fold(
            onSuccess = { okResult("✅ 已创建联网搜索实例 ${service.id}（${service.displayName}，tool=${service.toolName}）。") },
            onFailure = { errResult("创建失败：${it.message}") },
        )
    }

    override suspend fun patch(args: JsonObject, call: ToolCallContext): ToolResultContent {
        val id = args.strOrNull("id") ?: return errResult("缺少联网搜索实例 id。")
        val old = settings.settings.first().services.firstOrNull { it.id == id }
            ?: return errResult("联网搜索实例不存在（$id）。")
        val payload = args.fieldsPayload(INTEGRATION_META_KEYS)
        validatePayloadKeys(payload, forCreate = false)?.let { return it }
        var conn = old.connection
        var next = old
        val changed = mutableListOf<String>()
        payload.strOrNull("tool_name")?.let { tn ->
            if (!WebSearchToolNamePattern.matches(tn)) return errResult("tool_name 格式非法。")
            next = next.copy(toolName = tn); changed += "tool_name"
        }
        payload.strOrNull("display_name")?.let { next = next.copy(displayName = it); changed += "display_name" }
        payload.strOrNull("engine")?.let { raw ->
            val e = WebSearchEngine.entries.firstOrNull { it.name.equals(raw, ignoreCase = true) }
                ?: return errResult("engine 非法：$raw（${WebSearchEngine.entries.joinToString("|")}）。")
            conn = conn.copy(engine = e); changed += "engine"
        }
        payload.rawStrOrNull("api_key")?.let { conn = conn.copy(apiKey = it.trim()); changed += "api_key" }
        payload.rawStrOrNull("instance_url")?.let { conn = conn.copy(instanceUrl = it.trim()); changed += "instance_url" }
        payload.strOrNull("zhipu_engine")?.let { conn = conn.copy(zhipuEngine = it); changed += "zhipu_engine" }
        payload.rawStrOrNull("description")?.let { next = next.copy(description = it.trim()); changed += "description" }
        payload.boolOrNull("enabled")?.let { next = next.copy(enabled = it); changed += "enabled" }
        if (changed.isEmpty()) return errResult("没有可应用的字段。合法字段：${allowedKeys.joinToString(", ")}")
        validateWebSearchInstanceUrl(conn.engine, conn.instanceUrl)?.let { return errResult(it) }
        next = next.copy(connection = conn)
        return runSuspendCatching { settings.save(next, creating = false) }.fold(
            onSuccess = {
                okResult("✅ 已更新联网搜索实例 ${next.id}（${next.displayName}）：${changed.joinToString(", ")}。")
            },
            onFailure = { errResult("写入失败：${it.message}") },
        )
    }

    override suspend fun delete(args: JsonObject, call: ToolCallContext): ToolResultContent {
        val id = args.strOrNull("id") ?: return errResult("缺少联网搜索实例 id。")
        if (settings.settings.first().services.none { it.id == id }) return errResult("联网搜索实例不存在（$id）。")
        return runSuspendCatching { settings.remove(id) }.fold(
            onSuccess = { okResult("✅ 已删除联网搜索实例 $id。") },
            onFailure = { errResult("删除失败：${it.message}") },
        )
    }

    private fun renderDetail(s: WebSearchService): String = buildString {
        appendLine("联网搜索实例 ${s.id}｜${s.displayName}")
        appendLine("· tool_name: ${s.toolName} · engine: ${s.connection.engine} · enabled: ${s.enabled} · ready: ${s.available}")
        appendLine("· api_key: ${SecretMask.maskValue(s.connection.apiKey)}")
        appendLine("· instance_url: ${s.connection.instanceUrl.ifBlank { "（空）" }} · zhipu_engine: ${s.connection.zhipuEngine}")
        appendLine("· description: ${s.description.ifBlank { "（默认）" }}")
    }
}

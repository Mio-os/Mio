package com.mine.mio.core.plugin

import com.mine.mio.core.domain.tool.PluginHostExtendedApi
import com.mine.mio.core.domain.tool.PluginKnowledgeBaseSummary
import com.mine.mio.core.domain.tool.PluginKnowledgeSearchSummary
import com.mine.mio.core.domain.tool.PluginMemoryFileSummary
import com.mine.mio.core.domain.tool.PluginMemoryWriteInput
import com.mine.mio.core.domain.tool.PluginMemoryWriteOutcome
import com.mine.mio.core.domain.tool.PluginPermission
import com.mine.mio.core.domain.tool.PluginPresetDto
import com.mine.mio.core.domain.tool.PluginRegexDto
import com.mine.mio.core.domain.tool.PluginToolCallResult
import com.mine.mio.core.domain.tool.PluginToolSummary
import com.mine.mio.core.domain.tool.PluginWorldBookDto
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

// 二期扩展宿主 API 权限门控桥（tools / memory / knowledge / presets / worldbooks / regex）。
// 未在 manifest.permissions 声明的权限对应桥函数不挂载，在 JS 中一律为 undefined。
internal object PluginExtendedBridges {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Serializable
    private data class MemoryQuery(
        val scopeType: String = "global",
        val scopeId: String = "",
        val category: String = "comprehensive",
        val name: String = "",
        val ifVersion: String? = null,
    )

    @Serializable
    private data class KnowledgeSearchArgs(val kbId: String, val query: String, val topK: Int? = null)

    @Serializable
    private data class RegexListArgs(val assistantId: String? = null, val presetId: String? = null)

    fun forPlugin(manifest: PluginManifest, api: PluginHostExtendedApi?): Map<String, PluginBridge> {
        if (api == null) return emptyMap()
        val perms = manifest.permissions.toSet()
        return buildMap {
            if (PluginPermission.TOOLS_INVOKE.key in perms) putTools(api)
            if (PluginPermission.MEMORY_READ.key in perms) putMemoryRead(api)
            if (PluginPermission.MEMORY_WRITE.key in perms) putMemoryWrite(api)
            if (PluginPermission.KNOWLEDGE_READ.key in perms) putKnowledgeRead(api)
            if (PluginPermission.PRESETS_READ.key in perms) putPresetsRead(api)
            if (PluginPermission.PRESETS_WRITE.key in perms) putPresetsWrite(api)
        }
    }

    private fun MutableMap<String, PluginBridge>.putTools(api: PluginHostExtendedApi) {
        put("__mio_tools_list", PluginBridge {
            json.encodeToString(ListSerializer(PluginToolSummary.serializer()), runBlocking { api.listTools() })
        })
        put("__mio_tools_call", PluginBridge { args ->
            val name = requireArg(args, 0, "mio.tools.call", "name")
            val rawArgs = args.getOrNull(1)
            val parsedArgs = if (rawArgs.isNullOrBlank() || rawArgs == "undefined" || rawArgs == "null") {
                JsonObject(emptyMap())
            } else {
                json.parseToJsonElement(rawArgs) as? JsonObject
                    ?: throw PluginException("mio.tools.call 参数必须是 JSON 对象")
            }
            val sid = args.getOrNull(2)?.trim()?.ifBlank { null }
            val result = runBlocking { api.callTool(name, parsedArgs, sid) }
            json.encodeToString(PluginToolCallResult.serializer(), result)
        })
    }

    private fun MutableMap<String, PluginBridge>.putMemoryRead(api: PluginHostExtendedApi) {
        put("__mio_memory_list", PluginBridge { args ->
            val q = decodeOrDefault(args.getOrNull(0), MemoryQuery())
            val list = runBlocking { api.listMemory(q.scopeType, q.scopeId) }
            json.encodeToString(ListSerializer(PluginMemoryFileSummary.serializer()), list)
        })
        put("__mio_memory_read", PluginBridge { args ->
            val q = decodeRequired<MemoryQuery>(args.getOrNull(0), "mio.memory.read")
            if (q.name.isBlank()) throw PluginException("mio.memory.read 缺少 name")
            val file = runBlocking { api.readMemory(q.scopeType, q.scopeId, q.category, q.name) }
            json.encodeToString(PluginMemoryFileSummary.serializer().nullable, file)
        })
    }

    private fun MutableMap<String, PluginBridge>.putMemoryWrite(api: PluginHostExtendedApi) {
        put("__mio_memory_write", PluginBridge { args ->
            val input = decodeRequired<PluginMemoryWriteInput>(args.getOrNull(0), "mio.memory.write")
            val res = runBlocking { api.writeMemory(input) }
            json.encodeToString(PluginMemoryWriteOutcome.serializer(), res)
        })
        put("__mio_memory_delete", PluginBridge { args ->
            val q = decodeRequired<MemoryQuery>(args.getOrNull(0), "mio.memory.delete")
            if (q.name.isBlank()) throw PluginException("mio.memory.delete 缺少 name")
            val res = runBlocking { api.deleteMemory(q.scopeType, q.scopeId, q.category, q.name, q.ifVersion) }
            json.encodeToString(PluginMemoryWriteOutcome.serializer(), res)
        })
    }

    private fun MutableMap<String, PluginBridge>.putKnowledgeRead(api: PluginHostExtendedApi) {
        put("__mio_knowledge_list", PluginBridge {
            json.encodeToString(ListSerializer(PluginKnowledgeBaseSummary.serializer()), runBlocking { api.listKnowledgeBases() })
        })
        put("__mio_knowledge_search", PluginBridge { args ->
            val q = decodeRequired<KnowledgeSearchArgs>(args.getOrNull(0), "mio.knowledge.search")
            if (q.kbId.isBlank() || q.query.isBlank()) throw PluginException("mio.knowledge.search 缺少 kbId 或 query")
            val res = runBlocking { api.searchKnowledge(q.kbId, q.query, q.topK) }
            json.encodeToString(PluginKnowledgeSearchSummary.serializer(), res)
        })
    }

    private fun MutableMap<String, PluginBridge>.putPresetsRead(api: PluginHostExtendedApi) {
        put("__mio_presets_list", PluginBridge {
            json.encodeToString(ListSerializer(PluginPresetDto.serializer()), runBlocking { api.listPresets() })
        })
        put("__mio_presets_get", PluginBridge { args ->
            val id = requireArg(args, 0, "mio.presets.get", "id")
            json.encodeToString(PluginPresetDto.serializer().nullable, runBlocking { api.getPreset(id) })
        })
        put("__mio_worldbooks_list", PluginBridge { args ->
            val aid = args.getOrNull(0)?.trim()?.ifBlank { null }
            json.encodeToString(ListSerializer(PluginWorldBookDto.serializer()), runBlocking { api.listWorldBooks(aid) })
        })
        put("__mio_worldbooks_get", PluginBridge { args ->
            val id = requireArg(args, 0, "mio.worldbooks.get", "id")
            json.encodeToString(PluginWorldBookDto.serializer().nullable, runBlocking { api.getWorldBook(id) })
        })
        put("__mio_regex_list", PluginBridge { args ->
            val q = decodeOrDefault(args.getOrNull(0), RegexListArgs())
            val list = runBlocking { api.listRegex(q.assistantId?.ifBlank { null }, q.presetId?.ifBlank { null }) }
            json.encodeToString(ListSerializer(PluginRegexDto.serializer()), list)
        })
        put("__mio_regex_get", PluginBridge { args ->
            val id = requireArg(args, 0, "mio.regex.get", "id")
            json.encodeToString(PluginRegexDto.serializer().nullable, runBlocking { api.getRegex(id) })
        })
    }

    private fun MutableMap<String, PluginBridge>.putPresetsWrite(api: PluginHostExtendedApi) {
        put("__mio_presets_upsert", PluginBridge { args ->
            val dto = decodeRequired<PluginPresetDto>(args.getOrNull(0), "mio.presets.upsert")
            json.encodeToString(PluginPresetDto.serializer(), runBlocking { api.upsertPreset(dto) })
        })
        put("__mio_presets_delete", PluginBridge { args ->
            val id = requireArg(args, 0, "mio.presets.delete", "id")
            if (runBlocking { api.deletePreset(id) }) "true" else "false"
        })
        put("__mio_worldbooks_upsert", PluginBridge { args ->
            val dto = decodeRequired<PluginWorldBookDto>(args.getOrNull(0), "mio.worldbooks.upsert")
            json.encodeToString(PluginWorldBookDto.serializer(), runBlocking { api.upsertWorldBook(dto) })
        })
        put("__mio_worldbooks_delete", PluginBridge { args ->
            val id = requireArg(args, 0, "mio.worldbooks.delete", "id")
            if (runBlocking { api.deleteWorldBook(id) }) "true" else "false"
        })
        put("__mio_regex_upsert", PluginBridge { args ->
            val dto = decodeRequired<PluginRegexDto>(args.getOrNull(0), "mio.regex.upsert")
            json.encodeToString(PluginRegexDto.serializer(), runBlocking { api.upsertRegex(dto) })
        })
        put("__mio_regex_delete", PluginBridge { args ->
            val id = requireArg(args, 0, "mio.regex.delete", "id")
            if (runBlocking { api.deleteRegex(id) }) "true" else "false"
        })
    }

    private fun requireArg(args: List<String>, index: Int, apiName: String, param: String): String {
        val value = args.getOrNull(index).orEmpty().trim()
        if (value.isBlank()) throw PluginException("$apiName 缺少参数 $param")
        return value
    }

    private inline fun <reified T> decodeOrDefault(raw: String?, fallback: T): T {
        if (raw.isNullOrBlank() || raw == "undefined" || raw == "null") return fallback
        return try { json.decodeFromString(raw) } catch (e: Throwable) {
            throw PluginException("参数 JSON 格式非法：${e.message ?: "格式错误"}")
        }
    }

    private inline fun <reified T> decodeRequired(raw: String?, apiName: String): T {
        if (raw.isNullOrBlank() || raw == "undefined" || raw == "null") {
            throw PluginException("$apiName 缺少必填对象参数")
        }
        return try { json.decodeFromString(raw) } catch (e: Throwable) {
            throw PluginException("$apiName 参数格式非法：${e.message ?: "JSON 错误"}")
        }
    }

    val MIO_EXTENDED_PREAMBLE: String = """
        (() => {
          if (__mio_has("__mio_tools_list")) {
            mio.tools = {
              list: async () => JSON.parse(await __mio_call("__mio_tools_list", [])),
              call: async (name, args, sessionId) => JSON.parse(await __mio_call("__mio_tools_call", [String(name ?? ""), JSON.stringify(args || {}), sessionId ? String(sessionId) : ""]))
            };
          }
          const mem = {};
          if (__mio_has("__mio_memory_list")) {
            mem.list = async (opts) => JSON.parse(await __mio_call("__mio_memory_list", [JSON.stringify(opts || {})]));
            mem.read = async (opts) => JSON.parse(await __mio_call("__mio_memory_read", [JSON.stringify(opts || {})]));
          }
          if (__mio_has("__mio_memory_write")) {
            mem.write = async (opts) => JSON.parse(await __mio_call("__mio_memory_write", [JSON.stringify(opts || {})]));
            mem.delete = async (opts) => JSON.parse(await __mio_call("__mio_memory_delete", [JSON.stringify(opts || {})]));
          }
          if (Object.keys(mem).length > 0) mio.memory = mem;

          if (__mio_has("__mio_knowledge_list")) {
            mio.knowledge = {
              list: async () => JSON.parse(await __mio_call("__mio_knowledge_list", [])),
              search: async (kbId, query, topK) => {
                const req = { kbId: String(kbId ?? ""), query: String(query ?? "") };
                if (topK !== undefined && topK !== null) req.topK = Number(topK);
                return JSON.parse(await __mio_call("__mio_knowledge_search", [JSON.stringify(req)]));
              }
            };
          }
          const p = {};
          if (__mio_has("__mio_presets_list")) {
            p.list = async () => JSON.parse(await __mio_call("__mio_presets_list", []));
            p.get = async (id) => JSON.parse(await __mio_call("__mio_presets_get", [String(id ?? "")]));
          }
          if (__mio_has("__mio_presets_upsert")) {
            p.upsert = async (obj) => JSON.parse(await __mio_call("__mio_presets_upsert", [JSON.stringify(obj || {})]));
            p.delete = async (id) => (await __mio_call("__mio_presets_delete", [String(id ?? "")])) === "true";
          }
          if (Object.keys(p).length > 0) mio.presets = p;

          const wb = {};
          if (__mio_has("__mio_worldbooks_list")) {
            wb.list = async (aid) => JSON.parse(await __mio_call("__mio_worldbooks_list", [aid ? String(aid) : ""]));
            wb.get = async (id) => JSON.parse(await __mio_call("__mio_worldbooks_get", [String(id ?? "")]));
          }
          if (__mio_has("__mio_worldbooks_upsert")) {
            wb.upsert = async (obj) => JSON.parse(await __mio_call("__mio_worldbooks_upsert", [JSON.stringify(obj || {})]));
            wb.delete = async (id) => (await __mio_call("__mio_worldbooks_delete", [String(id ?? "")])) === "true";
          }
          if (Object.keys(wb).length > 0) mio.worldbooks = wb;

          const rx = {};
          if (__mio_has("__mio_regex_list")) {
            rx.list = async (opts) => JSON.parse(await __mio_call("__mio_regex_list", [JSON.stringify(opts || {})]));
            rx.get = async (id) => JSON.parse(await __mio_call("__mio_regex_get", [String(id ?? "")]));
          }
          if (__mio_has("__mio_regex_upsert")) {
            rx.upsert = async (obj) => JSON.parse(await __mio_call("__mio_regex_upsert", [JSON.stringify(obj || {})]));
            rx.delete = async (id) => (await __mio_call("__mio_regex_delete", [String(id ?? "")])) === "true";
          }
          if (Object.keys(rx).length > 0) mio.regex = rx;
        })();
    """.trimIndent()
}

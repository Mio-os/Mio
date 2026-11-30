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
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.json.JsonObject

// 二期扩展宿主 API 权限门控桥（tools / memory / knowledge / presets / worldbooks / regex），单源声明生成。
internal object PluginExtendedBridges {
    private val json = PluginBridgeCodec.json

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

    private fun groupsFor(api: PluginHostExtendedApi?): List<PluginBridgeGroup> = listOf(
        PluginBridgeGroup(
            namespace = "tools",
            methods = listOf(
                PluginBridgeMethod("list", "__mio_tools_list", PluginPermission.TOOLS_INVOKE.key, argMode = PluginBridgeArgMode.NONE,
                    handler = PluginBridge { json.encodeToString(ListSerializer(PluginToolSummary.serializer()), checkNotNull(api).listTools()) }),
                PluginBridgeMethod(
                    method = "call",
                    bridgeName = "__mio_tools_call",
                    permission = PluginPermission.TOOLS_INVOKE.key,
                    customJs = { b ->
                        """async (name, args, sessionId) => JSON.parse(await __mio_call("$b", [String(name ?? ""), JSON.stringify(args || {}), sessionId ? String(sessionId) : ""]))"""
                    },
                    handler = PluginBridge { args ->
                        val name = PluginBridgeCodec.requireArg(args, 0, "mio.tools.call", "name")
                        val rawArgs = args.getOrNull(1)
                        val parsedArgs = if (rawArgs.isNullOrBlank() || rawArgs == "undefined" || rawArgs == "null") {
                            JsonObject(emptyMap())
                        } else {
                            json.parseToJsonElement(rawArgs) as? JsonObject
                                ?: throw PluginException("mio.tools.call 参数必须是 JSON 对象")
                        }
                        val sid = args.getOrNull(2)?.trim()?.ifBlank { null }
                        json.encodeToString(PluginToolCallResult.serializer(), checkNotNull(api).callTool(name, parsedArgs, sid))
                    },
                ),
            ),
        ),
        PluginBridgeGroup(
            namespace = "memory",
            methods = listOf(
                PluginBridgeMethod("list", "__mio_memory_list", PluginPermission.MEMORY_READ.key, argMode = PluginBridgeArgMode.JSON_OBJECT,
                    handler = PluginBridge { args ->
                        val q = PluginBridgeCodec.decodeOrDefault(args.getOrNull(0), MemoryQuery())
                        json.encodeToString(ListSerializer(PluginMemoryFileSummary.serializer()), checkNotNull(api).listMemory(q.scopeType, q.scopeId))
                    }),
                PluginBridgeMethod("read", "__mio_memory_read", PluginPermission.MEMORY_READ.key, argMode = PluginBridgeArgMode.JSON_OBJECT,
                    handler = PluginBridge { args ->
                        val q = PluginBridgeCodec.decodeRequired<MemoryQuery>(args.getOrNull(0), "mio.memory.read")
                        if (q.name.isBlank()) throw PluginException("mio.memory.read 缺少 name")
                        json.encodeToString(PluginMemoryFileSummary.serializer().nullable, checkNotNull(api).readMemory(q.scopeType, q.scopeId, q.category, q.name))
                    }),
                PluginBridgeMethod("write", "__mio_memory_write", PluginPermission.MEMORY_WRITE.key, argMode = PluginBridgeArgMode.JSON_OBJECT,
                    handler = PluginBridge { args ->
                        val input = PluginBridgeCodec.decodeRequired<PluginMemoryWriteInput>(args.getOrNull(0), "mio.memory.write")
                        json.encodeToString(PluginMemoryWriteOutcome.serializer(), checkNotNull(api).writeMemory(input))
                    }),
                PluginBridgeMethod("delete", "__mio_memory_delete", PluginPermission.MEMORY_WRITE.key, argMode = PluginBridgeArgMode.JSON_OBJECT,
                    handler = PluginBridge { args ->
                        val q = PluginBridgeCodec.decodeRequired<MemoryQuery>(args.getOrNull(0), "mio.memory.delete")
                        if (q.name.isBlank()) throw PluginException("mio.memory.delete 缺少 name")
                        json.encodeToString(PluginMemoryWriteOutcome.serializer(), checkNotNull(api).deleteMemory(q.scopeType, q.scopeId, q.category, q.name, q.ifVersion))
                    }),
            ),
        ),
        PluginBridgeGroup(
            namespace = "knowledge",
            methods = listOf(
                PluginBridgeMethod("list", "__mio_knowledge_list", PluginPermission.KNOWLEDGE_READ.key, argMode = PluginBridgeArgMode.NONE,
                    handler = PluginBridge { json.encodeToString(ListSerializer(PluginKnowledgeBaseSummary.serializer()), checkNotNull(api).listKnowledgeBases()) }),
                PluginBridgeMethod(
                    method = "search",
                    bridgeName = "__mio_knowledge_search",
                    permission = PluginPermission.KNOWLEDGE_READ.key,
                    customJs = { b ->
                        """async (kbId, query, topK) => { const req = { kbId: String(kbId ?? ""), query: String(query ?? "") }; if (topK !== undefined && topK !== null) req.topK = Number(topK); return JSON.parse(await __mio_call("$b", [JSON.stringify(req)])); }"""
                    },
                    handler = PluginBridge { args ->
                        val q = PluginBridgeCodec.decodeRequired<KnowledgeSearchArgs>(args.getOrNull(0), "mio.knowledge.search")
                        if (q.kbId.isBlank() || q.query.isBlank()) throw PluginException("mio.knowledge.search 缺少 kbId 或 query")
                        json.encodeToString(PluginKnowledgeSearchSummary.serializer(), checkNotNull(api).searchKnowledge(q.kbId, q.query, q.topK))
                    },
                ),
            ),
        ),
        PluginBridgeGroup(
            namespace = "presets",
            methods = listOf(
                PluginBridgeMethod("list", "__mio_presets_list", PluginPermission.PRESETS_READ.key, argMode = PluginBridgeArgMode.NONE,
                    handler = PluginBridge { json.encodeToString(ListSerializer(PluginPresetDto.serializer()), checkNotNull(api).listPresets()) }),
                PluginBridgeMethod("get", "__mio_presets_get", PluginPermission.PRESETS_READ.key, argMode = PluginBridgeArgMode.STRING_ARGS,
                    handler = PluginBridge { args ->
                        val id = PluginBridgeCodec.requireArg(args, 0, "mio.presets.get", "id")
                        json.encodeToString(PluginPresetDto.serializer().nullable, checkNotNull(api).getPreset(id))
                    }),
                PluginBridgeMethod("upsert", "__mio_presets_upsert", PluginPermission.PRESETS_WRITE.key, argMode = PluginBridgeArgMode.JSON_OBJECT,
                    handler = PluginBridge { args ->
                        val dto = PluginBridgeCodec.decodeRequired<PluginPresetDto>(args.getOrNull(0), "mio.presets.upsert")
                        json.encodeToString(PluginPresetDto.serializer(), checkNotNull(api).upsertPreset(dto))
                    }),
                PluginBridgeMethod("delete", "__mio_presets_delete", PluginPermission.PRESETS_WRITE.key,
                    argMode = PluginBridgeArgMode.STRING_ARGS, returnMode = PluginBridgeReturnMode.BOOLEAN,
                    handler = PluginBridge { args ->
                        val id = PluginBridgeCodec.requireArg(args, 0, "mio.presets.delete", "id")
                        if (checkNotNull(api).deletePreset(id)) "true" else "false"
                    }),
            ),
        ),
        PluginBridgeGroup(
            namespace = "worldbooks",
            methods = listOf(
                PluginBridgeMethod("list", "__mio_worldbooks_list", PluginPermission.PRESETS_READ.key, argMode = PluginBridgeArgMode.STRING_ARGS,
                    handler = PluginBridge { args ->
                        val aid = args.getOrNull(0)?.trim()?.ifBlank { null }
                        json.encodeToString(ListSerializer(PluginWorldBookDto.serializer()), checkNotNull(api).listWorldBooks(aid))
                    }),
                PluginBridgeMethod("get", "__mio_worldbooks_get", PluginPermission.PRESETS_READ.key, argMode = PluginBridgeArgMode.STRING_ARGS,
                    handler = PluginBridge { args ->
                        val id = PluginBridgeCodec.requireArg(args, 0, "mio.worldbooks.get", "id")
                        json.encodeToString(PluginWorldBookDto.serializer().nullable, checkNotNull(api).getWorldBook(id))
                    }),
                PluginBridgeMethod("upsert", "__mio_worldbooks_upsert", PluginPermission.PRESETS_WRITE.key, argMode = PluginBridgeArgMode.JSON_OBJECT,
                    handler = PluginBridge { args ->
                        val dto = PluginBridgeCodec.decodeRequired<PluginWorldBookDto>(args.getOrNull(0), "mio.worldbooks.upsert")
                        json.encodeToString(PluginWorldBookDto.serializer(), checkNotNull(api).upsertWorldBook(dto))
                    }),
                PluginBridgeMethod("delete", "__mio_worldbooks_delete", PluginPermission.PRESETS_WRITE.key,
                    argMode = PluginBridgeArgMode.STRING_ARGS, returnMode = PluginBridgeReturnMode.BOOLEAN,
                    handler = PluginBridge { args ->
                        val id = PluginBridgeCodec.requireArg(args, 0, "mio.worldbooks.delete", "id")
                        if (checkNotNull(api).deleteWorldBook(id)) "true" else "false"
                    }),
            ),
        ),
        PluginBridgeGroup(
            namespace = "regex",
            methods = listOf(
                PluginBridgeMethod("list", "__mio_regex_list", PluginPermission.PRESETS_READ.key, argMode = PluginBridgeArgMode.JSON_OBJECT,
                    handler = PluginBridge { args ->
                        val q = PluginBridgeCodec.decodeOrDefault(args.getOrNull(0), RegexListArgs())
                        json.encodeToString(ListSerializer(PluginRegexDto.serializer()), checkNotNull(api).listRegex(q.assistantId?.ifBlank { null }, q.presetId?.ifBlank { null }))
                    }),
                PluginBridgeMethod("get", "__mio_regex_get", PluginPermission.PRESETS_READ.key, argMode = PluginBridgeArgMode.STRING_ARGS,
                    handler = PluginBridge { args ->
                        val id = PluginBridgeCodec.requireArg(args, 0, "mio.regex.get", "id")
                        json.encodeToString(PluginRegexDto.serializer().nullable, checkNotNull(api).getRegex(id))
                    }),
                PluginBridgeMethod("upsert", "__mio_regex_upsert", PluginPermission.PRESETS_WRITE.key, argMode = PluginBridgeArgMode.JSON_OBJECT,
                    handler = PluginBridge { args ->
                        val dto = PluginBridgeCodec.decodeRequired<PluginRegexDto>(args.getOrNull(0), "mio.regex.upsert")
                        json.encodeToString(PluginRegexDto.serializer(), checkNotNull(api).upsertRegex(dto))
                    }),
                PluginBridgeMethod("delete", "__mio_regex_delete", PluginPermission.PRESETS_WRITE.key,
                    argMode = PluginBridgeArgMode.STRING_ARGS, returnMode = PluginBridgeReturnMode.BOOLEAN,
                    handler = PluginBridge { args ->
                        val id = PluginBridgeCodec.requireArg(args, 0, "mio.regex.delete", "id")
                        if (checkNotNull(api).deleteRegex(id)) "true" else "false"
                    }),
            ),
        ),
    )

    fun forPlugin(manifest: PluginManifest, api: PluginHostExtendedApi?): Map<String, PluginBridge> =
        if (api == null) emptyMap() else groupsFor(api).toBridges(manifest.permissions)

    val MIO_EXTENDED_PREAMBLE: String = groupsFor(null).generateJsPreamble()
}

package com.mine.mio.core.tools.local.appconfig

import com.mine.mio.core.domain.tool.APP_CONFIG_TOOL_ID
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.ToolAccess
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.ToolSource
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

// appconfig 组聚合入口：5 个统一元工具（config_schema / config_get / config_create / config_patch / config_delete）。
// 读工具标 READ（支持并行、PLAN 放行），写/删工具标 CHANGE（独占串行、遵循常规会话权限档位）。
fun appConfigTools(deps: AppConfigDeps): List<Tool> {
    val registry = buildConfigDomainRegistry(deps)
    return listOf(
        ConfigSchemaTool(registry),
        ConfigGetTool(registry),
        ConfigCreateTool(registry),
        ConfigPatchTool(registry),
        ConfigDeleteTool(registry),
    )
}

internal fun buildConfigDomainRegistry(deps: AppConfigDeps): ConfigDomainRegistry {
    val handlers = buildList {
        add(GlobalConfigDomainHandler(deps))
        add(SessionConfigDomainHandler(deps))
        add(SessionIndexDomainHandler(deps))
        add(AssistantDomainHandler(deps))
        add(PresetDomainHandler(deps))
        add(PresetEntryDomainHandler(deps))
        add(RegexDomainHandler(deps))
        add(RegexGroupDomainHandler(deps))
        add(ToolGroupIndexDomainHandler(deps))
        add(HookIndexDomainHandler(deps))
        // 阶段 B 扩展配置域将按依赖装配自动挂入（保持 5 工具数量不变）
        addAll(extendedDomainHandlers(deps))
    }
    return ConfigDomainRegistry(handlers)
}

// 阶段 B 扩展配置域：按依赖自动挂入，5 工具数量保持恒定。
internal fun extendedDomainHandlers(deps: AppConfigDeps): List<ConfigDomainHandler> = buildList {
    deps.providers?.let { add(ProviderDomainHandler(it)) }
    add(ModelDomainHandler(deps))
    deps.knowledgeBases?.let { add(KnowledgeBaseDomainHandler(deps, it)) }
    deps.workEnvs?.let { add(WorkEnvDomainHandler(it)) }
    deps.userProfile?.let { add(UserProfileDomainHandler(it)) }
    deps.toolDescriptions?.let { add(ToolDescriptionDomainHandler(it)) }
    deps.toolSettings?.let { add(ToolSettingsDomainHandler(it)) }
    deps.mcpServers?.let { add(McpServerDomainHandler(it)) }
    deps.webSearchSettings?.let { add(WebSearchDomainHandler(it)) }
    deps.voiceProfiles?.let { add(VoiceProfileDomainHandler(it)) }
    deps.advancedImageProfiles?.let { add(AdvancedImageProfileDomainHandler(it)) }
    deps.videoProfiles?.let { add(VideoProfileDomainHandler(it)) }
    deps.automations?.let { add(AutomationDomainHandler(deps, it)) }
}

private fun validateExplicitFieldsArg(
    arguments: JsonObject,
    handler: ConfigDomainHandler,
    forCreate: Boolean,
): ToolResultContent? {
    val rawFields = arguments["fields"] ?: return null
    if (rawFields is JsonNull) return null
    val obj = rawFields as? JsonObject ?: return errResult("参数 fields 必须是 JSON 对象。")
    return handler.validatePayloadKeys(obj, forCreate = forCreate)
}

private fun domainSchemaProperty(registry: ConfigDomainRegistry, description: String): JsonObject =
    buildJsonObject {
        put("type", "string")
        put("description", description)
        put("enum", buildJsonArray { registry.domainIds.forEach { add(it) } })
    }

class ConfigSchemaTool internal constructor(private val registry: ConfigDomainRegistry) : Tool {
    override val definition = ToolDefinition(
        name = "config_schema",
        description = "查询配置域总目录或指定域的字段说明书（字段名、类型、枚举、引用域、生效时机）。" +
            "修改不熟悉的配置域前先调用本工具，避免盲猜字段名。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put("domain", domainSchemaProperty(registry, "配置域 id；省略则返回全部配置域总目录"))
                },
            )
        },
        source = ToolSource.LOCAL,
        group = APP_CONFIG_TOOL_ID,
        access = ToolAccess.READ,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val domain = arguments.strOrNull("domain")
            ?: return okResult(registry.renderCatalog())
        val handler = registry.find(domain) ?: return registry.unknownDomainError(domain)
        return okResult(registry.renderSchema(handler))
    }
}

class ConfigGetTool internal constructor(private val registry: ConfigDomainRegistry) : Tool {
    override val definition = ToolDefinition(
        name = "config_get",
        description = "读取配置列表索引、单条资源详情或单态配置现值。集合域省略 id 返回列表，传 id 返回详情；" +
            "单态域（global_config/session_config 等）直接返回现值。密钥字段恒脱敏不返回明文。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put("domain", domainSchemaProperty(registry, "配置域 id（必填）"))
                    put("id", buildJsonObject { put("type", "string"); put("description", "资源 id；集合域省略则列列表，session_config/assistant 省略则取当前会话/助手") })
                    put("parent_id", buildJsonObject { put("type", "string"); put("description", "子资源父级 id（如 preset_entry 的 preset_id，regex 的 owner/group id）") })
                    put("scope", buildJsonObject { put("type", "string"); put("description", "过滤范围（如 regex 的 global|assistant|group）") })
                    put("detail", buildJsonObject { put("type", "string"); put("description", "可选明细键（如 preset 按条目 identifier 读正文）") })
                    put("limit", buildJsonObject { put("type", "integer"); put("description", "列表最多返回条数") })
                },
            )
            put("required", buildJsonArray { add("domain") })
        },
        source = ToolSource.LOCAL,
        group = APP_CONFIG_TOOL_ID,
        access = ToolAccess.READ,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val domain = arguments.strOrNull("domain")
        val handler = registry.find(domain) ?: return registry.unknownDomainError(domain)
        return handler.get(arguments, call)
    }
}

class ConfigCreateTool internal constructor(private val registry: ConfigDomainRegistry) : Tool {
    override val definition = ToolDefinition(
        name = "config_create",
        description = "在指定配置域新建资源（含复制助手/预设、导入 ST 角色卡 JSON 等）。" +
            "写前先调用 config_schema 确认字段，或用 config_get 查合法引用 id。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put("domain", domainSchemaProperty(registry, "目标配置域 id（必填）"))
                    put("parent_id", buildJsonObject { put("type", "string"); put("description", "父级 id（如 preset_entry 对应的 preset_id）") })
                    put("fields", buildJsonObject { put("type", "object"); put("description", "新建字段对象（键值对见 config_schema）") })
                    put("from_copy", buildJsonObject { put("type", "string"); put("description", "可选：从已有资源 id 复制创建（assistant/preset/automation 支持）") })
                    put("from_card_json", buildJsonObject { put("type", "string"); put("description", "可选：SillyTavern V2/V3 角色卡 JSON 全文（assistant 专用）") })
                },
            )
            put("required", buildJsonArray { add("domain") })
        },
        source = ToolSource.LOCAL,
        group = APP_CONFIG_TOOL_ID,
        access = ToolAccess.CHANGE,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val domain = arguments.strOrNull("domain")
        val handler = registry.find(domain) ?: return registry.unknownDomainError(domain)
        if (ConfigOp.CREATE !in handler.supportedOps) return handler.unsupported("create")
        validateExplicitFieldsArg(arguments, handler, forCreate = true)?.let { return it }
        return handler.create(arguments, call)
    }
}

class ConfigPatchTool internal constructor(private val registry: ConfigDomainRegistry) : Tool {
    override val definition = ToolDefinition(
        name = "config_patch",
        description = "局部增量修改指定配置或资源，未传入的字段保持原值。" +
            "支持集合资源（传 id）与单态配置（global_config/session_config 等；session_config/assistant 省略 id 时改当前会话/助手）。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put("domain", domainSchemaProperty(registry, "目标配置域 id（必填）"))
                    put("id", buildJsonObject { put("type", "string"); put("description", "目标资源 id；session_config/assistant 省略时取当前会话/助手，global_config 可省") })
                    put("parent_id", buildJsonObject { put("type", "string"); put("description", "父级 id（如 preset_entry 对应的 preset_id）") })
                    put("fields", buildJsonObject { put("type", "object"); put("description", "要修改的字段键值对（见 config_schema）") })
                },
            )
            put("required", buildJsonArray { add("domain") })
        },
        source = ToolSource.LOCAL,
        group = APP_CONFIG_TOOL_ID,
        access = ToolAccess.CHANGE,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val domain = arguments.strOrNull("domain")
        val handler = registry.find(domain) ?: return registry.unknownDomainError(domain)
        if (ConfigOp.PATCH !in handler.supportedOps) return handler.unsupported("patch")
        validateExplicitFieldsArg(arguments, handler, forCreate = false)?.let { return it }
        return handler.patch(arguments, call)
    }
}

class ConfigDeleteTool internal constructor(private val registry: ConfigDomainRegistry) : Tool {
    override val definition = ToolDefinition(
        name = "config_delete",
        description = "删除指定配置域中的资源（不可撤销；内置默认助手/内置预设/系统自动化任务由后端守卫拒绝删除）。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put("domain", domainSchemaProperty(registry, "目标配置域 id（必填）"))
                    put("id", buildJsonObject { put("type", "string"); put("description", "要删除的资源 id（必填；assistant 省略时为当前助手）") })
                    put("parent_id", buildJsonObject { put("type", "string"); put("description", "父级 id（如 preset_entry 对应的 preset_id）") })
                },
            )
            put("required", buildJsonArray { add("domain") })
        },
        source = ToolSource.LOCAL,
        group = APP_CONFIG_TOOL_ID,
        access = ToolAccess.CHANGE,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val domain = arguments.strOrNull("domain")
        val handler = registry.find(domain) ?: return registry.unknownDomainError(domain)
        if (ConfigOp.DELETE !in handler.supportedOps) return handler.unsupported("delete")
        return handler.delete(arguments, call)
    }
}

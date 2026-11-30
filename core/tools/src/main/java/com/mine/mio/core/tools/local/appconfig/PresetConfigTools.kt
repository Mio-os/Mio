package com.mine.mio.core.tools.local.appconfig

import com.mine.mio.core.domain.prompt.preset.DefaultPresetFactory
import com.mine.mio.core.domain.tool.APP_CONFIG_TOOL_ID
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.BUILTIN_PRESET_IDS
import com.mine.mio.core.model.PresetEntry
import com.mine.mio.core.model.TavernPreset
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.ToolSource
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import com.mine.mio.core.domain.coroutines.runSuspendCatching

// appconfig·预设六件：list / get / create / update(头级) / entry_update(条目级) / delete。
// 写口 = PresetRepository.upsert/delete（与 UI 预设页同一个函数）；内置预设可改内容（UI 同样可改），
// 但删不掉——repo 里的 check 会把「内置预设不可删除」原样回填给模型，工具不另设闸。
fun presetConfigTools(deps: AppConfigDeps): List<Tool> =
    listOf(
        PresetListTool(deps),
        PresetGetTool(deps),
        PresetCreateTool(deps),
        PresetUpdateTool(deps),
        PresetEntryUpdateTool(deps),
        PresetDeleteTool(deps),
    )

class PresetListTool(private val deps: AppConfigDeps) : Tool {
    override val definition = ToolDefinition(
        name = "preset_list",
        description = "列出全部预设（id / 名称 / 是否内置 / 条目数）。内置预设可改内容、不可删除。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {})
        },
        source = ToolSource.LOCAL,
        group = APP_CONFIG_TOOL_ID,
        access = com.mine.mio.core.model.ToolAccess.READ,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val all = deps.presets.presets.first()
        if (all.isEmpty()) return ToolResultContent("当前没有预设（内置预设应由启动播种补齐）。")
        val lines = all.map { p ->
            "· ${p.id}｜${p.name}｜${p.entries.size} 条" + if (p.id in BUILTIN_PRESET_IDS) "｜内置(不可删)" else ""
        }
        return ToolResultContent("预设 ${all.size} 个：\n${lines.joinToString("\n")}")
    }
}

class PresetGetTool(private val deps: AppConfigDeps) : Tool {
    override val definition = ToolDefinition(
        name = "preset_get",
        description = "读取预设名称、合并相邻 system 消息开关与条目索引。" +
            "默认不含条目正文；entry_identifier 指定要读取正文的条目。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put("preset_id", buildJsonObject { put("type", "string"); put("description", "预设 id") })
                    put("entry_identifier", buildJsonObject { put("type", "string"); put("description", "要读正文的条目 identifier") })
                },
            )
            put("required", buildJsonArray { add("preset_id") })
        },
        source = ToolSource.LOCAL,
        group = APP_CONFIG_TOOL_ID,
        access = com.mine.mio.core.model.ToolAccess.READ,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val id = arguments.strOrNull("preset_id")
            ?: return ToolResultContent("❌ 缺少 preset_id。", isError = true)
        val preset = deps.presets.getById(id)
            ?: return ToolResultContent("❌ 预设不存在（$id）。", isError = true)
        return ToolResultContent(renderPreset(preset, arguments.strOrNull("entry_identifier")))
    }
}

class PresetCreateTool(private val deps: AppConfigDeps) : Tool {
    override val definition = ToolDefinition(
        name = "preset_create",
        description = "按默认结构创建预设；copy_from 指定现有预设时，复制其条目和内置正则。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put("name", buildJsonObject { put("type", "string"); put("description", "预设名") })
                    put("copy_from", buildJsonObject { put("type", "string"); put("description", "要复制的预设 id；省略时使用默认结构") })
                },
            )
            put("required", buildJsonArray { add("name") })
        },
        source = ToolSource.LOCAL,
        group = APP_CONFIG_TOOL_ID,
        access = com.mine.mio.core.model.ToolAccess.CHANGE,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val name = arguments.strOrNull("name") ?: return ToolResultContent("❌ 缺少 name。", isError = true)
        val copyFrom = arguments.strOrNull("copy_from")
        val newId = UUID.randomUUID().toString()
        val created = if (copyFrom != null) {
            val src = deps.presets.getById(copyFrom)
                ?: return ToolResultContent("❌ 源预设不存在（$copyFrom）。", isError = true)
            src.copy(id = newId, name = name)
        } else {
            DefaultPresetFactory.create().copy(id = newId, name = name)
        }
        return runSuspendCatching {
            deps.presets.upsert(created)
            // 复制内置正则（UI「复制预设」同口径）
            if (copyFrom != null) {
                deps.regexes.getByPreset(copyFrom).forEach { script ->
                    deps.regexes.upsert(script.copy(id = UUID.randomUUID().toString(), presetId = newId))
                }
            }
        }.fold(
            onSuccess = { ToolResultContent("✅ 已创建预设 $newId（$name，${created.entries.size} 条）。") },
            onFailure = { ToolResultContent("❌ 创建失败：${it.message}", isError = true) },
        )
    }
}

class PresetUpdateTool(private val deps: AppConfigDeps) : Tool {
    override val definition = ToolDefinition(
        name = "preset_update",
        description = "修改预设名称与合并相邻 system 消息开关。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put("preset_id", buildJsonObject { put("type", "string"); put("description", "预设 id") })
                    put("name", buildJsonObject { put("type", "string"); put("description", "新名称") })
                    put("squash_system_messages", buildJsonObject { put("type", "boolean") })
                },
            )
            put("required", buildJsonArray { add("preset_id") })
        },
        source = ToolSource.LOCAL,
        group = APP_CONFIG_TOOL_ID,
        access = com.mine.mio.core.model.ToolAccess.CHANGE,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val id = arguments.strOrNull("preset_id") ?: return ToolResultContent("❌ 缺少 preset_id。", isError = true)
        val preset = deps.presets.getById(id) ?: return ToolResultContent("❌ 预设不存在（$id）。", isError = true)
        val name = arguments.strOrNull("name")
        val squash = (arguments["squash_system_messages"] as? JsonPrimitive)?.booleanOrNull
        if (name == null && squash == null) return ToolResultContent("❌ 没有可应用的字段。", isError = true)
        val next = preset.copy(name = name ?: preset.name, squashSystemMessages = squash ?: preset.squashSystemMessages)
        val touched = listOfNotNull("name".takeIf { name != null }, "squash_system_messages".takeIf { squash != null }).joinToString()
        return runSuspendCatching { deps.presets.upsert(next) }.fold(
            onSuccess = { ToolResultContent("✅ 已写入预设 ${next.id}（${next.name}）：$touched。下一个请求起生效。") },
            onFailure = { ToolResultContent("❌ 写入失败：${it.message}", isError = true) },
        )
    }
}

class PresetDeleteTool(private val deps: AppConfigDeps) : Tool {
    override val definition = ToolDefinition(
        name = "preset_delete",
        description = "删除预设（内置预设不可删，会被后端拒绝并回可读原因）。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject { put("preset_id", buildJsonObject { put("type", "string"); put("description", "预设 id") }) },
            )
            put("required", buildJsonArray { add("preset_id") })
        },
        source = ToolSource.LOCAL,
        group = APP_CONFIG_TOOL_ID,
        access = com.mine.mio.core.model.ToolAccess.CHANGE,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val id = arguments.strOrNull("preset_id") ?: return ToolResultContent("❌ 缺少 preset_id。", isError = true)
        return runSuspendCatching { deps.presets.delete(id) }.fold(
            onSuccess = { ToolResultContent("✅ 已删除预设 $id（其内置正则随删；绑定它的助手会回落到内置默认）。") },
            onFailure = { ToolResultContent("❌ 无法删除：${it.message}", isError = true) },
        )
    }
}

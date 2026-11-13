package com.mine.minechat.core.tools.local.appconfig

import com.mine.minechat.core.domain.prompt.preset.DefaultPresetFactory
import com.mine.minechat.core.domain.tool.APP_CONFIG_TOOL_ID
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.domain.tool.ToolCallContext
import com.mine.minechat.core.model.BUILTIN_PRESET_IDS
import com.mine.minechat.core.model.PresetEntry
import com.mine.minechat.core.model.PresetModelParams
import com.mine.minechat.core.model.TavernPreset
import com.mine.minechat.core.model.ToolDefinition
import com.mine.minechat.core.model.ToolResultContent
import com.mine.minechat.core.model.ToolSource
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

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
        description = "读预设结构：头（名称/采样参数）+ 条目索引（下标/identifier/名称/角色/启停/marker/挂载）。" +
            "默认不含条目正文（可能很长）；要某条正文给 entry_identifier。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put("preset_id", buildJsonObject { put("type", "string"); put("description", "预设 id（preset_list 返回）") })
                    put("entry_identifier", buildJsonObject { put("type", "string"); put("description", "要读正文的条目 identifier") })
                },
            )
            put("required", buildJsonArray { add("preset_id") })
        },
        source = ToolSource.LOCAL,
        group = APP_CONFIG_TOOL_ID,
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
        description = "新建预设：template=default 用出厂 12 条目结构；copy_from 给现有预设 id 则整组复制（含其内置正则）。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put("name", buildJsonObject { put("type", "string"); put("description", "预设名") })
                    put("template", buildJsonObject { put("type", "string"); put("description", "default（缺省）") })
                    put("copy_from", buildJsonObject { put("type", "string"); put("description", "要复制的预设 id（给了就忽略 template）") })
                },
            )
            put("required", buildJsonArray { add("name") })
        },
        source = ToolSource.LOCAL,
        group = APP_CONFIG_TOOL_ID,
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
        return runCatching {
            deps.presets.upsert(created)
            // 复制内置正则（UI「复制预设」同口径）
            if (copyFrom != null) {
                deps.regexes.getByPreset(copyFrom).forEach { script ->
                    deps.regexes.upsert(script.copy(id = UUID.randomUUID().toString(), presetId = newId))
                }
            }
        }.fold(
            onSuccess = { ToolResultContent("✅ 已创建预设 $newId（$name，${created.entries.size} 条）。下一个请求起可绑定生效。") },
            onFailure = { ToolResultContent("❌ 创建失败：${it.message}", isError = true) },
        )
    }
}

class PresetUpdateTool(private val deps: AppConfigDeps) : Tool {
    override val definition = ToolDefinition(
        name = "preset_update",
        description = "改预设头：name / 采样参数（PresetModelParams 11 键全表：temperature、top_p、top_k、top_a、" +
            "min_p、repetition_penalty、frequency_penalty、presence_penalty、openai_max_tokens、stream、squash_system_messages）。" +
            "内置预设同样可改（与 UI 一致；但启动自愈可能纠正 genUi 条目与名称）。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put("preset_id", buildJsonObject { put("type", "string"); put("description", "预设 id") })
                    put("name", buildJsonObject { put("type", "string"); put("description", "新名称") })
                    put("temperature", buildJsonObject { put("type", "number"); put("description", "0..2") })
                    put("top_p", buildJsonObject { put("type", "number"); put("description", "0..1") })
                    put("top_k", buildJsonObject { put("type", "integer"); put("description", "采样 top_k") })
                    put("top_a", buildJsonObject { put("type", "number"); put("description", "采样 top_a") })
                    put("min_p", buildJsonObject { put("type", "number"); put("description", "采样 min_p") })
                    put("repetition_penalty", buildJsonObject { put("type", "number"); put("description", "重复惩罚") })
                    put("frequency_penalty", buildJsonObject { put("type", "number"); put("description", "频率惩罚") })
                    put("presence_penalty", buildJsonObject { put("type", "number"); put("description", "存在惩罚") })
                    put("openai_max_tokens", buildJsonObject { put("type", "integer"); put("description", "回复 token 上限") })
                    put("stream", buildJsonObject { put("type", "boolean"); put("description", "是否流式") })
                    put("squash_system_messages", buildJsonObject { put("type", "boolean"); put("description", "是否合并 system 消息") })
                },
            )
            put("required", buildJsonArray { add("preset_id") })
        },
        source = ToolSource.LOCAL,
        group = APP_CONFIG_TOOL_ID,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val id = arguments.strOrNull("preset_id") ?: return ToolResultContent("❌ 缺少 preset_id。", isError = true)
        val preset = deps.presets.getById(id) ?: return ToolResultContent("❌ 预设不存在（$id）。", isError = true)
        val name = arguments.strOrNull("name")
        val p = preset.modelParams
        val params = p.copy(
            temperature = arguments.doubleOrNull("temperature") ?: p.temperature,
            topP = arguments.doubleOrNull("top_p") ?: p.topP,
            topK = arguments.intOrNull("top_k") ?: p.topK,
            topA = arguments.doubleOrNull("top_a") ?: p.topA,
            minP = arguments.doubleOrNull("min_p") ?: p.minP,
            repetitionPenalty = arguments.doubleOrNull("repetition_penalty") ?: p.repetitionPenalty,
            frequencyPenalty = arguments.doubleOrNull("frequency_penalty") ?: p.frequencyPenalty,
            presencePenalty = arguments.doubleOrNull("presence_penalty") ?: p.presencePenalty,
            maxTokens = arguments.intOrNull("openai_max_tokens") ?: p.maxTokens,
            stream = arguments.boolOrNull("stream") ?: p.stream,
            squashSystemMessages = arguments.boolOrNull("squash_system_messages") ?: p.squashSystemMessages,
        )
        if (name == null && params == p) return ToolResultContent("❌ 没有可应用的字段。", isError = true)
        val next = preset.copy(name = name?.trim() ?: preset.name, modelParams = params)
        val touched = buildList {
            if (name != null) add("name")
            if (params != p) add("采样参数")
        }.joinToString(", ")
        return runCatching { deps.presets.upsert(next) }.fold(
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
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val id = arguments.strOrNull("preset_id") ?: return ToolResultContent("❌ 缺少 preset_id。", isError = true)
        return runCatching { deps.presets.delete(id) }.fold(
            onSuccess = { ToolResultContent("✅ 已删除预设 $id（其内置正则随删；绑定它的助手会回落到内置默认）。") },
            onFailure = { ToolResultContent("❌ 无法删除：${it.message}", isError = true) },
        )
    }
}

package com.mine.mio.core.tools.local.appconfig

import com.mine.mio.core.domain.coroutines.runSuspendCatching
import com.mine.mio.core.domain.repository.ProviderRepository
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.Modality
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.ModelType
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.ProviderKind
import com.mine.mio.core.model.ProviderType
import com.mine.mio.core.model.ThinkingConfig
import com.mine.mio.core.model.ThinkingLevel
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.defaultThinking
import com.mine.mio.core.model.validateOptionalHttpUrl
import com.mine.mio.core.model.validateStrictDialectPatchJson
import com.mine.mio.core.model.validateStrictModelCapabilityDialect
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

private val PROVIDER_META_KEYS = setOf("domain", "id", "parent_id", "fields")

/** 模型提供商域（api_key 只写不读，查询恒脱敏，patch 省略保留原密钥）。 */
internal class ProviderDomainHandler(private val providers: ProviderRepository) : ConfigDomainHandler {
    override val domain = "provider"
    override val label = "模型提供商"
    override val summary = "管理通用模型提供商（名称、API 格式、地址、路径、启停、思考回传与 API Key）。"
    override val supportedOps = setOf(ConfigOp.GET, ConfigOp.CREATE, ConfigOp.PATCH, ConfigOp.DELETE)
    override val fields = listOf(
        FieldSpec("name", "string", "提供商名称", requiredOnCreate = true),
        FieldSpec("type", "string", "API 协议格式（创建定型后不可改）", requiredOnCreate = true, writableOnPatch = false, enumValues = ProviderType.entries.map { it.name }),
        FieldSpec("base_url", "string", "API 基础地址（空串使用协议默认）"),
        FieldSpec("path", "string", "端点路径（空串使用协议默认）"),
        FieldSpec("api_key", "string", "API Key（patch 省略时保留原密钥，空串清空）", secret = true),
        FieldSpec("enabled", "boolean", "是否启用（默认 true）"),
        FieldSpec("thinking_passback", "boolean", "历史轮思考内容是否随请求回传（默认 true）"),
        FieldSpec("protocol_config", "string", "协议方言覆写 JSON（空串使用协议默认）"),
    )
    override val notes = listOf("api_key 仅支持写入，查询永远只返回脱敏态（已配置/未配置）。")

    override suspend fun get(args: JsonObject, call: ToolCallContext): ToolResultContent {
        val id = args.strOrNull("id")
        if (id != null) {
            val p = providers.getById(id) ?: return errResult("提供商不存在（$id）。")
            return okResult(renderDetail(p))
        }
        val all = providers.providers.first()
        if (all.isEmpty()) return okResult("当前没有配置任何模型提供商。")
        return okResult(
            "模型提供商 ${all.size} 个：\n" + all.joinToString("\n") { p ->
                "· ${p.id}｜${p.name}｜type=${p.type}｜${if (p.enabled) "启用" else "停用"}" +
                    "｜base=${p.baseUrl.ifBlank { p.type.defaultBaseUrl }}｜api_key=${SecretMask.maskValue(p.apiKey)}"
            },
        )
    }

    override suspend fun create(args: JsonObject, call: ToolCallContext): ToolResultContent {
        val payload = args.fieldsPayload(PROVIDER_META_KEYS)
        validatePayloadKeys(payload, forCreate = true)?.let { return it }
        val name = payload.strOrNull("name") ?: return errResult("缺少 name（提供商名称必填）。")
        val rawType = payload.strOrNull("type") ?: return errResult("缺少 type（${ProviderType.entries.joinToString("|")}）。")
        val type = ProviderType.entries.firstOrNull { it.name.equals(rawType, ignoreCase = true) }
            ?: return errResult("type 非法：$rawType（合法值：${ProviderType.entries.joinToString("|")}）。")
        val baseUrl = payload.rawStrOrNull("base_url")?.trim().orEmpty()
        validateOptionalHttpUrl(baseUrl, "Base URL")?.let { return errResult(it) }
        val protocolConfig = payload.rawStrOrNull("protocol_config")?.trim().orEmpty()
        validateStrictDialectPatchJson(protocolConfig).exceptionOrNull()?.let { err ->
            return errResult(err.message ?: "protocol_config 非法。")
        }
        val created = Provider(
            id = UUID.randomUUID().toString(),
            name = name,
            type = type,
            baseUrl = baseUrl,
            apiKey = payload.rawStrOrNull("api_key")?.trim().orEmpty(),
            path = payload.rawStrOrNull("path")?.trim().orEmpty(),
            enabled = payload.boolOrNull("enabled") ?: true,
            kind = ProviderKind.MODEL,
            thinkingPassback = payload.boolOrNull("thinking_passback") ?: true,
            protocolConfig = protocolConfig,
        )
        return runSuspendCatching { providers.upsert(created) }.fold(
            onSuccess = { okResult("✅ 已创建提供商 ${created.id}（${created.name}，type=${created.type}）。") },
            onFailure = { errResult("创建失败：${it.message}") },
        )
    }

    override suspend fun patch(args: JsonObject, call: ToolCallContext): ToolResultContent {
        val id = args.strOrNull("id") ?: return errResult("缺少提供商 id。")
        val old = providers.getById(id) ?: return errResult("提供商不存在（$id）。")
        val payload = args.fieldsPayload(PROVIDER_META_KEYS)
        if ("type" in payload) return errResult("提供商协议格式 type 创建后不可修改，请删除重建。")
        validatePayloadKeys(payload, forCreate = false)?.let { return it }
        val writableKeys = allowedFieldNames(forCreate = false)
        val touched = mutableListOf<String>()
        var next = old
        payload.strOrNull("name")?.let { next = next.copy(name = it); touched += "name" }
        payload.rawStrOrNull("base_url")?.let { rawUrl ->
            val trimmed = rawUrl.trim()
            validateOptionalHttpUrl(trimmed, "Base URL")?.let { return errResult(it) }
            next = next.copy(baseUrl = trimmed); touched += "base_url"
        }
        payload.rawStrOrNull("path")?.let { next = next.copy(path = it.trim()); touched += "path" }
        payload.rawStrOrNull("api_key")?.let { next = next.copy(apiKey = it.trim()); touched += "api_key" }
        payload.boolOrNull("enabled")?.let { next = next.copy(enabled = it); touched += "enabled" }
        payload.boolOrNull("thinking_passback")?.let { next = next.copy(thinkingPassback = it); touched += "thinking_passback" }
        payload.rawStrOrNull("protocol_config")?.let { rawCfg ->
            val trimmed = rawCfg.trim()
            val dialectErr = validateStrictDialectPatchJson(trimmed).exceptionOrNull()
            if (dialectErr != null) return errResult(dialectErr.message ?: "protocol_config 非法。")
            next = next.copy(protocolConfig = trimmed); touched += "protocol_config"
        }
        if (touched.isEmpty()) {
            return errResult("没有可应用的字段。合法字段：${writableKeys.joinToString(", ")}")
        }
        return runSuspendCatching { providers.upsert(next) }.fold(
            onSuccess = {
                okResult("✅ 已更新提供商 ${next.id}（${next.name}）：${touched.joinToString(", ")}。")
            },
            onFailure = { errResult("写入失败：${it.message}") },
        )
    }

    override suspend fun delete(args: JsonObject, call: ToolCallContext): ToolResultContent {
        val id = args.strOrNull("id") ?: return errResult("缺少提供商 id。")
        if (providers.getById(id) == null) return errResult("提供商不存在（$id）。")
        return runSuspendCatching { providers.delete(id) }.fold(
            onSuccess = { okResult("✅ 已删除提供商 $id（其下模型已一并移除）。") },
            onFailure = { errResult("删除失败：${it.message}") },
        )
    }

    private fun renderDetail(p: Provider): String = buildString {
        appendLine("提供商 ${p.id}｜${p.name}")
        appendLine("· type: ${p.type} · kind: ${p.kind} · enabled: ${p.enabled}")
        appendLine("· base_url: ${p.baseUrl.ifBlank { "（默认 ${p.type.defaultBaseUrl}）" }}")
        appendLine("· path: ${p.path.ifBlank { "（默认 ${p.type.defaultPath}）" }}")
        appendLine("· api_key: ${SecretMask.maskValue(p.apiKey)}")
        appendLine("· thinking_passback: ${p.thinkingPassback}")
        appendLine("· protocol_config: ${p.protocolConfig.ifBlank { "（协议默认）" }}")
    }
}

/** 模型域：列表 / 详情 / 新建 / 修改参数（采样、最大输出、思考档位、模态、能力 JSON）/ 删除。 */
internal class ModelDomainHandler(private val deps: AppConfigDeps) : ConfigDomainHandler {
    override val domain = "model"
    override val label = "模型配置"
    override val summary = "管理模型配置与生成参数（温度、Top-P、最大输出、上下文窗口、思考档位、模态与原生能力）。"
    override val supportedOps = setOf(ConfigOp.GET, ConfigOp.CREATE, ConfigOp.PATCH, ConfigOp.DELETE)
    override val fields = listOf(
        FieldSpec("provider_id", "string", "所属提供商 id", requiredOnCreate = true, refDomain = "provider"),
        FieldSpec("wire_id", "string", "请求发送给远端的模型标识", requiredOnCreate = true),
        FieldSpec("name", "string", "展示名称（留空回落 wire_id）"),
        FieldSpec("type", "string", "模型能力类型（默认 CHAT）", enumValues = ModelType.entries.map { it.name }),
        FieldSpec("input_modalities", "string[]", "输入模态集合", enumValues = Modality.entries.map { it.name }),
        FieldSpec("output_modalities", "string[]", "输出模态集合", enumValues = Modality.entries.map { it.name }),
        FieldSpec("context_tokens", "integer", "上下文窗口 token 数（0 = 使用默认 128000）"),
        FieldSpec("temperature", "number|null", "采样温度 0..2（null 恢复协议默认）"),
        FieldSpec("top_p", "number|null", "采样 Top-P 0..1（null 恢复协议默认）"),
        FieldSpec("max_output_tokens", "integer|null", "最大输出 token（null 恢复协议默认）"),
        FieldSpec("thinking", "object|null", "完整思考配置 {template, levels:[{label,value}], selected_index}；null 清除恢复协议默认", modelProperty = "thinking"),
        FieldSpec("thinking_selected_index", "integer", "快捷切换当前思考档位下标（按当前思考配置或协议默认档位表生效）", modelProperty = "thinking"),
        FieldSpec("capability_config", "string", "能力私有参数 JSON（如原生联网开关；禁止放密钥）"),
    )
    override val notes = listOf(
        "修改温度、Top-P、最大输出、思考档位对所有使用该模型的会话即时生效。",
        "config_get 传 parent_id 可仅列出某个提供商下的模型。",
    )

    private val allowedKeys = fields.map { it.name }.toSet()

    override suspend fun get(args: JsonObject, call: ToolCallContext): ToolResultContent {
        val id = args.strOrNull("id")
        if (id != null) {
            val m = deps.models.getById(id) ?: return errResult("模型不存在（$id）。")
            return okResult(renderDetail(m))
        }
        val providerId = args.strOrNull("parent_id")
        val list = if (providerId != null) deps.models.getByProvider(providerId) else deps.models.models.first()
        if (list.isEmpty()) return okResult("当前没有符合条件的模型。")
        val limit = com.mine.mio.core.tools.ToolArgGuards.optPositiveInt(args, "limit", 60, 200)
        val shown = list.take(limit)
        val lines = shown.map { m ->
            "· ${m.id}｜${m.displayName}（wire=${m.wireId}）｜type=${m.type}｜provider=${m.providerId}" +
                "｜ctx=${if (m.contextTokens > 0) m.contextTokens else "默认"}" +
                "｜think=${m.thinking?.selectedLabel()?.ifBlank { "默认" } ?: "协议默认"}"
        }
        val more = if (list.size > shown.size) "\n（共 ${list.size} 个，仅列前 ${shown.size} 个）" else ""
        return okResult("模型 ${list.size} 个：\n${lines.joinToString("\n")}$more")
    }

    override suspend fun create(args: JsonObject, call: ToolCallContext): ToolResultContent {
        val payload = args.fieldsPayload(PROVIDER_META_KEYS)
        validatePayloadKeys(payload, forCreate = true)?.let { return it }
        val providerId = payload.strOrNull("provider_id") ?: args.strOrNull("parent_id")
            ?: return errResult("缺少 provider_id（所属提供商 id 必填）。")
        val wireId = payload.strOrNull("wire_id") ?: return errResult("缺少 wire_id（远端模型名必填）。")
        val provider = deps.providers?.getById(providerId)
        if (deps.providers != null && provider == null) return errResult("提供商不存在（$providerId）。")
        val type = parseModelType(payload.strOrNull("type")) ?: ModelType.CHAT
        if (provider != null && !provider.kind.allows(type)) {
            return errResult("提供商 ${provider.name}（${provider.kind}）不允许挂载 $type 类型模型。")
        }
        val base = ModelInfo(
            id = UUID.randomUUID().toString(),
            wireId = wireId,
            name = payload.strOrNull("name") ?: wireId,
            providerId = providerId,
            providerName = provider?.name.orEmpty(),
            type = type,
        )
        val (applied, _, err) = applyModelPatch(base, payload, provider?.type)
        if (err != null) return errResult(err)
        return runSuspendCatching { deps.models.upsert(applied) }.fold(
            onSuccess = { okResult("✅ 已创建模型 ${applied.id}（${applied.displayName}，wire=${applied.wireId}）。") },
            onFailure = { errResult("创建失败：${it.message}") },
        )
    }

    override suspend fun patch(args: JsonObject, call: ToolCallContext): ToolResultContent {
        val id = args.strOrNull("id") ?: return errResult("缺少模型 id。")
        val old = deps.models.getById(id) ?: return errResult("模型不存在（$id）。")
        val payload = args.fieldsPayload(PROVIDER_META_KEYS)
        validatePayloadKeys(payload, forCreate = false)?.let { return it }
        val providerType = deps.providers?.getById(old.providerId)?.type
        val (next, changed, err) = applyModelPatch(old, payload, providerType)
        if (err != null) return errResult(err)
        if (changed.isEmpty()) {
            return errResult("没有可应用的字段。合法字段：${allowedKeys.joinToString(", ")}")
        }
        if ("provider_id" in changed && deps.providers != null && deps.providers.getById(next.providerId) == null) {
            return errResult("提供商不存在（${next.providerId}）。")
        }
        return runSuspendCatching { deps.models.upsert(next) }.fold(
            onSuccess = {
                okResult("✅ 已更新模型 ${next.id}（${next.displayName}）：${changed.joinToString(", ")}。下次请求即时生效。")
            },
            onFailure = { errResult("写入失败：${it.message}") },
        )
    }

    override suspend fun delete(args: JsonObject, call: ToolCallContext): ToolResultContent {
        val id = args.strOrNull("id") ?: return errResult("缺少模型 id。")
        if (deps.models.getById(id) == null) return errResult("模型不存在（$id）。")
        return runSuspendCatching { deps.models.delete(id) }.fold(
            onSuccess = { okResult("✅ 已删除模型 $id。") },
            onFailure = { errResult("删除失败：${it.message}") },
        )
    }

    private fun applyModelPatch(
        base: ModelInfo,
        payload: JsonObject,
        providerType: ProviderType?,
    ): Triple<ModelInfo, List<String>, String?> {
        var next = base
        val changed = mutableListOf<String>()
        payload.strOrNull("provider_id")?.let { next = next.copy(providerId = it); changed += "provider_id" }
        payload.strOrNull("wire_id")?.let { next = next.copy(wireId = it); changed += "wire_id" }
        payload.rawStrOrNull("name")?.let { next = next.copy(name = it.trim()); changed += "name" }
        payload.strOrNull("type")?.let { raw ->
            val t = parseModelType(raw) ?: return Triple(base, emptyList(), "type 非法：$raw（${ModelType.entries.joinToString("|")}）。")
            next = next.copy(type = t); changed += "type"
        }
        payload.listOrNull("input_modalities")?.let { rawList ->
            val mods = parseModalities(rawList) ?: return Triple(base, emptyList(), "input_modalities 含非法值（TEXT|IMAGE|AUDIO）。")
            next = next.copy(inputModalities = mods); changed += "input_modalities"
        }
        payload.listOrNull("output_modalities")?.let { rawList ->
            val mods = parseModalities(rawList) ?: return Triple(base, emptyList(), "output_modalities 含非法值（TEXT|IMAGE|AUDIO）。")
            next = next.copy(outputModalities = mods); changed += "output_modalities"
        }
        payload.intOrNull("context_tokens")?.let {
            next = next.copy(contextTokens = it.coerceAtLeast(0)); changed += "context_tokens"
        }
        when {
            payload.isExplicitNull("temperature") -> { next = next.copy(temperature = null); changed += "temperature" }
            payload.floatOrNull("temperature") != null -> {
                next = next.copy(temperature = payload.floatOrNull("temperature")!!.coerceIn(0f, 2f)); changed += "temperature"
            }
        }
        when {
            payload.isExplicitNull("top_p") -> { next = next.copy(topP = null); changed += "top_p" }
            payload.floatOrNull("top_p") != null -> {
                next = next.copy(topP = payload.floatOrNull("top_p")!!.coerceIn(0f, 1f)); changed += "top_p"
            }
        }
        when {
            payload.isExplicitNull("max_output_tokens") -> { next = next.copy(maxOutputTokens = null); changed += "max_output_tokens" }
            payload.intOrNull("max_output_tokens") != null -> {
                next = next.copy(maxOutputTokens = payload.intOrNull("max_output_tokens")!!.coerceAtLeast(1)); changed += "max_output_tokens"
            }
        }
        if ("thinking" in payload) {
            if (payload.isExplicitNull("thinking")) {
                next = next.copy(thinking = null); changed += "thinking"
            } else {
                val obj = payload.objOrNull("thinking") ?: return Triple(base, emptyList(), "thinking 必须为对象或 null。")
                val parsed = parseThinkingConfig(obj, next.thinking ?: providerType?.defaultThinking() ?: ThinkingConfig())
                    ?: return Triple(base, emptyList(), "thinking 字段格式错误。")
                next = next.copy(thinking = parsed); changed += "thinking"
            }
        }
        payload.intOrNull("thinking_selected_index")?.let { idx ->
            val baseThinking = next.thinking ?: providerType?.defaultThinking() ?: ThinkingConfig()
            if (idx !in baseThinking.levels.indices) {
                return Triple(base, emptyList(), "thinking_selected_index 越界（0..${baseThinking.levels.lastIndex}）。")
            }
            next = next.copy(thinking = baseThinking.copy(selectedIndex = idx)); changed += "thinking_selected_index"
        }
        payload.rawStrOrNull("capability_config")?.let { raw ->
            val trimmed = raw.trim()
            if (trimmed.isNotEmpty()) {
                val dialectErr = validateStrictModelCapabilityDialect(trimmed).exceptionOrNull()
                if (dialectErr != null) {
                    return Triple(base, emptyList(), dialectErr.message ?: "capability_config 必须为空串或合法 JSON 对象。")
                }
            }
            next = next.copy(capabilityConfig = trimmed); changed += "capability_config"
        }
        return Triple(next, changed, null)
    }

    private fun parseModelType(raw: String?): ModelType? =
        raw?.let { r -> ModelType.entries.firstOrNull { it.name.equals(r, ignoreCase = true) } }

    private fun parseModalities(list: List<String>): Set<Modality>? {
        val out = linkedSetOf<Modality>()
        for (raw in list) {
            val m = Modality.entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: return null
            out += m
        }
        return out
    }

    private fun parseThinkingConfig(obj: JsonObject, fallback: ThinkingConfig): ThinkingConfig? {
        val template = obj.rawStrOrNull("template") ?: fallback.template
        val levels = obj.arrayOrNull("levels")?.map { elem ->
            val o = elem as? JsonObject ?: return null
            ThinkingLevel(
                label = (o["label"] as? JsonPrimitive)?.content.orEmpty(),
                value = (o["value"] as? JsonPrimitive)?.content.orEmpty(),
            )
        } ?: fallback.levels
        val idx = obj.intOrNull("selected_index") ?: fallback.selectedIndex
        if (levels.isNotEmpty() && idx !in levels.indices) return null
        return ThinkingConfig(template = template, levels = levels, selectedIndex = idx)
    }

    private fun renderDetail(m: ModelInfo): String = buildString {
        appendLine("模型 ${m.id}｜${m.displayName}")
        appendLine("· provider_id: ${m.providerId} · wire_id: ${m.wireId} · type: ${m.type}")
        appendLine("· input_modalities: ${m.inputModalities.joinToString(",")} · output_modalities: ${m.outputModalities.joinToString(",")}")
        appendLine("· context_tokens: ${m.contextTokens} · max_output_tokens: ${m.maxOutputTokens ?: "协议默认"}")
        appendLine("· temperature: ${m.temperature ?: "协议默认"} · top_p: ${m.topP ?: "协议默认"}")
        val th = m.thinking
        if (th == null) {
            appendLine("· thinking: （跟随协议默认）")
        } else {
            val lv = th.levels.mapIndexed { i, l -> "[$i]${l.label}(${l.value.ifBlank { "null" }})" }.joinToString(" ")
            appendLine("· thinking: selected=${th.selectedIndex}（${th.selectedLabel()}）｜levels: $lv")
        }
        appendLine("· capability_config: ${m.capabilityConfig.ifBlank { "（空）" }}")
    }
}

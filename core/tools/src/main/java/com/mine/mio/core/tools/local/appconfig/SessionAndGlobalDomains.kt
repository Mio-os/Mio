package com.mine.mio.core.tools.local.appconfig

import com.mine.mio.core.domain.coroutines.runSuspendCatching
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.ToolResultContent
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonObject

private val PATCH_META_KEYS = setOf("domain", "id", "parent_id", "fields")

/** 全局默认配置（单态：读 / 改）。 */
internal class GlobalConfigDomainHandler(private val deps: AppConfigDeps) : ConfigDomainHandler {
    override val domain = "global_config"
    override val label = "全局默认配置"
    override val summary = "读取或修改全局默认配置；未覆盖对应字段的助手实时继承，已有会话保持自身快照。"
    override val singleton = true
    override val supportedOps = setOf(ConfigOp.GET, ConfigOp.PATCH)
    override val fields = SessionConfigPatch.FIELDS

    override suspend fun get(args: JsonObject, call: ToolCallContext): ToolResultContent {
        val current = deps.config.global()
        return okResult(SessionConfigPatch.render("全局默认配置（global_config）：", current))
    }

    override suspend fun patch(args: JsonObject, call: ToolCallContext): ToolResultContent {
        val payload = args.fieldsPayload(PATCH_META_KEYS)
        val current = deps.config.global()
        val (patched, changed) = SessionConfigPatch.apply(current, payload)
        val unknown = SessionConfigPatch.unknownKeys(payload)
        if (changed.isEmpty()) {
            val hint = if (unknown.isEmpty()) "没有可应用的字段。" else "未知字段：${unknown.joinToString(", ")}。合法字段：${SessionConfigPatch.KEYS.joinToString(", ")}"
            return errResult(hint)
        }
        validateSessionConfigRefs(deps, patched, changed)?.let { return errResult(it) }
        return runSuspendCatching {
            deps.config.updateGlobal { latest -> SessionConfigPatch.apply(latest, payload).config }
        }.fold(
            onSuccess = {
                val note = if (unknown.isEmpty()) "" else "\n⚠ 以下键不认识、已忽略：${unknown.joinToString(", ")}"
                okResult(
                    "✅ 已更新全局默认配置：${changed.joinToString(", ")}" +
                        "\n· 未覆盖这些字段的助手即时继承，已有会话保持自身配置。$note",
                )
            },
            onFailure = { errResult("写入失败：${it.message}") },
        )
    }
}

/** 会话配置快照（按会话 id 读 / 改；省略 id 取调用方所在会话）。 */
internal class SessionConfigDomainHandler(private val deps: AppConfigDeps) : ConfigDomainHandler {
    override val domain = "session_config"
    override val label = "会话配置"
    override val summary = "读取或修改指定会话的配置快照（省略 id = 当前会话）；改动从该会话下一个请求起生效，不影响助手默认配置。"
    override val singleton = true
    override val supportedOps = setOf(ConfigOp.GET, ConfigOp.PATCH)
    override val fields = SessionConfigPatch.FIELDS
    override val notes = listOf("修改其他会话前可先用 config_get(domain=\"session\") 查询主会话 id。")

    override suspend fun get(args: JsonObject, call: ToolCallContext): ToolResultContent {
        val sessionId = resolveSessionId(args, call)
            ?: return errResult("缺少会话上下文（无选中会话，也未提供 id）。")
        val session = deps.sessions.getById(sessionId)
            ?: return errResult("会话不存在（$sessionId）。")
        val base = session.config ?: deps.assistants.getById(session.assistantId)?.let(SessionConfig::of)
            ?: return errResult("会话所属助手不存在（${session.assistantId}）。")
        val snapshotTag = if (session.config != null) "已冻结会话快照" else "未落快照（当前继承助手默认）"
        return okResult(
            SessionConfigPatch.render(
                "会话 ${session.id}（${session.title.ifBlank { "未命名会话" }}｜助手=${session.assistantId}｜$snapshotTag）：",
                base,
            ),
        )
    }

    override suspend fun patch(args: JsonObject, call: ToolCallContext): ToolResultContent {
        val sessionId = resolveSessionId(args, call)
            ?: return errResult("缺少会话上下文（无选中会话，也未提供 id）。")
        val session = deps.sessions.getById(sessionId)
            ?: return errResult("会话不存在（$sessionId）。")
        val base = session.config ?: deps.assistants.getById(session.assistantId)?.let(SessionConfig::of)
            ?: return errResult("会话所属助手不存在（${session.assistantId}）。")
        val payload = args.fieldsPayload(PATCH_META_KEYS + "session_id")
        val (patched, changed) = SessionConfigPatch.apply(base, payload)
        val unknown = SessionConfigPatch.unknownKeys(payload)
        if (changed.isEmpty()) {
            val hint = if (unknown.isEmpty()) "没有可应用的字段。" else "未知字段：${unknown.joinToString(", ")}。合法字段：${SessionConfigPatch.KEYS.joinToString(", ")}"
            return errResult(hint)
        }
        validateSessionConfigRefs(deps, patched, changed, session.assistantId)?.let { return errResult(it) }
        return runSuspendCatching {
            deps.sessions.updateConfig(sessionId) { current -> SessionConfigPatch.apply(current ?: base, payload).config }
        }.fold(
            onSuccess = {
                val note = if (unknown.isEmpty()) "" else "\n⚠ 以下键不认识、已忽略：${unknown.joinToString(", ")}"
                okResult(
                    "✅ 已更新会话 $sessionId 的配置：${changed.joinToString(", ")}" +
                        "\n· 该会话下一个请求起生效。$note",
                )
            },
            onFailure = { errResult("写入失败：${it.message}") },
        )
    }

    private fun resolveSessionId(args: JsonObject, call: ToolCallContext): String? =
        args.strOrNull("id") ?: args.strOrNull("session_id") ?: call.sessionId.takeIf { it.isNotBlank() }
}

/** 主会话只读索引：让配置管家会话能够定位并修改其他会话的配置。 */
internal class SessionIndexDomainHandler(private val deps: AppConfigDeps) : ConfigDomainHandler {
    override val domain = "session"
    override val label = "主会话索引"
    override val summary = "只读列出主会话的 id、标题、所属助手和模型，用于定位 session_config / automation 的目标会话。"
    override val supportedOps = setOf(ConfigOp.GET)
    override val fields = emptyList<FieldSpec>()

    override suspend fun get(args: JsonObject, call: ToolCallContext): ToolResultContent {
        val id = args.strOrNull("id")
        if (id != null) {
            val s = deps.sessions.getById(id) ?: return errResult("会话不存在（$id）。")
            return okResult(
                "会话 ${s.id}｜标题=${s.title.ifBlank { "未命名" }}｜助手=${s.assistantId}" +
                    "｜模型=${s.modelId.orEmpty().ifBlank { "随配置" }}｜置顶=${s.pinned}" +
                    if (s.id == call.sessionId) "｜当前会话" else "",
            )
        }
        val limit = args.intOrNull("limit")?.coerceIn(1, 200) ?: 30
        val all = deps.sessions.observeMainSessions().first()
        if (all.isEmpty()) return okResult("当前没有主会话。")
        val shown = all.take(limit)
        val lines = shown.map { s ->
            "· ${s.id}｜${s.title.ifBlank { "未命名" }}｜助手=${s.assistantId}" +
                "｜模型=${s.modelId.orEmpty().ifBlank { "随配置" }}" +
                if (s.id == call.sessionId) "｜当前" else ""
        }
        val more = if (all.size > shown.size) "\n（共 ${all.size} 个，仅列前 ${shown.size} 个）" else ""
        return okResult("主会话 ${all.size} 个：\n${lines.joinToString("\n")}$more")
    }
}

/** 公共软引用校验：与 UI 选择器同口径，防止写进死引用。 */
internal suspend fun validateSessionConfigRefs(
    deps: AppConfigDeps,
    cfg: SessionConfig,
    changed: List<String>,
    assistantId: String? = null,
): String? {
    if ("preset_id" in changed && cfg.presetId.isNotBlank() && deps.presets.getById(cfg.presetId) == null) {
        return "预设不存在（${cfg.presetId}）；留空 \"\" = 内置默认。"
    }
    if ("memory_extract_preset_id" in changed && cfg.memoryExtractPresetId.isNotBlank() && deps.presets.getById(cfg.memoryExtractPresetId) == null) {
        return "记忆提取预设不存在（${cfg.memoryExtractPresetId}）。"
    }
    if ("chat_model_id" in changed && cfg.chatModelId.isNotBlank() && deps.models.getById(cfg.chatModelId) == null) {
        return "chat_model_id 指向的模型不存在（${cfg.chatModelId}）。"
    }
    if ("compress_model_id" in changed && cfg.compressModelId.isNotBlank() && deps.models.getById(cfg.compressModelId) == null) {
        return "compress_model_id 指向的模型不存在（${cfg.compressModelId}）。"
    }
    if ("image_model_id" in changed && cfg.imageModelId.isNotBlank() && deps.models.getById(cfg.imageModelId) == null) {
        return "image_model_id 指向的模型不存在（${cfg.imageModelId}）。"
    }
    if ("memory_extract_model_id" in changed && cfg.memoryExtractModelId.isNotBlank() && deps.models.getById(cfg.memoryExtractModelId) == null) {
        return "memory_extract_model_id 指向的模型不存在（${cfg.memoryExtractModelId}）。"
    }
    if ("regex_group_ids" in changed) {
        val found = cfg.regexGroupIds.mapNotNull { deps.regexGroups.getById(it) }
            .filter { it.ownerAssistantId == null || it.ownerAssistantId == assistantId }
            .map { it.id }.toSet()
        val missing = cfg.regexGroupIds.filterNot { it in found }
        if (missing.isNotEmpty()) return "正则组不可用：${missing.joinToString(", ")}。"
    }
    if ("knowledge_base_id" in changed && cfg.knowledgeBaseId.isNotBlank() && deps.knowledgeBases != null) {
        if (deps.knowledgeBases.getById(cfg.knowledgeBaseId) == null) {
            return "知识库不存在（${cfg.knowledgeBaseId}）。"
        }
    }
    if ("workenv_id" in changed && cfg.workenvId.isNotBlank() && deps.workEnvs != null) {
        if (deps.workEnvs.getById(cfg.workenvId) == null) {
            return "工作环境不存在（${cfg.workenvId}）。"
        }
    }
    if ("advanced_image_profile_id" in changed && cfg.advancedImageProfileId.isNotBlank() && deps.advancedImageProfiles != null) {
        if (deps.advancedImageProfiles.access(cfg.advancedImageProfileId) == null) {
            return "高级生图配置不存在（${cfg.advancedImageProfileId}）。"
        }
    }
    if ("video_profile_id" in changed && cfg.videoProfileId.isNotBlank() && deps.videoProfiles != null) {
        if (deps.videoProfiles.access(cfg.videoProfileId) == null) {
            return "视频配置不存在（${cfg.videoProfileId}）。"
        }
    }
    return null
}

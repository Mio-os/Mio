package com.mine.mio.core.tools.local.appconfig

import com.mine.mio.core.domain.coroutines.runSuspendCatching
import com.mine.mio.core.domain.prompt.card.CharacterCardJsonParser
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.DEFAULT_ASSISTANT_ID
import com.mine.mio.core.model.ToolResultContent
import java.util.UUID
import kotlinx.serialization.json.JsonObject

private val ASSISTANT_META_KEYS = setOf("domain", "id", "parent_id", "fields", "from_copy", "from_card_json", "assistant_id")

/** 助手配置域：列表 / 详情 / 新建（含复制与角色卡 JSON 导入）/ 增量改 / 删除。 */
internal class AssistantDomainHandler(private val deps: AppConfigDeps) : ConfigDomainHandler {
    override val domain = "assistant"
    override val label = "助手"
    override val summary = "管理助手角色卡（身份、头像与角色设定），支持复制、角色卡 JSON 导入与删除。运行期配置请改 global_config 或 session_config。"
    override val supportedOps = setOf(ConfigOp.GET, ConfigOp.CREATE, ConfigOp.PATCH, ConfigOp.DELETE)
    override val fields = AssistantPatch.FIELDS
    override val notes = listOf(
        "get/patch/delete 省略 id 时操作当前会话所属助手（列全部助手请传 get 且省略 id，想看当前助手可传 id=\"current\" 或具体 id）。",
        "create 支持三种模式：普通字段新建（必填 name）、from_copy 复制已有助手、from_card_json 直接导入 ST V2/V3 角色卡 JSON。",
        "内置默认助手 a1 不可删除。",
        "角色卡字段改动从下一请求生效；模型、工具、预设、压缩等运行配置已收归全局与会话二层（请改 global_config / session_config）。",
    )

    override suspend fun get(args: JsonObject, call: ToolCallContext): ToolResultContent {
        val rawId = args.strOrNull("id") ?: args.strOrNull("assistant_id")
        if (rawId != null) {
            val targetId = if (rawId.equals("current", ignoreCase = true)) null else rawId
            val target = resolveTarget(deps, call, targetId)
                ?: return errResult("找不到助手（id 不对，或当前没有选中的助手）。")
            return okResult(renderAssistant(target))
        }
        val limit = com.mine.mio.core.tools.ToolArgGuards.optPositiveInt(args, "limit", 30, 200)
        val all = deps.assistants.assistantsNow()
        if (all.isEmpty()) return okResult("当前还没有助手。")
        val shown = all.take(limit)
        val currentId = deps.assistantIdOf(call.sessionId)
        val lines = shown.map { a ->
            "· ${a.id}｜${a.name}" +
                (if (a.id == currentId) "｜当前" else "") +
                if (a.id == DEFAULT_ASSISTANT_ID) "｜默认助手(不可删)" else ""
        }
        val more = if (all.size > shown.size) "\n（共 ${all.size} 个，仅列前 ${shown.size} 个）" else ""
        return okResult("助手 ${all.size} 个：\n${lines.joinToString("\n")}$more")
    }

    override suspend fun create(args: JsonObject, call: ToolCallContext): ToolResultContent {
        args.strOrNull("from_copy")?.let { return copyAssistant(it) }
        args.strOrNull("from_card_json")?.let { return importCard(it) }

        val payload = args.fieldsPayload(ASSISTANT_META_KEYS)
        val name = payload.strOrNull("name")
            ?: return errResult("缺少 name（助手名必填）；若需复制请传 from_copy，导卡请传 from_card_json。")
        val (created, _) = AssistantPatch.apply(
            Assistant(id = UUID.randomUUID().toString(), name = name, avatar = ""),
            payload,
        )
        return runSuspendCatching { deps.assistants.upsert(created) }.fold(
            onSuccess = { okResult("✅ 已创建助手 ${created.id}（${created.name}）。") },
            onFailure = { errResult("创建失败：${it.message}") },
        )
    }

    override suspend fun patch(args: JsonObject, call: ToolCallContext): ToolResultContent {
        val rawId = args.strOrNull("id") ?: args.strOrNull("assistant_id")
        val targetId = if (rawId?.equals("current", ignoreCase = true) == true) null else rawId
        val target = resolveTarget(deps, call, targetId)
            ?: return errResult("找不到助手（id 不对，或当前没有选中的助手）。")
        val payload = args.fieldsPayload(ASSISTANT_META_KEYS)
        val (patched, changed) = AssistantPatch.apply(target, payload)
        val unknown = AssistantPatch.unknownKeys(payload)
        if (changed.isEmpty()) {
            val hint = if (unknown.isEmpty()) "没有可应用的字段。" else "未知字段：${unknown.joinToString(", ")}。合法字段：${AssistantPatch.KEYS.joinToString(", ")}"
            return errResult(hint)
        }
        return runSuspendCatching { deps.assistants.upsert(patched) }.fold(
            onSuccess = {
                val note = if (unknown.isEmpty()) "" else "\n⚠ 以下键不认识、已忽略：${unknown.joinToString(", ")}"
                okResult(receipt(patched, changed) + note)
            },
            onFailure = { errResult("写入失败：${it.message}") },
        )
    }

    override suspend fun delete(args: JsonObject, call: ToolCallContext): ToolResultContent {
        val rawId = args.strOrNull("id") ?: args.strOrNull("assistant_id")
        val targetId = if (rawId?.equals("current", ignoreCase = true) == true) null else rawId
        val target = resolveTarget(deps, call, targetId)
            ?: return errResult("找不到助手（id 不对，或当前没有选中的助手）。")
        val sessionIds = runSuspendCatching { deps.sessions.sessionIdsOfAssistant(target.id) }.getOrDefault(emptyList())
        return runSuspendCatching { deps.deleteAssistant(target.id) }.fold(
            onSuccess = {
                okResult(
                    "✅ 已删除助手 ${target.id}（${target.name}）" +
                        impactText(sessionIds.size) +
                        "\n（若删的是当前选中助手，选中指针已回落到其他助手。）",
                )
            },
            onFailure = { errResult("无法删除：${it.message}") },
        )
    }

    private suspend fun copyAssistant(srcId: String): ToolResultContent {
        if (deps.assistants.getById(srcId) == null) return errResult("助手不存在（$srcId）。")
        return runSuspendCatching { deps.assistants.copy(srcId) }.fold(
            onSuccess = { copy ->
                if (copy == null) errResult("复制失败（源助手读取不到）。")
                else okResult("✅ 已复制为 ${copy.id}（${copy.name}）。助手私有显示正则不随副本深拷贝。")
            },
            onFailure = { errResult("复制失败：${it.message}") },
        )
    }

    private suspend fun importCard(cardJson: String): ToolResultContent {
        val parsed = runSuspendCatching {
            CharacterCardJsonParser.parse("card.json", cardJson.toByteArray())
        }.getOrElse { return errResult("角色卡解析失败：${it.message}") }
        return runSuspendCatching { deps.cardImport.import(parsed) }.fold(
            onSuccess = { newId ->
                okResult(
                    "✅ 已从角色卡导入助手 $newId" +
                        "\n· 角色：${parsed.fields.name}" +
                        "\n· 内嵌显示正则：${parsed.regexScripts.size} 条（挂载该助手时自动生效）",
                )
            },
            onFailure = { errResult("导入失败：${it.message}") },
        )
    }

    private fun receipt(a: Assistant, changed: List<String>): String =
        "✅ 已写入助手 ${a.id}（${a.name}）：${changed.joinToString(", ")}\n· 角色卡改动从下一个请求起生效。"
}

internal fun impactText(sessions: Int): String =
    "\n· 级联影响：$sessions 个会话（含消息树）+ 该助手记忆域 + 其会话下的定时任务与待办已一并清理"

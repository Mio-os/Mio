package com.mine.mio.core.tools.local.appconfig

import com.mine.mio.core.domain.coroutines.runSuspendCatching
import com.mine.mio.core.domain.repository.ToolDescriptionRepository
import com.mine.mio.core.domain.repository.ToolSettingsRepository
import com.mine.mio.core.domain.repository.UserProfileRepository
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.ToolResultContent
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonObject

private val USER_TOOL_META_KEYS = setOf("domain", "id", "parent_id", "fields")

/** 用户档案单态域（昵称 / 头像 / {{persona}} 人设）。 */
internal class UserProfileDomainHandler(private val profiles: UserProfileRepository) : ConfigDomainHandler {
    override val domain = "user_profile"
    override val label = "用户档案"
    override val summary = "读取或修改用户昵称、头像标识与 {{persona}} 人设描述。"
    override val singleton = true
    override val supportedOps = setOf(ConfigOp.GET, ConfigOp.PATCH)
    override val fields = listOf(
        FieldSpec("name", "string", "用户昵称", effect = "下一请求"),
        FieldSpec("avatar", "string", "用户头像字/路径", effect = "立即"),
        FieldSpec("persona", "string", "用户人设（{{persona}} 宏数据源）", effect = "下一请求"),
    )

    override suspend fun get(args: JsonObject, call: ToolCallContext): ToolResultContent {
        val p = profiles.userProfile.first()
        return okResult(
            buildString {
                appendLine("用户档案（user_profile）：")
                appendLine("· name: ${p.name}")
                appendLine("· avatar: ${p.avatar.ifBlank { "（空）" }}")
                appendLine("· persona: ${p.persona.ifBlank { "（空）" }}")
            },
        )
    }

    override suspend fun patch(args: JsonObject, call: ToolCallContext): ToolResultContent {
        val payload = args.fieldsPayload(USER_TOOL_META_KEYS)
        val writable = setOf("name", "avatar", "persona")
        val unknown = payload.keys.filterNot { it in writable }
        val touched = mutableListOf<String>()
        val name = payload.strOrNull("name")
        val avatar = payload.rawStrOrNull("avatar")
        val persona = payload.rawStrOrNull("persona")
        if (name == null && avatar == null && persona == null) {
            return errResult("没有可应用的字段。合法字段：${writable.joinToString(", ")}")
        }
        return runSuspendCatching {
            if (name != null) { profiles.setProfileName(name); touched += "name" }
            if (avatar != null) { profiles.setProfileAvatar(avatar); touched += "avatar" }
            if (persona != null) { profiles.setProfilePersona(persona); touched += "persona" }
        }.fold(
            onSuccess = {
                val warn = if (unknown.isEmpty()) "" else "\n⚠ 以下键不认识、已忽略：${unknown.joinToString(", ")}"
                okResult("✅ 已更新用户档案：${touched.joinToString(", ")}。$warn")
            },
            onFailure = { errResult("写入失败：${it.message}") },
        )
    }
}

/** 本地工具描述覆盖域（id = tool_name）。 */
internal class ToolDescriptionDomainHandler(
    private val descriptions: ToolDescriptionRepository,
) : ConfigDomainHandler {
    override val domain = "tool_description"
    override val label = "工具描述覆盖"
    override val summary = "查看或修改某个本地工具给模型展示的自定义描述覆盖（id 为工具名）。"
    override val supportedOps = setOf(ConfigOp.GET, ConfigOp.PATCH)
    override val fields = listOf(
        FieldSpec("description", "string", "自定义工具描述覆盖（空串将覆盖为空描述）", requiredOnCreate = true, effect = "下一请求"),
    )

    override suspend fun get(args: JsonObject, call: ToolCallContext): ToolResultContent {
        val all = descriptions.overrides.first()
        val id = args.strOrNull("id")
        if (id != null) {
            val v = all[id]
            return okResult(
                if (v == null) "工具 $id 当前未设置自定义描述覆盖（使用内置默认描述）。"
                else "工具 $id 自定义描述覆盖：\n$v",
            )
        }
        if (all.isEmpty()) return okResult("当前没有任何自定义工具描述覆盖。")
        return okResult(
            "自定义工具描述覆盖 ${all.size} 条：\n" +
                all.entries.joinToString("\n") { (k, v) -> "· $k｜${v.take(80)}" },
        )
    }

    override suspend fun patch(args: JsonObject, call: ToolCallContext): ToolResultContent {
        val toolName = args.strOrNull("id") ?: return errResult("缺少工具名 id。")
        val payload = args.fieldsPayload(USER_TOOL_META_KEYS)
        val desc = payload.rawStrOrNull("description") ?: return errResult("缺少 description 字段。")
        return runSuspendCatching { descriptions.setOverride(toolName, desc) }.fold(
            onSuccess = { okResult("✅ 已更新工具 $toolName 的自定义描述覆盖（${desc.length} 字）。下一个请求起生效。") },
            onFailure = { errResult("写入失败：${it.message}") },
        )
    }
}

/** 工具运行配置单态域（Vercel Gateway Key / Hanime Cookie / MCP 长时任务；敏感项只写不读）。 */
internal class ToolSettingsDomainHandler(
    private val settings: ToolSettingsRepository,
) : ConfigDomainHandler {
    override val domain = "tool_settings"
    override val label = "工具运行配置"
    override val summary = "读写工具级运行配置：Vercel Gateway Key（脱敏）、Hanime Cookie（脱敏）与 MCP 长时任务服务器集合。"
    override val singleton = true
    override val supportedOps = setOf(ConfigOp.GET, ConfigOp.PATCH)
    override val fields = listOf(
        FieldSpec("vercel_gateway_api_key", "string", "Vercel AI Gateway API Key（空串清除，省略保留）", secret = true),
        FieldSpec("hanime_cookie", "string", "Hanime Cookie（空串清除，省略保留）", secret = true),
        FieldSpec("mcp_long_task_server_ids", "string[]", "开启长时任务（300s 超时）的 MCP 服务器 id 列表", refDomain = "mcp_server"),
    )
    override val notes = listOf("MCP OAuth 令牌由授权流程自动维护，不开放给配置工具读写。")

    override suspend fun get(args: JsonObject, call: ToolCallContext): ToolResultContent {
        val vercel = settings.vercelGatewayApiKey.first()
        val cookie = settings.hanimeCookie.first()
        val longIds = settings.mcpLongTaskServerIds.first()
        return okResult(
            buildString {
                appendLine("工具运行配置（tool_settings）：")
                appendLine("· vercel_gateway_api_key: ${SecretMask.maskValue(vercel)}")
                appendLine("· hanime_cookie: ${SecretMask.maskValue(cookie)}")
                appendLine("· mcp_long_task_server_ids: ${longIds.ifEmpty { listOf("（无）") }.joinToString(", ")}")
            },
        )
    }

    override suspend fun patch(args: JsonObject, call: ToolCallContext): ToolResultContent {
        val payload = args.fieldsPayload(USER_TOOL_META_KEYS)
        val writable = setOf("vercel_gateway_api_key", "hanime_cookie", "mcp_long_task_server_ids")
        val unknown = payload.keys.filterNot { it in writable }
        val touched = mutableListOf<String>()
        val vercel = payload.rawStrOrNull("vercel_gateway_api_key")
        val cookie = payload.rawStrOrNull("hanime_cookie")
        val longIds = payload.listOrNull("mcp_long_task_server_ids")
        if (vercel == null && cookie == null && longIds == null) {
            return errResult("没有可应用的字段。合法字段：${writable.joinToString(", ")}")
        }
        return runSuspendCatching {
            if (vercel != null) { settings.setVercelGatewayApiKey(vercel.trim()); touched += "vercel_gateway_api_key" }
            if (cookie != null) { settings.setHanimeCookie(cookie.trim()); touched += "hanime_cookie" }
            if (longIds != null) {
                val target = longIds.map(String::trim).filter(String::isNotEmpty).toSet()
                val current = settings.mcpLongTaskServerIds.first()
                (current - target).forEach { settings.setMcpLongTask(it, false) }
                (target - current).forEach { settings.setMcpLongTask(it, true) }
                touched += "mcp_long_task_server_ids"
            }
        }.fold(
            onSuccess = {
                val warn = if (unknown.isEmpty()) "" else "\n⚠ 以下键不认识、已忽略：${unknown.joinToString(", ")}"
                okResult("✅ 已更新工具运行配置：${touched.joinToString(", ")}。$warn")
            },
            onFailure = { errResult("写入失败：${it.message}") },
        )
    }
}

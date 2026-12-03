package com.mine.mio.core.tools.local.appconfig

import com.mine.mio.core.domain.tool.ADVANCED_IMAGE_TOOL_ID
import com.mine.mio.core.domain.tool.AGENT_TOOL_ID
import com.mine.mio.core.domain.tool.APP_CONFIG_TOOL_ID
import com.mine.mio.core.domain.tool.BROWSER_TOOL_ID
import com.mine.mio.core.domain.tool.CONTEXT_VIEW_TOOL_ID
import com.mine.mio.core.domain.tool.DEVICE_TOOL_ID
import com.mine.mio.core.domain.tool.GOAL_TOOL_ID
import com.mine.mio.core.domain.tool.GOOGLE_TOOL_ID
import com.mine.mio.core.domain.tool.HANIME_TOOL_ID
import com.mine.mio.core.domain.tool.IMAGE_TOOL_ID
import com.mine.mio.core.domain.tool.INTERACTION_TOOL_ID
import com.mine.mio.core.domain.tool.JOB_TOOL_ID
import com.mine.mio.core.domain.tool.KNOWLEDGE_TOOL_ID
import com.mine.mio.core.domain.tool.MEMORY_TOOL_ID
import com.mine.mio.core.domain.tool.MOEGIRL_TOOL_ID
import com.mine.mio.core.domain.tool.READ_IMAGE_TOOL_ID
import com.mine.mio.core.domain.tool.SCHEDULE_TOOL_ID
import com.mine.mio.core.domain.tool.SEARCH_TOOL_ID
import com.mine.mio.core.domain.tool.SESSION_TOOL_ID
import com.mine.mio.core.domain.tool.SKILL_TOOL_ID
import com.mine.mio.core.domain.tool.TODO_TOOL_ID
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.domain.tool.VERCEL_GATEWAY_TOOL_ID
import com.mine.mio.core.domain.tool.VIDEO_TOOL_ID
import com.mine.mio.core.domain.tool.WEBGRAB_TOOL_ID
import com.mine.mio.core.domain.tool.WEB_SEARCH_TOOL_ID
import com.mine.mio.core.domain.tool.WORKENV_TOOL_ID
import com.mine.mio.core.model.ToolResultContent
import kotlinx.serialization.json.JsonObject

/** 本地工具组只读索引：提供所有可写入 local_tools 的合法组 id 与其内工具清单。 */
internal class ToolGroupIndexDomainHandler(private val deps: AppConfigDeps) : ConfigDomainHandler {
    override val domain = "tool_group"
    override val label = "本地工具组索引"
    override val summary = "只读列出可配置到 local_tools 的全部本地工具组 id、简介及当前已注册工具。"
    override val supportedOps = setOf(ConfigOp.GET)
    override val fields = emptyList<FieldSpec>()

    override suspend fun get(args: JsonObject, call: ToolCallContext): ToolResultContent {
        val catalogTools = runCatching { deps.toolCatalog()?.all().orEmpty() }.getOrDefault(emptyList())
        val byGroup = catalogTools.groupBy { it.definition.group }
        val target = args.strOrNull("id")
        if (target != null) {
            val desc = BUILTIN_GROUPS[target]
            val members = byGroup[target].orEmpty()
            if (desc == null && members.isEmpty()) return errResult("未找到工具组：$target。")
            return okResult(
                buildString {
                    appendLine("工具组 $target｜${desc ?: "扩展/插件工具组"}")
                    if (members.isEmpty()) appendLine("· 当前节点未注册该组工具")
                    else members.forEach { t -> appendLine("· ${t.definition.name}（${t.definition.access}）：${t.definition.description.take(80)}") }
                },
            )
        }
        val extraGroups = byGroup.keys.filter { it.isNotBlank() && it !in BUILTIN_GROUPS }
        return okResult(
            buildString {
                appendLine("本地工具组（共 ${BUILTIN_GROUPS.size + extraGroups.size} 组，可填入 local_tools）：")
                BUILTIN_GROUPS.forEach { (id, desc) ->
                    val count = byGroup[id]?.size
                    val countTag = if (count != null) "｜已注册 $count 件" else ""
                    appendLine("· $id｜$desc$countTag")
                }
                extraGroups.forEach { id ->
                    appendLine("· $id｜扩展/插件组｜已注册 ${byGroup[id]?.size ?: 0} 件")
                }
            },
        )
    }

    private companion object {
        val BUILTIN_GROUPS: Map<String, String> = linkedMapOf(
            WEB_SEARCH_TOOL_ID to "联网搜索（按已配置搜索实例注册）",
            VERCEL_GATEWAY_TOOL_ID to "Vercel AI Gateway 搜索与网页读取",
            MOEGIRL_TOOL_ID to "萌娘百科检索",
            GOOGLE_TOOL_ID to "Google 搜索/新闻/搜图/Lens",
            HANIME_TOOL_ID to "Hanime 检索",
            WEBGRAB_TOOL_ID to "网页抓取（url_content）",
            KNOWLEDGE_TOOL_ID to "知识库检索（search_knowledge）",
            WORKENV_TOOL_ID to "工作环境文件与 Shell",
            IMAGE_TOOL_ID to "简单生图（generate_image）",
            ADVANCED_IMAGE_TOOL_ID to "高级生图（独立协议/ComfyUI）",
            READ_IMAGE_TOOL_ID to "读图（read_image）",
            VIDEO_TOOL_ID to "视频生成",
            MEMORY_TOOL_ID to "长期记忆读写",
            SKILL_TOOL_ID to "技能加载（skill/skill_list）",
            AGENT_TOOL_ID to "子代理派发与控制",
            SESSION_TOOL_ID to "跨会话检索（session_search）",
            CONTEXT_VIEW_TOOL_ID to "无损上下文视图管理",
            JOB_TOOL_ID to "后台作业列表与输出",
            INTERACTION_TOOL_ID to "交互提问与成果交付",
            GOAL_TOOL_ID to "多轮目标推进",
            TODO_TOOL_ID to "任务清单读写",
            SCHEDULE_TOOL_ID to "定时唤醒任务",
            SEARCH_TOOL_ID to "工具按需搜索揭示（search_tools）",
            DEVICE_TOOL_ID to "设备自动化操控",
            BROWSER_TOOL_ID to "内置浏览器自动化",
            APP_CONFIG_TOOL_ID to "配置管理（本工具组）",
        )
    }
}

/** 按需挂载（OptIn）钩子只读索引：提供可写入 enabled_hooks 的合法键。 */
internal class HookIndexDomainHandler(private val deps: AppConfigDeps) : ConfigDomainHandler {
    override val domain = "hook"
    override val label = "按需挂载钩子索引"
    override val summary = "只读列出当前运行时已注册的 opt_in 插件钩子（可填入 enabled_hooks）。"
    override val supportedOps = setOf(ConfigOp.GET)
    override val fields = emptyList<FieldSpec>()

    override suspend fun get(args: JsonObject, call: ToolCallContext): ToolResultContent {
        val registry = deps.pipelineRegistry()
            ?: return okResult("当前运行环境未挂载钩子注册表（无可用 opt_in 钩子）。")
        val hooks = registry.registeredOptInHooks()
        if (hooks.isEmpty()) return okResult("当前没有已注册的 opt_in 钩子。")
        return okResult(
            "可用 opt_in 钩子 ${hooks.size} 个（可按精确 key 或 pluginId 填入 enabled_hooks）：\n" +
                hooks.joinToString("\n") { h ->
                    "· ${h.key}｜插件=${h.pluginId}｜阶段=${h.phases.joinToString(",")}"
                },
        )
    }
}

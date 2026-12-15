package com.mine.mio.core.runtime

import com.mine.mio.core.domain.command.SlashCommand
import com.mine.mio.core.domain.command.SlashCommandContext
import com.mine.mio.core.domain.command.SlashCommandRegistration
import com.mine.mio.core.domain.command.SlashCommandRegistry
import com.mine.mio.core.domain.command.SlashCommandResult
import com.mine.mio.core.domain.command.SlashCommandSource
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.MessageRepository
import com.mine.mio.core.domain.repository.ModelRepository
import com.mine.mio.core.domain.repository.SkillRepository
import com.mine.mio.core.domain.session.BudgetOutcome
import com.mine.mio.core.domain.session.ContextBudget
import com.mine.mio.core.domain.task.SkipReason
import com.mine.mio.core.domain.task.Trigger
import com.mine.mio.core.domain.tool.SessionPermissions
import com.mine.mio.core.model.SessionPermission
import kotlinx.coroutines.flow.first

// 内置基础斜杠命令注册器（/help、/status、/mode、/compact、/skills）：
// 全部短路直答零模型 Token 消耗，供手机端、桌面 CLI 与远端节点共用。
object BuiltinSlashCommands {

    fun registerAll(
        registry: SlashCommandRegistry,
        models: ModelRepository,
        messages: MessageRepository,
        assistants: AssistantRepository,
        permissions: SessionPermissions,
        contextBudget: ContextBudget,
        skills: SkillRepository,
        enabledPluginCount: () -> Int = { 0 },
        contextViews: com.mine.mio.core.domain.context.ContextViewStore? = null,
        workspaceTrust: com.mine.mio.core.domain.workspace.WorkspaceTrustStore? = null,
    ): List<SlashCommandRegistration> = buildList {
        add(registry.register(helpCommand(registry)))
        add(registry.register(statusCommand(registry, models, messages, permissions, enabledPluginCount)))
        add(registry.register(modeCommand(permissions)))
        add(registry.register(compactCommand(messages, assistants, contextBudget)))
        add(registry.register(skillsCommand(skills)))
        if (contextViews != null) add(registry.register(contextCommand(contextViews)))
        if (workspaceTrust != null) add(registry.register(trustCommand(workspaceTrust)))
    }

    /**
     * 面向 UI / `MioApi` 单总插座的内置斜杠命令注册：零本地 Room 与 JVM `ContextBudget` 依赖，
     * 所有读写与 `/compact` 压缩统一经 `MioApi` 路由至当前活动节点（主进程 Rust、远端节点或 JVM 核）。
     */
    fun registerForClient(
        registry: SlashCommandRegistry,
        models: ModelRepository,
        messages: MessageRepository,
        permissions: SessionPermissions,
        skills: SkillRepository,
        compressSession: suspend (String) -> BudgetOutcome?,
        enabledPluginCount: () -> Int = { 0 },
    ): List<SlashCommandRegistration> = buildList {
        add(registry.register(helpCommand(registry)))
        add(registry.register(statusCommand(registry, models, messages, permissions, enabledPluginCount)))
        add(registry.register(modeCommand(permissions)))
        add(registry.register(remoteCompactCommand(compressSession)))
        add(registry.register(skillsCommand(skills)))
    }

    private fun remoteCompactCommand(
        compressSession: suspend (String) -> BudgetOutcome?,
    ) = SlashCommand(
        name = "compact",
        description = "手动触发一次当前会话上下文压缩",
        usage = "/compact [补充要求]",
        source = SlashCommandSource.BUILTIN,
        ownerId = OWNER_ID,
        execute = { ctx ->
            when (val out = compressSession(ctx.sessionId)) {
                is BudgetOutcome.Compressed ->
                    SlashCommandResult.Reply("上下文压缩完成：已折叠 ${out.foldedCount} 条历史消息。")
                is BudgetOutcome.Skipped ->
                    SlashCommandResult.Reply("本次未触发压缩：${skipReasonText(out.reason)}。")
                is BudgetOutcome.Failed ->
                    SlashCommandResult.Reply("上下文压缩失败：${out.reason?.ifBlank { null } ?: "未知原因"}。")
                null ->
                    SlashCommandResult.Reply("当前会话无需压缩。")
            }
        },
    )

    private fun helpCommand(registry: SlashCommandRegistry) = SlashCommand(
        name = "help",
        description = "列出当前可用的全部斜杠命令（内置 / 插件 / 技能）",
        usage = "/help",
        source = SlashCommandSource.BUILTIN,
        ownerId = OWNER_ID,
        execute = {
            val all = registry.listAll()
            if (all.isEmpty()) {
                SlashCommandResult.Reply("暂无可用命令。")
            } else {
                val grouped = all.groupBy { it.source }
                val text = buildString {
                    appendLine("### 可用斜杠命令（共 ${all.size} 条）")
                    appendGroup("内置命令", grouped[SlashCommandSource.BUILTIN].orEmpty())
                    appendGroup("插件命令", grouped[SlashCommandSource.PLUGIN].orEmpty())
                    appendGroup("技能命令", grouped[SlashCommandSource.SKILL].orEmpty())
                }.trimEnd()
                SlashCommandResult.Reply(text)
            }
        },
    )

    private fun statusCommand(
        registry: SlashCommandRegistry,
        models: ModelRepository,
        messages: MessageRepository,
        permissions: SessionPermissions,
        enabledPluginCount: () -> Int,
    ) = SlashCommand(
        name = "status",
        description = "查看当前会话的模型、权限档位、消息数量与已注册命令统计",
        usage = "/status",
        source = SlashCommandSource.BUILTIN,
        ownerId = OWNER_ID,
        execute = { ctx ->
            val modelName = ctx.modelId.takeIf { it.isNotBlank() }?.let { id ->
                models.getById(id)?.let { "${it.name} (`${it.wireId}`)" } ?: "`$id`"
            } ?: "未选择"
            val permState = permissions.observe(ctx.sessionId).first()
            val msgCount = ctx.turn?.history?.invoke()?.size ?: messages.getTimeline(ctx.sessionId).messages.size
            val cmdCount = registry.listAll().size
            val assistantName = ctx.turn?.assistant?.name?.ifBlank { ctx.assistantId } ?: ctx.assistantId.ifBlank { "未知" }
            val text = buildString {
                appendLine("### 会话状态")
                appendLine("- 会话：`${ctx.sessionId}`")
                appendLine("- 助手：$assistantName")
                appendLine("- 模型：$modelName")
                appendLine("- 权限档位：`${permState.mode.name}`")
                appendLine("- 历史消息：$msgCount 条")
                appendLine("- 已启用插件：${enabledPluginCount()} 个｜可用斜杠命令：$cmdCount 条")
            }.trimEnd()
            SlashCommandResult.Reply(text)
        },
    )

    private fun modeCommand(permissions: SessionPermissions) = SlashCommand(
        name = "mode",
        description = "查看或切换当前会话权限档位（plan / guarded / full）",
        usage = "/mode [plan|guarded|full]",
        source = SlashCommandSource.BUILTIN,
        ownerId = OWNER_ID,
        execute = { ctx -> handleMode(ctx, permissions) },
    )

    private suspend fun handleMode(ctx: SlashCommandContext, permissions: SessionPermissions): SlashCommandResult {
        val arg = ctx.args.trim().lowercase()
        if (arg.isEmpty()) {
            val cur = permissions.observe(ctx.sessionId).first().mode
            return SlashCommandResult.Reply("当前会话权限档位：`${cur.name}`。\n用法：`/mode plan` | `/mode guarded` | `/mode full`")
        }
        val target = when (arg) {
            "plan" -> SessionPermission.PLAN
            "guarded" -> SessionPermission.GUARDED
            "full" -> SessionPermission.FULL
            else -> return SlashCommandResult.Reply("不支持的权限档位 `$arg`。可选值：`plan`、`guarded`、`full`。")
        }
        permissions.requestChange(ctx.sessionId, target)
        val after = permissions.observe(ctx.sessionId).first()
        return when {
            after.mode == target -> SlashCommandResult.Reply("当前会话权限档位已切换为 `${target.name}`。")
            target == SessionPermission.FULL && after.challengeId != null ->
                SlashCommandResult.Reply("已发起 `FULL` 完全授权确认请求，请在会话顶部审批条中手动确认。")
            target == SessionPermission.FULL ->
                SlashCommandResult.Reply("当前会话无前台交互宿主，无法直接提升至 `FULL` 权限档位。")
            else -> SlashCommandResult.Reply("当前会话权限档位仍为 `${after.mode.name}`（仅主会话支持切换）。")
        }
    }

    private fun compactCommand(
        messages: MessageRepository,
        assistants: AssistantRepository,
        contextBudget: ContextBudget,
    ) = SlashCommand(
        name = "compact",
        description = "手动触发一次当前会话上下文压缩",
        usage = "/compact [补充要求]",
        source = SlashCommandSource.BUILTIN,
        ownerId = OWNER_ID,
        execute = { ctx ->
            val assistant = ctx.turn?.assistant
                ?: ctx.assistantId.takeIf { it.isNotBlank() }?.let { assistants.getById(it) }
                ?: return@SlashCommand SlashCommandResult.Reply("未找到当前会话绑定的助手，无法执行压缩。")
            val chain = messages.getTimeline(ctx.sessionId).messages
            when (val out = contextBudget.fold(assistant, ctx.sessionId, chain, Trigger.Manual, ctx.args)) {
                is BudgetOutcome.Compressed ->
                    SlashCommandResult.Reply("上下文压缩完成：已折叠 ${out.foldedCount} 条历史消息。")
                is BudgetOutcome.Skipped ->
                    SlashCommandResult.Reply("本次未触发压缩：${skipReasonText(out.reason)}。")
                is BudgetOutcome.Failed ->
                    SlashCommandResult.Reply("上下文压缩失败：${out.reason?.ifBlank { null } ?: "未知原因"}。")
            }
        },
    )

    private fun skillsCommand(skills: SkillRepository) = SlashCommand(
        name = "skills",
        description = "列出当前可用的全局与随包技能",
        usage = "/skills",
        source = SlashCommandSource.BUILTIN,
        ownerId = OWNER_ID,
        execute = {
            val userSkills = skills.list().summaries
            val bundled = skills.listBundled()
            if (userSkills.isEmpty() && bundled.isEmpty()) {
                SlashCommandResult.Reply("暂无可用技能。")
            } else {
                val text = buildString {
                    appendLine("### 可用技能（输入 `/<技能名> [说明]` 直接调用）")
                    userSkills.forEach { s ->
                        val desc = s.description.ifBlank { "无描述" }
                        appendLine("- `/${s.name.lowercase()}` — $desc")
                    }
                    bundled.forEach { b ->
                        val desc = b.description.ifBlank { "无描述" }
                        appendLine("- `/${b.name.lowercase()}`（${b.sourceLabel}）— $desc")
                    }
                }.trimEnd()
                SlashCommandResult.Reply(text)
            }
        },
    )

    private fun contextCommand(views: com.mine.mio.core.domain.context.ContextViewStore) = SlashCommand(
        name = "context",
        description = "查看当前会话无损上下文视图遮罩，或 /context reset 一键还原",
        usage = "/context [reset]",
        source = SlashCommandSource.BUILTIN,
        ownerId = OWNER_ID,
        execute = { ctx ->
            val arg = ctx.args.trim().lowercase()
            if (arg == "reset" || arg == "clear") {
                views.clear(ctx.sessionId)
                SlashCommandResult.Reply("已清空当前会话的全部无损上下文遮罩，全部历史消息恢复模型可见。")
            } else {
                val state = views.get(ctx.sessionId)
                if (state.isEmpty) {
                    SlashCommandResult.Reply("当前会话暂无无损上下文遮罩（revision=${state.revision}）。")
                } else {
                    SlashCommandResult.Reply(
                        "### 无损上下文视图（revision=${state.revision}）\n" +
                            "- 隐藏消息：${state.hiddenIds.size} 条\n" +
                            "- 折叠区间：${state.collapsedSpans.size} 段\n" +
                            "- 钉选保护：${state.pinnedIds.size} 条\n" +
                            "输入 `/context reset` 可一键还原全部遮罩。",
                    )
                }
            }
        },
    )

    private fun trustCommand(store: com.mine.mio.core.domain.workspace.WorkspaceTrustStore) = SlashCommand(
        name = "trust",
        description = "查看或管理工作区零信任审批（技能 / .mio/hooks.json 命令钩子）（/trust [list|allow <id>|deny <id>|reset]）",
        usage = "/trust [list|allow <id>|deny <id>|reset]",
        source = SlashCommandSource.BUILTIN,
        ownerId = OWNER_ID,
        execute = { ctx ->
            val parts = ctx.args.trim().split(Regex("\\s+")).filter(String::isNotEmpty)
            val sub = parts.firstOrNull()?.lowercase() ?: "list"
            when (sub) {
                "list" -> {
                    val items = store.listAll()
                    if (items.isEmpty()) SlashCommandResult.Reply("暂无工作区零信任记录。")
                    else SlashCommandResult.Reply(
                        buildString {
                            appendLine("### 工作区零信任列表（共 ${items.size} 条）")
                            items.forEach { e ->
                                appendLine("- `${e.id}` [${e.assetType}/${e.state.name}] `${e.relativePath}` @ `${e.workspaceRoot}` (sha256: `${e.sha256.take(10)}`)")
                            }
                            append("用法：`/trust allow <id>` 放行，`/trust deny <id>` 拒绝。")
                        },
                    )
                }
                "allow", "trust" -> {
                    val id = parts.getOrNull(1)
                        ?: return@SlashCommand SlashCommandResult.Reply("用法：`/trust allow <id>`。")
                    val updated = store.setState(id, com.mine.mio.core.domain.workspace.WorkspaceTrustState.TRUSTED)
                        ?: return@SlashCommand SlashCommandResult.Reply("未找到信任条目：`$id`。")
                    SlashCommandResult.Reply("已信任 `${updated.relativePath}`（id=`${updated.id}`，sha256=`${updated.sha256.take(10)}`）。")
                }
                "deny" -> {
                    val id = parts.getOrNull(1)
                        ?: return@SlashCommand SlashCommandResult.Reply("用法：`/trust deny <id>`。")
                    val updated = store.setState(id, com.mine.mio.core.domain.workspace.WorkspaceTrustState.DENIED)
                        ?: return@SlashCommand SlashCommandResult.Reply("未找到信任条目：`$id`。")
                    SlashCommandResult.Reply("已拒绝 `${updated.relativePath}`（id=`${updated.id}`）。")
                }
                "reset" -> {
                    store.reset()
                    SlashCommandResult.Reply("已清空全部工作区零信任记录。")
                }
                else -> SlashCommandResult.Reply("不支持的子命令 `$sub`。用法：`/trust [list|allow <id>|deny <id>|reset]`。")
            }
        },
    )

    private fun StringBuilder.appendGroup(title: String, items: List<SlashCommand>) {
        if (items.isEmpty()) return
        appendLine()
        appendLine("**$title**")
        items.forEach { cmd ->
            val display = cmd.usage.ifBlank { "/${cmd.name}" }
            val desc = cmd.description.ifBlank { "无描述" }
            appendLine("- `$display` — $desc")
        }
    }

    private fun skipReasonText(reason: SkipReason?): String = when (reason) {
        SkipReason.AutoOff -> "自动压缩未开启"
        SkipReason.ModelNotConfigured -> "未选择聊天模型，无法压缩"
        SkipReason.WindowNotConfigured -> "无法获取当前模型上下文窗口大小"
        SkipReason.BelowThreshold -> "当前历史长度未达到压缩阈值"
        SkipReason.NothingToFold -> "折叠区间内暂无可压缩的历史消息"
        SkipReason.FoldNotWorthIt -> "预计压缩收益不足，已跳过"
        null -> "当前会话无需压缩"
    }

    private const val OWNER_ID = "builtin"
}

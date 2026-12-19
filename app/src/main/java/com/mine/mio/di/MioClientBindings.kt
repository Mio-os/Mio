package com.mine.mio.di

import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.api.MioAgentPorts
import com.mine.mio.core.domain.api.MioApi
import com.mine.mio.core.domain.api.MioAssetPorts
import com.mine.mio.core.domain.api.MioAutomationPorts
import com.mine.mio.core.domain.api.MioChatPorts
import com.mine.mio.core.domain.api.MioDomainToolPorts
import com.mine.mio.core.domain.api.MioMediaPorts
import com.mine.mio.core.domain.api.MioSystemPorts
import com.mine.mio.core.domain.assistant.AssistantDeletion
import com.mine.mio.core.domain.command.SkillSlashCommandProvider
import com.mine.mio.core.domain.command.SlashCommand
import com.mine.mio.core.domain.command.SlashCommandContext
import com.mine.mio.core.domain.command.SlashCommandRegistry
import com.mine.mio.core.domain.command.SlashCommandResult
import com.mine.mio.core.domain.command.SlashCommandSource
import com.mine.mio.core.domain.coroutines.runSuspendCatching
import com.mine.mio.core.domain.generation.AdvancedImageGenerationService
import com.mine.mio.core.domain.generation.SimpleImageGenerationService
import com.mine.mio.core.domain.greeting.GreetingSeeder
import com.mine.mio.core.domain.repository.MessageRepository
import com.mine.mio.core.domain.repository.ModelRepository
import com.mine.mio.core.domain.repository.SkillRepository
import com.mine.mio.core.domain.session.BudgetOutcome
import com.mine.mio.core.domain.session.HistoryMessage
import com.mine.mio.core.domain.session.HistoryMessages
import com.mine.mio.core.domain.session.HistoryRun
import com.mine.mio.core.domain.session.HistoryRuns
import com.mine.mio.core.domain.session.SessionConfigAccess
import com.mine.mio.core.domain.session.SessionHistoryQuery
import com.mine.mio.core.domain.task.SkipReason
import com.mine.mio.core.domain.tool.SessionPermissions
import com.mine.mio.core.domain.workspace.WorkspaceRebinder
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.SessionPermission
import com.mine.mio.core.plugin.PluginStore
import com.mine.mio.core.remote.BackendRouter
import com.mine.mio.core.remote.MioClient
import com.mine.mio.core.remote.SwitchableWorkspaceRebinder
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onStart
import org.koin.core.module.Module
import org.koin.dsl.module

// 全端唯一单总插座的 Koin 出口（Rust 单核架构，零 JVM Room / AgentRuntime 绑定）。
internal fun mioClientPortBindingsModule(): Module = module {
    single<MioClient> { get<BackendRouter>().socket }
    single<MioApi> { get<BackendRouter>().socket }
    single<MioChatPorts> { get<BackendRouter>().socket.chat }
    single<MioAgentPorts> { get<BackendRouter>().socket.agent }
    single<MioAssetPorts> { get<BackendRouter>().socket.assets }
    single<MioAutomationPorts> { get<BackendRouter>().socket.automation }
    single<MioDomainToolPorts> { get<BackendRouter>().socket.tools }
    single<MioMediaPorts> { get<BackendRouter>().socket.media }
    single<MioSystemPorts> { get<BackendRouter>().socket.system }
    single<PluginStore> { get<MioClient>().tools.plugins }
    single {
        val api = get<MioApi>()
        ChatSelection(api.chat.selection, api.chat.sessions)
    }
    single {
        val api = get<MioApi>()
        SessionConfigAccess(api.chat.sessions, api.chat.config, get())
    }
    single {
        val api = get<MioApi>()
        SimpleImageGenerationService(api.chat.models, api.chat.providers, api.media.imageGeneration)
    }
    single {
        val api = get<MioApi>()
        AdvancedImageGenerationService(api.media.advancedImageProfiles, api.media.advancedImageGeneration)
    }
    single {
        val api = get<MioApi>()
        GreetingSeeder(api.system.userProfile, api.chat.messages)
    }
    single {
        val api = get<MioApi>()
        AssistantDeletion(assistantRepo = api.chat.assistants, selection = get())
    }
    single<HistoryRuns> { MioApiHistoryRuns(get()) }
    single<HistoryMessages> { MioApiHistoryMessages(get()) }
    single {
        val api = get<MioApi>()
        SessionHistoryQuery(api.agent.sessionLogs, get(), get(), api.chat.sessions, api.chat.messages)
    }
    single<SlashCommandRegistry> { buildMioApiSlashCommandRegistry(get()) }
    single<WorkspaceRebinder> { SwitchableWorkspaceRebinder(get()) }
}

@OptIn(ExperimentalCoroutinesApi::class)
private class MioApiHistoryRuns(private val api: MioApi) : HistoryRuns {
    override fun observe(id: String): Flow<List<HistoryRun>> {
        val triggers = merge(
            api.agent.presentation.live(id).map { Unit },
            api.agent.presentation.terminalEvents.filter { it.sessionId == id }.map { Unit },
        ).onStart { emit(Unit) }
        return triggers.mapLatest {
            runSuspendCatching { api.agent.queries.runs() }
                .getOrDefault(emptyList())
                .asSequence()
                .filter { it.sessionId == id }
                .map { run ->
                    HistoryRun(
                        id = run.runId,
                        time = run.startedAt,
                        state = run.state.name.lowercase(),
                        source = run.source.name,
                        reply = run.resultMessageId,
                    )
                }
                .toList()
        }.distinctUntilChanged()
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
private class MioApiHistoryMessages(private val api: MioApi) : HistoryMessages {
    override fun observe(id: String): Flow<List<HistoryMessage>> {
        val triggers = merge(
            api.agent.timelineUpdates.updates.filter { it.sessionId == id }.map { Unit },
            api.agent.presentation.terminalEvents.filter { it.sessionId == id }.map { Unit },
        ).onStart { emit(Unit) }
        return triggers.mapLatest {
            runSuspendCatching { api.chat.messages.getTimeline(id).messages }
                .getOrDefault(emptyList())
                .map(ChatMessage::toHistoryMessage)
        }.distinctUntilChanged()
    }
}

private fun ChatMessage.toHistoryMessage(): HistoryMessage = HistoryMessage(
    id = id,
    role = role.name,
    time = createdAt,
    ended = finishedAt,
    preview = parts.filterIsInstance<ChatMessagePart.Text>()
        .joinToString("\n") { it.content }
        .take(160),
    input = usage?.promptTokens,
    output = usage?.completionTokens,
    requests = stats?.requestCount,
    modelMs = stats?.modelTimeMs,
    toolMs = stats?.toolTimeMs,
    firstSum = stats?.ttftSumMs,
    firstCount = stats?.ttftCount,
)

private fun buildMioApiSlashCommandRegistry(client: MioClient): SlashCommandRegistry =
    SlashCommandRegistry().apply {
        registerBuiltinClientSlashCommands(
            registry = this,
            models = client.chat.models,
            messages = client.chat.messages,
            permissions = client.agent.permissions,
            skills = client.assets.skills,
            compressSession = { sid -> client.agent.commands.compress(sid) },
            enabledPluginCount = { client.tools.plugins.plugins.value.count { it.enabled } },
        )
        registerProvider(SkillSlashCommandProvider(client.assets.skills))
    }

private const val BUILTIN_OWNER_ID = "builtin"

private fun registerBuiltinClientSlashCommands(
    registry: SlashCommandRegistry,
    models: ModelRepository,
    messages: MessageRepository,
    permissions: SessionPermissions,
    skills: SkillRepository,
    compressSession: suspend (String) -> BudgetOutcome?,
    enabledPluginCount: () -> Int,
) {
    registry.register(
        SlashCommand(
            name = "help",
            description = "列出当前可用的全部斜杠命令（内置 / 插件 / 技能）",
            usage = "/help",
            source = SlashCommandSource.BUILTIN,
            ownerId = BUILTIN_OWNER_ID,
            execute = {
                val all = registry.listAll()
                if (all.isEmpty()) {
                    SlashCommandResult.Reply("暂无可用命令。")
                } else {
                    val grouped = all.groupBy { it.source }
                    val text = buildString {
                        appendLine("### 可用斜杠命令（共 ${all.size} 条）")
                        appendCommandGroup("内置命令", grouped[SlashCommandSource.BUILTIN].orEmpty())
                        appendCommandGroup("插件命令", grouped[SlashCommandSource.PLUGIN].orEmpty())
                        appendCommandGroup("技能命令", grouped[SlashCommandSource.SKILL].orEmpty())
                    }.trimEnd()
                    SlashCommandResult.Reply(text)
                }
            },
        ),
    )
    registry.register(
        SlashCommand(
            name = "status",
            description = "查看当前会话的模型、权限档位、消息数量与已注册命令统计",
            usage = "/status",
            source = SlashCommandSource.BUILTIN,
            ownerId = BUILTIN_OWNER_ID,
            execute = { ctx ->
                val modelName = ctx.modelId.takeIf { it.isNotBlank() }?.let { id ->
                    models.getById(id)?.let { "${it.name} (`${it.wireId}`)" } ?: "`$id`"
                } ?: "未选择"
                val permState = permissions.observe(ctx.sessionId).first()
                val msgCount = ctx.turn?.history?.invoke()?.size ?: messages.getTimeline(ctx.sessionId).messages.size
                val cmdCount = registry.listAll().size
                val assistantName = ctx.turn?.assistant?.name?.ifBlank { ctx.assistantId } ?: ctx.assistantId.ifBlank { "未知" }
                SlashCommandResult.Reply(
                    buildString {
                        appendLine("### 会话状态")
                        appendLine("- 会话：`${ctx.sessionId}`")
                        appendLine("- 助手：$assistantName")
                        appendLine("- 模型：$modelName")
                        appendLine("- 权限档位：`${permState.mode.name}`")
                        appendLine("- 历史消息：$msgCount 条")
                        appendLine("- 已启用插件：${enabledPluginCount()} 个｜可用斜杠命令：$cmdCount 条")
                    }.trimEnd(),
                )
            },
        ),
    )
    registry.register(
        SlashCommand(
            name = "mode",
            description = "查看或切换当前会话权限档位（plan / guarded / full）",
            usage = "/mode [plan|guarded|full]",
            source = SlashCommandSource.BUILTIN,
            ownerId = BUILTIN_OWNER_ID,
            execute = { ctx -> handleModeCommand(ctx, permissions) },
        ),
    )
    registry.register(
        SlashCommand(
            name = "compact",
            description = "手动触发一次当前会话上下文压缩",
            usage = "/compact [补充要求]",
            source = SlashCommandSource.BUILTIN,
            ownerId = BUILTIN_OWNER_ID,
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
        ),
    )
    registry.register(
        SlashCommand(
            name = "skills",
            description = "列出当前可用的全局与随包技能",
            usage = "/skills",
            source = SlashCommandSource.BUILTIN,
            ownerId = BUILTIN_OWNER_ID,
            execute = {
                val userSkills = skills.list().summaries
                val bundled = skills.listBundled()
                if (userSkills.isEmpty() && bundled.isEmpty()) {
                    SlashCommandResult.Reply("暂无可用技能。")
                } else {
                    SlashCommandResult.Reply(
                        buildString {
                            appendLine("### 可用技能（输入 `/<技能名> [说明]` 直接调用）")
                            userSkills.forEach { s ->
                                appendLine("- `/${s.name.lowercase()}` — ${s.description.ifBlank { "无描述" }}")
                            }
                            bundled.forEach { b ->
                                appendLine("- `/${b.name.lowercase()}`（${b.sourceLabel}）— ${b.description.ifBlank { "无描述" }}")
                            }
                        }.trimEnd(),
                    )
                }
            },
        ),
    )
}

private suspend fun handleModeCommand(
    ctx: SlashCommandContext,
    permissions: SessionPermissions,
): SlashCommandResult {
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

private fun StringBuilder.appendCommandGroup(title: String, items: List<SlashCommand>) {
    if (items.isEmpty()) return
    appendLine()
    appendLine("**$title**")
    items.forEach { cmd ->
        val display = cmd.usage.ifBlank { "/${cmd.name}" }
        appendLine("- `$display` — ${cmd.description.ifBlank { "无描述" }}")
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

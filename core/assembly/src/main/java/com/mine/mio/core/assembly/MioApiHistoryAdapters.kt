package com.mine.mio.core.assembly

import com.mine.mio.core.domain.api.MioApi
import com.mine.mio.core.domain.command.SkillSlashCommandProvider
import com.mine.mio.core.domain.command.SlashCommandRegistry
import com.mine.mio.core.domain.session.HistoryMessage
import com.mine.mio.core.domain.session.HistoryMessages
import com.mine.mio.core.domain.session.HistoryRun
import com.mine.mio.core.domain.session.HistoryRuns
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.remote.MioClient
import com.mine.mio.core.runtime.BuiltinSlashCommands
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onStart

/**
 * 基于 `MioApi` 单总插座的会话历史运行流：
 * 彻底解耦 `KernelHistoryRuns` / `AgentKernel` / JVM Room，Rust 主进程直嵌、远端节点与 JVM 核共用同一套契约。
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class MioApiHistoryRuns(private val api: MioApi) : HistoryRuns {
    override fun observe(id: String): Flow<List<HistoryRun>> {
        val triggers = merge(
            api.agent.presentation.live(id).map { Unit },
            api.agent.presentation.terminalEvents.filter { it.sessionId == id }.map { Unit },
        ).onStart { emit(Unit) }
        return triggers.mapLatest {
            runCatching { api.agent.queries.runs() }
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

/**
 * 基于 `MioApi` 单总插座的会话历史消息流：
 * 替代直连 `MessageDao` 的 `RoomHistoryMessages`，零主进程 Room 触碰。
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class MioApiHistoryMessages(private val api: MioApi) : HistoryMessages {
    override fun observe(id: String): Flow<List<HistoryMessage>> {
        val triggers = merge(
            api.agent.timelineUpdates.updates.filter { it.sessionId == id }.map { Unit },
            api.agent.presentation.terminalEvents.filter { it.sessionId == id }.map { Unit },
        ).onStart { emit(Unit) }
        return triggers.mapLatest {
            runCatching { api.chat.messages.getTimeline(id).messages }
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

/**
 * 面向 UI / 单总插座的斜杠命令注册表（零本地 JVM `ContextBudget` / Room 触碰）。
 */
internal fun buildMioApiSlashCommandRegistry(client: MioClient): SlashCommandRegistry =
    SlashCommandRegistry().apply {
        BuiltinSlashCommands.registerForClient(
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

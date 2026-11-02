package com.mine.minechat.feature.chat

import com.mine.minechat.core.agent.AgentLoopListener
import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.MessageRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.tool.AgentSessionContext
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatRole
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext

/**
 * 消息重生成（协作类；ChatGPT 式分叉树语义）：按目标消息角色分流——
 * 助手消息 = 同组追加一个新版本分支（兄弟版本共父，新版本自带空下游）；
 * 用户消息 = 删**该版本行**的子树后重新生成本分支回复（同组其他版本的子树不受影响）。
 * 虚拟开场白未落库，不适用（[greetings].isVirtual 拦截）。
 *
 * 进程级宿主整改后的三处变化：
 *  - **目标会话/助手在 click 时刻同步快照**（原实现把 `assistantRepo.getById()`（挂起）与
 *    `selection.selectedSessionId.value` 放在协程体**内部**读，与 launch 前快照的 `target/history` 不同源）。
 *    旧代码靠「走开即停」的取消掩盖了这个窗口；取消删除后它会变成真 bug：DB 写入按 `existing.sessionId`
 *    仍进对会话，但 `reload()` 会刷错屏、`generating=false` 会熄灭**另一个**会话的标志位。
 *  - 重生成跑在宿主 scope（[launch] 由宿主登记 Job 并在终局清理在飞态），进 Home 真换页不再中断。
 *  - 在飞态与标志位改由 [writer] / 宿主派生流承载（原实现直写 `generating` 与消息列表）。
 */
internal class ChatRegenerator(
    private val uiState: MutableStateFlow<ChatUiState>,
    private val selection: ChatSelection,
    private val assistantRepo: AssistantRepository,
    private val sessionRepo: SessionRepository,
    private val messageRepo: MessageRepository,
    private val sessions: ChatSessionManager,
    private val greetings: ChatGreetingSeeder,
    private val runner: ChatGenerationRunner,
    private val writer: ChatTimelineWriter,
    /** 宿主注入：登记 Job + 终局清理在飞态（见 `ChatGenerationHost.launchGeneration`）。 */
    private val launch: (String, suspend (AgentLoopListener) -> Unit) -> Job,
    /** 宿主注入：错误兜底 + 按「是否正在看该会话」投递提示（见 `ChatGenerationHost.runGenerate`）。 */
    private val runGenerate: suspend (String, suspend () -> Unit) -> Unit,
) {

    /** 重新生成入口：生成中 / 虚拟开场白 / 无会话 / 找不到目标 → 不启动（null）；否则返回生成协程 Job。 */
    fun regenerate(messageId: String): Job? {
        val s = uiState.value
        val sessionId = s.sessionId?.takeIf { it.isNotBlank() } ?: return null
        if (writer.isGenerating(sessionId) || greetings.isVirtual(messageId)) return null
        val target = s.messages.find { it.id == messageId } ?: return null
        val assistantId = selection.currentAssistantId.value
        return when (target.role) {
            ChatRole.Assistant -> regenerateBranch(target, s.messages, sessionId, assistantId)
            ChatRole.User -> regenerateFromUser(target, s.messages, sessionId, assistantId)
        }
    }

    /** 助手消息重试：那轮再流式生成一个新版本（同组追加，成为第 N 个分支）；气泡**原位替换**原版本（不跳位）。 */
    private fun regenerateBranch(
        target: ChatMessage,
        messages: List<ChatMessage>,
        sessionId: String,
        assistantId: String,
    ): Job {
        val groupId = target.swipeGroupId ?: target.id
        val replyId = sessions.nextId()
        writer.register(
            LiveGeneration(
                replyId = replyId,
                sessionId = sessionId,
                replacedId = target.id,
                swipeGroupId = groupId,
                assistantId = assistantId,
            ),
        )

        return launch(replyId) { listener ->
            val assistant = assistantRepo.getById(assistantId)
            if (assistant == null) return@launch
            // 分页回补（阶段 5 · AT_DEPTH 收口）：切前缀**之前**先补全链——屏上 messages 自阶段 5 起是驻留窗口，
            // 直接 takeWhile 会让 prompt 少看历史（`clamp(history.size - depth, …)` 静默挪位）。
            // 窗口完整（未分页）时该调用零额外读、原样返回快照。
            val history = sessions.chainForPrompt(sessionId, messages).takeWhile { it.id != target.id }
            sessionRepo.touch(sessionId)
            // 派发上下文：重生成同样自报家门——期间 agent_run 派发挂本会话、锚 = 新分支终稿
            withContext(AgentSessionContext(sessionId, replyId)) {
                runGenerate(sessionId) {
                    runner.generate(
                        assistant = assistant,
                        // 会话 config 快照（#47：生成零引用；null = 哨兵，effectiveConfig 内回退一次）
                        sessionConfig = sessionRepo.getById(sessionId)?.config,
                        sessionModelId = sessionRepo.getById(sessionId)?.modelId,
                        history = history,
                        userInput = emptyList(),
                        onFirstToken = { writer.markFirstToken(replyId) },
                        onRoundAwaiting = { writer.markRoundAwaiting(replyId) },
                        persist = { p, modelId, usage, lastUsage, stats, startedAt, finishedAt ->
                            writer.persistRegenerate(replyId, sessionId, target.id, p, modelId, usage, lastUsage, stats, startedAt, finishedAt)
                        },
                        // P10-2：流式渲染走投影层（kernel.events → KernelEventProjection → writer），回调退役
                        onDelta = { },
                        listener = listener,
                        // P8 全订阅：重生成轮同样每步现读会话行（与发送/程序化路径一致）
                        sessionRefresher = { sessionRepo.getById(sessionId) },
                    )
                }
            }
        }
    }

    /** 用户消息重试：删掉**这个版本行**的下游子树（其他版本分支不动）→ 在本分支重新生成第一条回复；新回复 parentId = 本版本行 id（分叉树锚点）。 */
    private fun regenerateFromUser(
        target: ChatMessage,
        messages: List<ChatMessage>,
        sessionId: String,
        assistantId: String,
    ): Job {
        // 提示词与 onSendClick 同构：这条之前的历史 + 本条用户输入（含图片/文件附件原样重发）；回补见协程内
        val replyId = sessions.nextId()
        writer.register(LiveGeneration(replyId = replyId, sessionId = sessionId, assistantId = assistantId))

        return launch(replyId) { listener ->
            val assistant = assistantRepo.getById(assistantId)
            if (assistant == null) return@launch
            // 分页回补（阶段 5 · AT_DEPTH 收口）：同 [regenerateBranch]，切前缀前先补全链。
            // 且必须在 resetAfter **之前**取：先删下游再读虽同值，但读一次未被本方法动过的链更不易走歪。
            val history = sessions.chainForPrompt(sessionId, messages).takeWhile { it.id != target.id }
            // 先清空本版本分支的下游，再重载时间线（**显式目标会话**，不再读「当前选中」），随后流式生成新回复
            messageRepo.resetAfter(target.id)
            sessions.reload(sessionId)
            sessionRepo.touch(sessionId)
            // 派发上下文：同发送链路——归属与锚随本轮重生成走，不读全局选中
            withContext(AgentSessionContext(sessionId, replyId)) {
                runGenerate(sessionId) {
                    runner.generate(
                        assistant = assistant,
                        // 会话 config 快照（#47：生成零引用；null = 哨兵，effectiveConfig 内回退一次）
                        sessionConfig = sessionRepo.getById(sessionId)?.config,
                        sessionModelId = sessionRepo.getById(sessionId)?.modelId,
                        history = history,
                        userInput = target.parts,
                        onFirstToken = { writer.markFirstToken(replyId) },
                        onRoundAwaiting = { writer.markRoundAwaiting(replyId) },
                        persist = { p, modelId, usage, lastUsage, stats, startedAt, finishedAt ->
                            writer.persistReply(replyId, sessionId, target.id, p, modelId, usage, lastUsage, stats, startedAt, finishedAt)
                        },
                        // P10-2：流式渲染走投影层（kernel.events → KernelEventProjection → writer），回调退役
                        onDelta = { },
                        listener = listener,
                        // P8 全订阅：重生成轮同样每步现读会话行（与发送/程序化路径一致）
                        sessionRefresher = { sessionRepo.getById(sessionId) },
                    )
                }
            }
        }
    }
}
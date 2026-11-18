package com.mine.minechat.feature.chat

import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatRole
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow

// 消息重生成（ChatGPT 式分叉树语义）：助手消息 = 同组追加一个新版本分支（兄弟版本共父）；
// 用户消息 = 删该版本行的子树后重新生成本分支回复（其他版本子树不受影响）。虚拟开场白不适用。
// 目标会话/助手在 click 时刻同步快照；重生成跑在宿主 scope（进 Home 不中断）；在飞态由 writer/宿主承载。
internal class ChatRegenerator(
    private val uiState: MutableStateFlow<ChatUiState>,
    private val selection: ChatSelection,
    private val assistantRepo: AssistantRepository,
    private val sessions: ChatSessionManager,
    private val greetings: ChatGreetingSeeder,
    private val writer: ChatTimelineWriter,
    // 会话 busy 单一判据（内核态 ∪ 表现在飞）：生成中/排队中不允许重生成。
    private val isSessionBusy: (String) -> Boolean,
    // 宿主注入：登记 Job + 终态清理在飞态；构建器完成提交前准备后交数据请求。
    private val launch: (String, suspend () -> com.mine.minechat.core.agent.TurnRequest?) -> Job,
) {

    // 重新生成入口：busy/虚拟开场白/无会话/找不到目标 → 不启动（null)；否则返回生成协程 Job。
    fun regenerate(messageId: String): Job? {
        val s = uiState.value
        val sessionId = s.sessionId?.takeIf { it.isNotBlank() } ?: return null
        if (isSessionBusy(sessionId) || greetings.isVirtual(messageId)) return null
        val target = s.messages.find { it.id == messageId } ?: return null
        val assistantId = selection.currentAssistantId.value
        return when (target.role) {
            ChatRole.Assistant -> regenerateBranch(target, s.messages, sessionId, assistantId)
            ChatRole.User -> regenerateFromUser(target, s.messages, sessionId, assistantId)
        }
    }

    // 助手消息重试：再流式生成一个新版本（同组追加）；气泡原位替换原版本（不跳位）。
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
                // 重生成 = 此刻要用的模型；原版本的模型不沿用（用户改了模型再重试就是要换）
                modelId = selection.currentModelId.value.takeIf { it.isNotBlank() },
            ),
        )

        return launch(replyId) {
            val assistant = assistantRepo.getById(assistantId) ?: return@launch null
            // 切前缀之前先经 chainForPrompt 补全链（屏上 messages 是驻留窗口，直接 takeWhile 会少看历史）；
            // 未分页时零额外读、原样返回。
            val history = sessions.chainForPrompt(sessionId, messages).takeWhile { it.id != target.id }
            // 只交数据——「原位替换 vs persistRegenerate」由执行体按目标行角色分派
            com.mine.minechat.core.agent.TurnRequest.Regenerate(
                sessionId = sessionId,
                targetMessageId = target.id,
                context = com.mine.minechat.core.model.RunContext.user(sessionId),
                replyId = replyId,
                assistantId = assistantId,
                promptHistory = history,
            )
        }
    }

    // 用户消息重试：删这个版本行的下游子树（其他版本分支不动）→ 在本分支重新生成第一条回复；新回复 parentId = 本版本行 id。
    private fun regenerateFromUser(
        target: ChatMessage,
        messages: List<ChatMessage>,
        sessionId: String,
        assistantId: String,
    ): Job {
        // 提示词与 onSendClick 同构：这条之前的历史 + 本条用户输入（含图片/文件附件原样重发）；回补见协程内
        val replyId = sessions.nextId()
        writer.register(
            LiveGeneration(
                replyId = replyId,
                sessionId = sessionId,
                assistantId = assistantId,
                modelId = selection.currentModelId.value.takeIf { it.isNotBlank() },
            ),
        )

        return launch(replyId) {
            val assistant = assistantRepo.getById(assistantId) ?: return@launch null
            // 同 regenerateBranch，切前缀前先补全链；且必须在 resetAfter 之前取（读未被本方法动过的链）。
            val history = sessions.chainForPrompt(sessionId, messages).takeWhile { it.id != target.id }
            com.mine.minechat.core.agent.TurnRequest.Regenerate(
                sessionId = sessionId,
                targetMessageId = target.id,
                context = com.mine.minechat.core.model.RunContext.user(sessionId),
                replyId = replyId,
                assistantId = assistantId,
                promptHistory = history,
            )
        }
    }
}
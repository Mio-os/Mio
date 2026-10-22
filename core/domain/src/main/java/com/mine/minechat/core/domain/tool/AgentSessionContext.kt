package com.mine.minechat.core.domain.tool

import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/**
 * 派发上下文（归属修正 2026-10-22，取证见 `design/功能/工具异步/方案.md` 修订块）：
 * 一次「带工具回环的生成」在协程上下文里携带的「我正在哪条会话里干活」。
 *
 * 子代理工具（agent_run / agent_send）的**父归属**与**出生锚**从这里读，
 * 不再读进程级全局选中 `ChatSelection.selectedSessionId`——生成在宿主 scope 跨会话存活，
 * 全局选中随时会被用户切会话改变，拿它当归属产生两案（真机库取证定罪）：
 *  1. 生成期间用户切会话 → 派发被记到**别的会话**名下（跨会话串台）；
 *  2. 子代理再派孙代理 → 孙代也被记到主会话名下，与生它的子代理**冒充兄弟**。
 *
 * 注入点（唯一约定：谁发起带工具的回环，谁负责携带）：
 *  - 主聊天：`ChatSendCoordinator` / `ChatRegenerator` 在 `runner.generate` 外层
 *    `withContext(AgentSessionContext(sessionId, replyId))`；
 *  - 子代理回环：`TaskAgentSpec.toolContext` = `(childId, 终稿消息 id)`——孙代经 runner
 *    套上后自然挂到子代理名下，主会话面板不再出现隔代行。
 *
 * [replyId] = 本轮回环**将要落库的那条助手消息** id（主聊天 = 预分配 replyId；子代理 =
 * "sa-<childId>" 终稿消息）——作为子会话行的出生锚 `origin_message_id`，行随消息存亡。
 */
class AgentSessionContext(
    val sessionId: String,
    val replyId: String?,
) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<AgentSessionContext>
}

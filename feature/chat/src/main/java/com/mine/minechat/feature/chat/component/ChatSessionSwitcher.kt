package com.mine.minechat.feature.chat.component

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.domain.prompt.regex.DisplayMacroEvaluator
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.feature.chat.ChatUiState
import com.mine.minechat.feature.chat.LruMap
import com.mine.minechat.feature.chat.message.DisplaySkinHandle
import com.mine.minechat.feature.chat.message.MessageDisplayConfig
import com.mine.minechat.feature.chat.message.MessageList
import com.mine.minechat.feature.chat.message.SavedScrollStore
import com.mine.minechat.feature.chat.message.SessionLoadingSkeleton

// —— 会话切换转场时长（对齐 Material3 MotionTokens 档位，2026-10-16 方案 A 调柔）——
// 旧内容淡出 200ms（Short~Medium 之间；原 30ms 连 Short1 都不到 = 「瞬灭」突兀感的定量根源）
private const val sessionSwitchFadeOutMillis = 200
// 新槽淡入 250ms（Medium1；原 140ms 属 Short 档，对整页内容偏短）
private const val sessionSwitchFadeInMillis = 250
// 骨架 → 真内容浮现（Medium2；只发生在无缓存首切的内容到达帧，「砸入」摊平成「浮现」）
private const val sessionContentRevealMillis = 300

/**
 * 转场快照缓存容量（2026-09-25 Phase 4）：AnimatedContent 同时**最多 2 槽**（新 + 退出中的旧），
 * 4 = 2 槽 + 连点余量。只持引用（真正的内存大户是 ChatSessionManager 的 messages/versions，
 * 那边已由 `LruMap(8)` 加帽）⇒ 本帽是**卫生级**，防连点几十次时表无限增长，不当性能修复宣传。
 */
internal const val contentCacheMax = 4

/**
 * 会话切换 = **覆盖淡入**：旧内容 200ms 渐隐让位、新槽 250ms 淡入盖住（原 30/140 的「快速让位」
 * 2026-10-16 按用户裁定调柔，方案 A）；旧槽渲染 [contentCache] 的旧会话快照、新槽渲染新会话，
 * 避免读全局 messages 导致的残留/闪烁。
 *
 * **无缓存首切的两段式（2026-10-16 方案 A，Discord/Lody 模式）**：占位为空 + `sessionLoading`
 * ⇒ 新槽先进 [SessionLoadingSkeleton]（形状骨架，占位已在）；DB 时间线读回后同帧翻转，
 * [Crossfade] 300ms 把骨架淡出、真消息浮现（治「内容迟到 + 动画窗口已关 = 瞬间砸入」）。
 * 命中缓存的切回**永不进骨架**（感知交付定调 ui-rules §3.9 两环分工：渐进管首次、缓存管回滚）。
 * 2026-09-26 ④ B批拆包自 [ChatScaffoldContent]；2026-10-16 再拆独立文件（原文件撞 300 行硬门）。
 */
@Composable
internal fun ChatSessionSwitcher(
    uiState: ChatUiState,
    contentCache: LruMap<String, CachedContent>,
    displayConfig: MessageDisplayConfig,
    skin: DisplaySkinHandle?,
    macroEvaluator: DisplayMacroEvaluator?,
    savedScroll: SavedScrollStore?,
    onRegenerate: (String) -> Unit,
    onSwipeVersion: (String, Int) -> Unit,
    onDeleteMessage: (String) -> Unit,
    onEditMessage: (String, String) -> Unit,
    onLoadOlder: () -> Unit,
    innerPadding: PaddingValues,
    // 悬浮顶栏内衬（只推首项起点，见 MessageListBody KDoc）
    contentTopInset: Dp = 0.dp,
) {
    AnimatedContent(
        targetState = uiState.sessionId,
        transitionSpec = {
            fadeIn(tween(sessionSwitchFadeInMillis)) togetherWith fadeOut(tween(sessionSwitchFadeOutMillis))
        },
        label = "session-switch",
    ) { sid ->
        val cached = contentCache[sid.orEmpty()] ?: CachedContent(uiState.messages, uiState.versions)
        // 骨架门：非新聊天 + 本槽仍是当前会话（旧槽不吃新会话的装载态，同 generating 闸）+ 装载中 + 占位无内容
        val showSkeleton = sid != null && sid == uiState.sessionId &&
            uiState.sessionLoading && cached.messages.isEmpty()
        Crossfade(
            targetState = showSkeleton,
            animationSpec = tween(sessionContentRevealMillis),
            label = "session-content-reveal",
        ) { skeleton ->
            if (skeleton) {
                SessionLoadingSkeleton(innerPadding = innerPadding, contentTopInset = contentTopInset)
            } else {
                MessageList(
                    messages = cached.messages,
                    generating = if (sid == uiState.sessionId) uiState.generating else false,
                    awaitingFirstToken = if (sid == uiState.sessionId) uiState.awaitingFirstToken else false,
                    // 轮间等待转圈同款会话闸：旧槽（淡出中）不吃当前会话的轮间态
                    awaitingRound = if (sid == uiState.sessionId) uiState.awaitingRound else false,
                    versions = cached.versions,
                    skin = skin,
                    macroEvaluator = macroEvaluator,
                    onRegenerate = onRegenerate,
                    onSwipeVersion = onSwipeVersion,
                    onDelete = onDeleteMessage,
                    onEdit = onEditMessage,
                    innerPadding = innerPadding,
                    config = displayConfig,
                    sessionId = sid,
                    savedScroll = savedScroll,
                    // 旧槽（正在淡出的会话）不吃当前会话的分页态：与 generating / awaitingFirstToken 同款闸
                    hasOlder = sid == uiState.sessionId && uiState.hasOlder,
                    onLoadOlder = onLoadOlder,
                    contentTopInset = contentTopInset,
                )
            }
        }
    }
}

/**
 * 转场快照：某会话的消息 + 版本（供 AnimatedContent 旧槽在退出动画期间渲染旧内容）。
 *
 * ⚠ 为何不用「把 `targetState` 直接换成持有内容的 data class」这种更"优雅"的写法（本层就能省掉 map）：
 * data class 的 `equals` 会对 `List<ChatMessage>` **逐元素深比较**，流式期每 chunk 触发一次
 * 全列表比较（正是本缓存要躲的成本），除非再自定义"引用同一性 equals"——把 equals 语义改得与
 * data class 的直觉相反，风险不抵收益。故维持 map + 引用同一性守卫。
 */
internal data class CachedContent(
    val messages: List<ChatMessage>,
    val versions: Map<String, List<String>>,
)

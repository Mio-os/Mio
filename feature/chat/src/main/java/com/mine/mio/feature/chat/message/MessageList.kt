package com.mine.mio.feature.chat.message

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.domain.prompt.regex.DisplayMacroEvaluator
import com.mine.mio.core.domain.session.AgentRetry
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.feature.chat.message.run.ConversationTimeline
import com.mine.mio.feature.chat.message.run.RunMessageActions

internal val listBottomSpacingAboveInput = 32.dp
internal fun bottomAnchorPadding(inner: PaddingValues): Dp =
    Dimens.spacingL + listBottomSpacingAboveInput + inner.calculateBottomPadding()

@Composable
fun MessageList(
    messages: List<ChatMessage>,
    generating: Boolean,
    awaitingFirstToken: Boolean = false,
    awaitingRound: Boolean = false,
    flowNode: String? = null,
    // 瞬态重试态（内核 KernelLive.retry 直投）：转圈旁显「正在重试 n/m · 原因」
    retrying: AgentRetry? = null,
    hasOlder: Boolean = false,
    newerCount: Int = 0,
    loadingOlder: Boolean = false,
    onLoadPage: (Boolean) -> Unit = {},
    onWarmPages: (Boolean) -> Unit = {},
    onJumpToLatest: () -> Unit = {},
    versions: Map<String, List<String>>,
    skin: DisplaySkinHandle? = null,
    macroEvaluator: DisplayMacroEvaluator? = null,
    onRegenerate: (String) -> Unit,
    onSwipeVersion: (String, Int) -> Unit,
    onDelete: (String) -> Unit,
    onEdit: (String, String) -> Unit,
    onExpandEdit: ((String, String) -> Unit)? = null,
    modifier: Modifier = Modifier,
    innerPadding: PaddingValues = PaddingValues(0.dp),
    config: MessageDisplayConfig = MessageDisplayConfig(),
    sessionId: String? = null,
    savedScroll: SavedScrollStore? = null,
    contentTopInset: Dp = 0.dp,
    readOnly: Boolean = false,
    restoreCold: Boolean = false,
    sentMessageId: String? = null,
) = key(sessionId) {
    val actions = remember(onRegenerate, onSwipeVersion, onDelete, onEdit, onExpandEdit) {
        RunMessageActions(onRegenerate, onSwipeVersion, onDelete, onEdit, onExpandEdit)
    }
    ConversationTimeline(messages, generating, awaitingFirstToken, awaitingRound, flowNode, retrying,
        hasOlder, newerCount, loadingOlder, onLoadPage, onWarmPages, onJumpToLatest, versions, skin, macroEvaluator,
        actions, modifier, innerPadding, config, sessionId, savedScroll, contentTopInset, readOnly, sentMessageId)
}

@Preview(showBackground = true, heightDp = 600)
@Composable
private fun MessageListPreview() {
    MioTheme {
        MessageList(
            messages = listOf(
                ChatMessage("u1", ChatRole.User, listOf(ChatMessagePart.Text("你好，帮我分析这段代码"))),
                ChatMessage(
                    "a1", ChatRole.Assistant,
                    listOf(
                        ChatMessagePart.Thinking("先读代码……"),
                        ChatMessagePart.Text("这段代码的问题是……"),
                    ),
                ),
            ),
            generating = true,
            awaitingFirstToken = true,
            versions = mapOf("a1" to listOf("a1", "a2", "a3")),
            onRegenerate = {},
            onSwipeVersion = { _, _ -> },
            onDelete = {},
            onEdit = { _, _ -> },
        )
    }
}

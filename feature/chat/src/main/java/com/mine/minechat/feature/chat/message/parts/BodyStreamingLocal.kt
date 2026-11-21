package com.mine.minechat.feature.chat.message.parts

import androidx.compose.runtime.compositionLocalOf

// 当前消息块是否处于流式生成中（由 MessageBubble 就地提供，不捅参数链）
// 用途：正文块级分段只在落定后启用——流式期分段会把增长中的尾巴藏进「续加载」且无收益
internal val LocalBodyStreaming = compositionLocalOf { false }

internal val LocalFinishingReplies = compositionLocalOf<Set<String>> { emptySet() }
internal val LocalFinishingReply = compositionLocalOf { false }
internal val LocalFullReplyBody = compositionLocalOf { false }

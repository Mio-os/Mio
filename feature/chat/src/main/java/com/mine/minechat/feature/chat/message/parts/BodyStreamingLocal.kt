package com.mine.minechat.feature.chat.message.parts

import androidx.compose.runtime.compositionLocalOf

/**
 * 当前消息块是否处于**流式生成中**（由 `MessageBubble` 就地提供，不捅参数链——同
 * `LocalRichStreamingMessageId` 先例）。
 *
 * 用途：正文**块级分段只在落定后启用**。流式期尾部正在增长、用户正盯着尾巴看，分段会把尾巴
 * 藏进「续加载」且没有收益（追加内容本来就落在末尾）；更要紧的是「流式期全铺 → 收尾瞬间塌回
 * 首屏」会是一次可见收缩。
 */
internal val LocalBodyStreaming = compositionLocalOf { false }

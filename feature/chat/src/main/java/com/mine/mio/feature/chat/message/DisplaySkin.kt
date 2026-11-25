package com.mine.mio.feature.chat.message

import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import com.mine.mio.core.model.ChatMessagePart

internal val LocalThinkingSkin =
    compositionLocalOf<@Composable (ChatMessagePart.Thinking) -> String> { { it.content } }

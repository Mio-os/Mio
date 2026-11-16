package com.mine.minechat.feature.chat.message.parts

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import com.mine.minechat.core.domain.attachment.AttachmentPaths
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.feature.chat.message.streamEntry

internal fun ChatMessagePart.Image.isReplyImage(): Boolean =
    url.substringAfterLast('/').startsWith(AttachmentPaths.ReplyImagePrefix)

@Composable
internal fun ReplyImageAttachment(image: ChatMessagePart.Image?, topSpacing: Dp) {
    var prior by remember { mutableStateOf(image) }
    val scale = remember { Animatable(if (image == null) InitialWidth else 1f) }
    LaunchedEffect(image) {
        if (prior == null && image != null) {
            scale.animateTo(1f, tween(durationMillis = 360, easing = LinearEasing))
        } else if (image == null) {
            scale.snapTo(InitialWidth)
        }
        prior = image
    }
    if (image != null) {
        ImageAttachment(
            image.url,
            Modifier.streamEntry(LocalBodyStreaming.current).padding(top = topSpacing),
            widthScale = scale.value,
        )
    }
}

private const val InitialWidth = 0.12f

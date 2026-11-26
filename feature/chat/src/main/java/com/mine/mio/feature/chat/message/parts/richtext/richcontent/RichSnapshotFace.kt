package com.mine.mio.feature.chat.message.parts.richtext.richcontent

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import com.mine.mio.core.designsystem.theme.style.SchemeColorSlot
import com.mine.mio.core.designsystem.theme.style.solidStyle
import com.mine.mio.core.designsystem.theme.style.surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.icon.AppIcons
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.model.log.ProbeGate
import com.mine.mio.feature.chat.R
import com.mine.mio.core.contentui.render.LocalMessageSurfaceVisible

// Mermaid 快照按已知比例放置，可复制源码或全屏查看 SVG。
@Composable
internal fun SnapshotFace(
    payload: RichSnapshotPayload,
    language: String,
    spec: RichRenderSpec,
    onCopy: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val activator = rememberRichContentActivator()
    val onActivate: (() -> Unit)? = activator?.let { invoke ->
        { invoke(RichActivationRequest.Mermaid(spec, payload.svg)) }
    }
    val contour = MaterialTheme.shapes.large
    val targetRatio = payload.aspectRatio.takeIf { it > 0f } ?: (4f / 3f)
    val ratio by animateFloatAsState(
        targetValue = targetRatio,
        animationSpec = tween(RichRatioSwapMillis),
        label = "richRatio",
    )
    // 富内容面不走 surface 收口（裸 border/background），故单独读「显示消息气泡」门
    val surfaceVisible = LocalMessageSurfaceVisible.current
    var cardH by remember { mutableIntStateOf(-1) }
    Box(
        modifier = modifier
            .aspectRatio(ratio)
            .onGloballyPositioned {
                if (it.size.height != cardH) {
                    cardH = it.size.height
                    if (ProbeGate.ON) MineLog.w("RichRepro", "卡高: ${it.size.height} 比值=$ratio")
                }
            }
            // 富内容面：描边保持裸 border、填充走 surface 收口；自绘面故单独读「显示消息气泡」门
            .then(if (surfaceVisible) Modifier.border(1.dp, MaterialTheme.colorScheme.outlineVariant, contour) else Modifier)
            .clip(contour)
            .then(if (surfaceVisible) Modifier.surface(solidStyle(SchemeColorSlot.SurfaceContainer), contour) else Modifier)
            .pointerInput(onActivate) {
                detectTapGestures(onLongPress = { onActivate?.invoke() }) // 激活双入口之一
            },
    ) {
        SvgSnapshot(payload = payload, cacheKey = "mio-svg:${spec.language}:${spec.revision}", language = language, modifier = Modifier.fillMaxSize())
        IconButton(onClick = onCopy, modifier = Modifier.align(Alignment.TopStart).padding(4.dp)) {
            Icon(
                imageVector = AppIcons.Chat_CopyOutline,
                contentDescription = stringResource(com.mine.mio.core.contentui.R.string.chat_rich_copy_code),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (onActivate != null) {
            val expandDescription = stringResource(R.string.chat_rich_expand)
            IconButton(
                onClick = onActivate, // 激活双入口之二：无障碍主入口
                modifier = Modifier.align(Alignment.TopEnd).padding(4.dp),
            ) {
                Icon(
                    imageVector = AppIcons.Chat_Expand,
                    contentDescription = expandDescription,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

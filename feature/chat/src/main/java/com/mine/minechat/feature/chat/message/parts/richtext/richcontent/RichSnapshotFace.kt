package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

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
import com.mine.minechat.core.designsystem.theme.style.SchemeColorSlot
import com.mine.minechat.core.designsystem.theme.style.solidStyle
import com.mine.minechat.core.designsystem.theme.style.surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.model.log.MineLog
import com.mine.minechat.core.model.log.ProbeGate
import com.mine.minechat.feature.chat.R
import com.mine.minechat.feature.chat.message.parts.LocalMessageSurfaceVisible

// 富内容快照面：换版本/换代次时宽高比走值动画（修饰链不动、仅目标值过渡），位图未就绪持上一就绪比值防空盒。
// knownAspect = 磁盘索引真值（>0 时优先）：位图未解码前就按真高站位，冷启动首帧零跳变。
@Composable
internal fun SnapshotFace(
    payload: RichSnapshotPayload,
    language: String,
    spec: RichRenderSpec,
    onCopy: () -> Unit,
    modifier: Modifier = Modifier,
    knownAspect: Float = 0f,
) {
    val activator = LocalRichContentActivator.current
    val onActivate: (() -> Unit)? = activator?.let { invoke ->
        { invoke(RichActivationRequest(spec = spec, payload = payload)) }
    }
    val contour = MaterialTheme.shapes.large
    val raster = payload.raster as? ByteArray
    val svgPath = payload.svg != null
    var bitmapReady by remember(raster) { mutableStateOf(svgPath || RichBitmapCache.peek(raster) != null) }
    LaunchedEffect(raster) {
        if (!bitmapReady && raster != null) {
            RichBitmapCache.await(raster)
            bitmapReady = true
        }
    }
    // 持上一就绪比值（useOldImageOnUrlChange 通例）：换版卡高恒定，气泡高度零跳变；
    // 首次从未就绪才用磁盘真值（knownAspect），再没有才是 4:3 中性（首现免不了，见 RichAspectIndex）。
    var heldRatio by remember { mutableFloatStateOf(-1f) }
    val readyRatio = payload.aspectRatio.takeIf { it > 0f } ?: (4f / 3f)
    SideEffect { if (bitmapReady) heldRatio = readyRatio }
    val targetRatio = when {
        bitmapReady -> readyRatio
        heldRatio > 0f -> heldRatio
        knownAspect > 0f -> knownAspect // 真高：解码未完成也先占到位，出图只换图不改高
        else -> 4f / 3f
    }
    SideEffect {
        if (ProbeGate.ON) {
            MineLog.w(
                "RichRepro",
                "快照面: r=${raster?.size ?: -1} 就绪=$bitmapReady 持比=$heldRatio 目比=$targetRatio",
            )
        }
    }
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
        val svg = payload.svg
        if (svg != null) {
            SvgSnapshot(svg = svg, language = language, modifier = Modifier.fillMaxSize())
        } else {
            RasterSnapshot(bytes = payload.raster as? ByteArray, language = language, modifier = Modifier.fillMaxSize())
        }
        IconButton(onClick = onCopy, modifier = Modifier.align(Alignment.TopStart).padding(4.dp)) {
            Icon(
                imageVector = AppIcons.Chat_CopyOutline,
                contentDescription = stringResource(R.string.chat_rich_copy_code),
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

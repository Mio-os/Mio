package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.mine.minechat.feature.chat.message.parts.richtext.MarkdownCodeBlock
import dev.chrisbanes.haze.HazeState

/**
 * 富内容**快照卡容器**（方案 §3.4 双层结构之列表层——零活 WebView）：
 * 状态机 = Ready ⇒ 快照面（[SnapshotFace]）；**Pending/Rendering/Failed ⇒ 现状源码卡**
 * （[MarkdownCodeBlock]——流式增长照常可见〔settle 去抖 ⇒ 流式期永不 Ready〕；失败定格 = 源码正面
 * + 翻面复制，D18 降级链一字不差）。换卡（源码卡→快照卡）= 一次性结构替换，高度突变由气泡层
 * animateContentSize + 落位补偿兜（坑点 #9，验收专项归 T6/T8）。
 *
 * 请求纪律：卡组合即 `request`（幂等——settle 去抖在协调器，内容不稳定永不入队）；spec 键 =
 * 块 + 内容 + 宽（[BoxWithConstraints] 实测）+ 主题暗（M1 themeStamp = dark/light，T4 精化）。
 * **离屏不取消**（方案 §3.3：取消触发 = 删消息/重生成/切会话，归宿主 T6；滚动回位走缓存命中）。
 * [onActivate] = 激活层入口（长按快照面；T6 接线前为 null ⇒ 不露出）。
 */
@Composable
internal fun RichContentBlockCard(
    blockId: RichBlockId,
    language: String,
    code: String,
    modifier: Modifier = Modifier,
    blur: Boolean = false,
    hazeState: HazeState? = null,
    onActivate: (() -> Unit)? = null,
) {
    val coordinator = LocalRichContentCoordinator.current
    if (coordinator == null) { // 路由判定后宿主被拆的防御位：降级源码卡
        MarkdownCodeBlock(code = code, language = language, modifier = modifier, blur = blur, hazeState = hazeState)
        return
    }
    val isDark = isSystemInDarkTheme()
    BoxWithConstraints(modifier = modifier) {
        val widthPx = constraints.maxWidth.coerceAtLeast(1)
        val spec = remember(blockId, language, code, widthPx, isDark) {
            RichRenderSpec(id = blockId, language = language, source = code, widthPx = widthPx, themeStamp = if (isDark) "dark" else "light")
        }
        val state by coordinator.stateFor(blockId).collectAsState()
        LaunchedEffect(spec) { coordinator.request(spec) }
        if (state is RichBlockState.Ready) {
            SnapshotFace(
                payload = (state as RichBlockState.Ready).payload,
                language = language,
                onActivate = onActivate,
                modifier = Modifier.fillMaxWidth(),
            )
        } else {
            MarkdownCodeBlock(
                code = code,
                language = language,
                modifier = Modifier.fillMaxWidth(),
                blur = blur,
                hazeState = hazeState,
            )
        }
    }
}

/** 快照面（占位形态）：宽高比定高（D4 消异步高度）+ 长按激活。矢量/位图解码落地 = T5/T7（引擎 T4 起才有 Ready）。 */
@Composable
private fun SnapshotFace(
    payload: RichSnapshotPayload,
    language: String,
    onActivate: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val contour = MaterialTheme.shapes.large
    Box(
        modifier = modifier
            .aspectRatio(payload.aspectRatio.takeIf { it > 0f } ?: (4f / 3f))
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, contour)
            .clip(contour)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .pointerInput(onActivate) {
                detectTapGestures(onLongPress = { onActivate?.invoke() }) // 激活双入口之一（§3.4）
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = "$language snapshot ${payload.aspectRatio}",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(8.dp),
        )
    }
}

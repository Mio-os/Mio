package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.svg.SvgDecoder
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.feature.chat.R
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
 * 块 + 内容 + 宽（[BoxWithConstraints] 实测）+ 主题暗（M1 themeStamp = dark/light）。
 * **离屏不取消**（方案 §3.3：取消触发 = 删消息/重生成/切会话，归宿主 T6；滚动回位走缓存命中）。
 * 激活双入口（长按快照面 + 右上展开钮）读 [LocalRichContentActivator]（宿主 T6 装配；
 * null = 未装配 ⇒ 不露出）。
 */
@Composable
internal fun RichContentBlockCard(
    blockId: RichBlockId,
    language: String,
    code: String,
    modifier: Modifier = Modifier,
    blur: Boolean = false,
    hazeState: HazeState? = null,
) {
    val coordinator = LocalRichContentCoordinator.current
    if (coordinator == null) { // 路由判定后宿主被拆的防御位：降级源码卡
        MarkdownCodeBlock(code = code, language = language, modifier = modifier, blur = blur, hazeState = hazeState)
        return
    }
    val isDark = isSystemInDarkTheme()
    BoxWithConstraints(modifier = modifier) {
        // 桶化（T13/D8）：spec 挂桶宽不挂实宽——同桶换宽 = 缓存命中显示级缩放；快照 ≥ 实宽只缩不放
        val widthPx = renderWidthBucket(constraints.maxWidth)
        val spec = remember(blockId, language, code, widthPx, isDark) {
            RichRenderSpec(id = blockId, language = language, source = code, widthPx = widthPx, themeStamp = if (isDark) "dark" else "light")
        }
        val state by coordinator.stateFor(blockId).collectAsState()
        LaunchedEffect(spec) { coordinator.request(spec) }
        if (state is RichBlockState.Ready) {
            val payload = (state as RichBlockState.Ready).payload
            if (payload.kind == RichSnapshotPayload.Kind.Native) {
                NativeFace(
                    blocks = payload.nativeBlocks.orEmpty(),
                    language = language,
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                SnapshotFace(
                    payload = payload,
                    language = language,
                    spec = spec,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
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

/**
 * 快照面（D12）：A 类 SVG 经 coil-svg 矢量解码（无损缩放）；B 类位图字节 → BitmapFactory 直解。
 * 双入口 = 长按整面 + 右上展开钮（无障碍主入口，§3.4）；contentDescription = 语言 + 概述。
 */
@Composable
private fun SnapshotFace(
    payload: RichSnapshotPayload,
    language: String,
    spec: RichRenderSpec,
    modifier: Modifier = Modifier,
) {
    val activator = LocalRichContentActivator.current
    val onActivate: (() -> Unit)? = activator?.let { invoke ->
        { invoke(RichActivationRequest(spec = spec, payload = payload)) }
    }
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
    ) {
        val svg = payload.svg
        if (svg != null) {
            SvgSnapshot(svg = svg, language = language, modifier = Modifier.fillMaxSize())
        } else {
            RasterSnapshot(bytes = payload.raster as? ByteArray, language = language, modifier = Modifier.fillMaxSize())
        }
        if (onActivate != null) {
            val expandDescription = stringResource(R.string.chat_rich_expand)
            IconButton(
                onClick = onActivate, // 激活双入口之二：无障碍主入口（卡右上「展开」钮）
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

/**
 * ② 原生面（T11，净档）：块级树 → [RichHtmlContent] 直接组合——**内在量高**（无 aspectRatio
 * 预留）、卡内自带视图态交互（details 折叠）。**零激活入口**（无展开钮/长按）：激活层 = ③ 的
 * 活 WebView 专属，净档走 ② 的零实例验收线；内容已全量在卡，激活无增量信息。
 */
@Composable
private fun NativeFace(
    blocks: List<RichHtmlBlock>,
    language: String,
    modifier: Modifier = Modifier,
) {
    val contour = MaterialTheme.shapes.large
    Box(
        modifier = modifier
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, contour)
            .clip(contour)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(8.dp),
    ) {
        RichHtmlContent(
            blocks = blocks,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** B 类快照显示：PNG 字节 → BitmapFactory 直解（ContentScale.Fit 等比贴面；空产物静默兜白）。 */
@Composable
private fun RasterSnapshot(
    bytes: ByteArray?,
    language: String,
    modifier: Modifier = Modifier,
) {
    val bitmap = remember(bytes) { bytes?.let { BitmapFactory.decodeByteArray(it, 0, it.size) } }
    val fallback = stringResource(R.string.chat_rich_snapshot)
    if (bitmap != null) {
        Image(
            bitmap = bitmap.asImageBitmap(),
            contentDescription = "$language $fallback",
            contentScale = ContentScale.Fit,
            modifier = modifier,
        )
    } else {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = fallback,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(8.dp),
            )
        }
    }
}

/** A 类快照显示：SVG 字节 → coil-svg 矢量解码（ContentScale.Fit 等比贴面）。 */
@Composable
private fun SvgSnapshot(
    svg: String,
    language: String,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    // 独立 ImageLoader：SvgDecoder 非默认组件——remember 懒缓存（重复组合不重建）
    val loader = remember { ImageLoader.Builder(context).components { add(SvgDecoder.Factory()) }.build() }
    val request = remember(svg) {
        ImageRequest.Builder(context)
            .data(svg.toByteArray(Charsets.UTF_8))
            .decoderFactory(SvgDecoder.Factory())
            .build()
    }
    AsyncImage(
        model = request,
        imageLoader = loader,
        contentDescription = "$language ${stringResource(R.string.chat_rich_snapshot)}",
        contentScale = ContentScale.Fit,
        modifier = modifier,
    )
}

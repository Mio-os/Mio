package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.model.log.MineLog
import com.mine.minechat.feature.chat.R
import com.mine.minechat.feature.chat.message.parts.richtext.MarkdownCodeBlock
import dev.chrisbanes.haze.HazeState

/**
 * 富内容**快照卡容器**（方案 §3.4 双层结构之列表层——零活 WebView）：
 * 状态机 = Ready ⇒ 快照面（[SnapshotFace]）；**Pending/Rendering ⇒ 粘性上一版快照**（首次无快照才
 * 源码卡——流式期新代次不闪回代码文本，2026-10-11）；Failed/Idle ⇒ 源码卡（[MarkdownCodeBlock]，
 * 失败定格 = 源码正面 + 翻面复制，D18 降级链一字不差）。换卡（源码卡→快照卡）= 一次性结构替换，
 * 高度突变由气泡层 animateContentSize + 落位补偿兜（坑点 #9，验收专项归 T6/T8）。
 *
 * 请求纪律：卡组合即 `request`（幂等——settle 去抖在协调器，内容不稳定永不入队）；spec 键 =
 * 块 + 内容 + 宽（[BoxWithConstraints] 实测）+ 主题暗（M1 themeStamp = dark/light）。
 * **离屏不取消**（方案 §3.3：取消触发 = 删消息/重生成/切会话，归宿主 T6；滚动回位走缓存命中）。
 * 激活双入口（长按快照面 + 右上展开钮）读 [LocalRichContentActivator]（宿主 T6 装配；
 * null = 未装配 ⇒ 不露出）。
 *
 * 2026-10-12 卡顿取证埋点触发 300 行硬门 ⇒ 三种**面**（[NativeFace]/[RasterSnapshot]/[SvgSnapshot]）
 * 平移至 `RichSnapshotFaces.kt`；本文件只留「请求纪律 + 粘性面 + 分派 + [SnapshotFace] 壳」。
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
        // TODO(debug) 复现诊断（结案后移除）：入队一行（per spec 一次）+ 状态转移一行（Failed 带原因——三条症状归因主证）
        LaunchedEffect(blockId) {
            coordinator.stateFor(blockId).collect { st ->
                val detail = (st as? RichBlockState.Failed)?.let { "(${it.reason})" } ?: ""
                MineLog.w("RichRepro", "状态: ${blockId.key} → ${st::class.simpleName}$detail")
            }
        }
        // 首渲成型信号（2026-10-11）：本块属流式生成中的消息 ⇒ 挂起首渲——settle 去抖是弱代理
        // （模型块间停顿 > 窗口即泄半成品渲染，真机实证 3 秒渲 6 版），流结束（Done → generating
        // 翻 false → 本键变更）才一次性渲完整块。挂起期源码卡照常显示（粘性面同理兜旧快照）。
        val streaming = LocalRichStreamingMessageId.current == blockId.messageId
        LaunchedEffect(spec, streaming) {
            if (streaming) return@LaunchedEffect
            MineLog.w("RichRepro", "入队: ${blockId.key} lang=$language len=${code.length} w=$widthPx rev=${spec.revision.hashCode()}")
            coordinator.request(spec)
        }
        // 粘性快照面（2026-10-11 闪面根治）：流式期新代次到访（Pending/Rendering）不回落源码卡——
        // 保持上一版快照直至新代次落定（Ready 原子换图；Failed/Idle 仍按 D18 定格源码正面）。
        // 协调器契约不动：Pending 语义照旧是「已排队/去抖中」（isIdle 释放判据依赖它），粘性只在显示端。
        val sticky = remember(blockId) { StickyFace() }
        val livePayload = (state as? RichBlockState.Ready)?.payload
        if (livePayload != null) sticky.payload = livePayload
        when (state) {
            is RichBlockState.Failed, RichBlockState.Idle -> sticky.payload = null
            else -> Unit
        }
        val facePayload = livePayload ?: sticky.payload
        // 左上复制钮（2026-10-11 用户裁定）：快照面 = 图像，块源码在面内零可达——复制的 code 取自
        // 显示层变换后的 parts（渲染管线同源；皮不落库但块源码在卡即所得），静默复制对齐房规
        val context = LocalContext.current
        val onCopyCode: () -> Unit = {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("code", code))
        }
        if (facePayload != null) {
            val payload = facePayload
            if (payload.kind == RichSnapshotPayload.Kind.Native) {
                NativeFace(
                    blocks = payload.nativeBlocks.orEmpty(),
                    language = language,
                    onCopy = onCopyCode,
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                SnapshotFace(
                    payload = payload,
                    language = language,
                    spec = spec,
                    onCopy = onCopyCode,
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

/** 粘性面持有器（非 Compose 态：Ready 值已由订阅态覆盖，stale 段无需触发重组；同 DisplaySkin.LastShown 模式）。 */
private class StickyFace {
    var payload: RichSnapshotPayload? = null
}

/**
 * 快照面（D12）：A 类 SVG 经 coil-svg 矢量解码（无损缩放）；B 类位图字节 → BitmapFactory 直解。
 * 双入口 = 长按整面 + 右上展开钮（无障碍主入口，§3.4）；左上复制钮 = 块源码直达（图像面内不可选）；
 * contentDescription = 语言 + 概述。
 */
@Composable
private fun SnapshotFace(
    payload: RichSnapshotPayload,
    language: String,
    spec: RichRenderSpec,
    onCopy: () -> Unit,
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

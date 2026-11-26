package com.mine.mio.feature.chat.message.parts.richtext.richcontent

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.border
import com.mine.mio.core.designsystem.theme.LocalDarkMode
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.designsystem.theme.style.SchemeColorSlot
import com.mine.mio.core.designsystem.theme.style.solidStyle
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.model.log.ProbeGate
import com.mine.mio.core.contentui.render.LocalMessageSurfaceVisible
import com.mine.mio.core.contentui.render.MarkdownCodeBlock
import dev.chrisbanes.haze.HazeState

// 富内容快照卡容器（列表层，零活 WebView）：Ready ⇒ 快照面；Pending/Rendering ⇒ 粘性上一版快照；
// 首次无快照 ⇒ 中性占位面；Failed/流式挂起 ⇒ 源码卡。卡组合即 request（幂等，去抖在协调器）。
@Composable
internal fun RichContentBlockCard(
    blockId: RichBlockId,
    language: String,
    code: String,
    modifier: Modifier = Modifier,
    hazeState: HazeState? = null,
) {
    val coordinator = LocalRichContentCoordinator.current
    if (coordinator == null) { // 路由判定后宿主被拆的防御位：降级源码卡
        MarkdownCodeBlock(code = code, language = language, modifier = modifier, hazeState = hazeState)
        return
    }
    val isDark = LocalDarkMode.current
    val variables = MermaidThemeVariables.from(MaterialTheme.colorScheme, isDark)
    val themeSnapshot = remember(isDark, variables) { RichThemeSnapshot(MermaidThemeVariables.themeName(isDark), variables) }
    BoxWithConstraints(modifier = modifier) {
        // 桶化：spec 挂桶宽不挂实宽——同桶换宽 = 缓存命中显示级缩放；快照 ≥ 实宽只缩不放
        val widthPx = renderWidthBucket(constraints.maxWidth)
        val spec = remember(blockId, language, code, widthPx, themeSnapshot) {
            RichRenderSpec(id = blockId, language = language, source = code, widthPx = widthPx,
                themeStamp = themeSnapshot.stamp, themeSnapshot = themeSnapshot)
        }
        // 首帧真高：磁盘索引内存快照（纯内存读，零 IO）——位图/Ready 都还没到时先按真高占位，
        // 杜绝「4:3 假矮 → 真高硬切」的整块掉落（冷启动唯一跳动源）。
        // 刻意不 remember：索引由装载点 seedAspects 保证先于写屏就绪，后续 put 的发布也能被重组合读到。
        val knownAspect = RichAspectIndex.aspectFor(spec.language, spec.sourceHash) ?: 0f
        val observedState by coordinator.stateFor(blockId).collectAsState()
        val state = if (coordinator.isCurrent(spec)) observedState else RichBlockState.Pending
        androidx.compose.runtime.DisposableEffect(coordinator, blockId) {
            val lease = coordinator.retain(blockId)
            onDispose { lease.close() }
        }
        // 首渲成型信号：流式消息挂起首渲，流结束才一次性渲完整块；挂起期照常显示源码卡。
        // 刚从流式切到结束时让位一个收尾窗，避免首次冷启 WebView 与操作栏/统计栏入场动画争抢主线程帧预算。
        val streaming = LocalRichStreamingMessageId.current == blockId.messageId
        var seenStreaming by remember(blockId) { mutableStateOf(streaming) }
        if (streaming && !seenStreaming) seenStreaming = true
        LaunchedEffect(blockId) {
            if (!ProbeGate.ON) return@LaunchedEffect
            coordinator.stateFor(blockId).collect { st ->
                val detail = (st as? RichBlockState.Failed)?.let { "(${it.reason})" } ?: ""
                MineLog.w("RichRepro", "状态: ${blockId.key} → ${st::class.simpleName}$detail")
            }
        }
        LaunchedEffect(spec, streaming) {
            if (streaming) return@LaunchedEffect
            if (seenStreaming) {
                delay(PostStreamMermaidGraceMs)
                seenStreaming = false
            }
            if (ProbeGate.ON) {
                MineLog.w("RichRepro", "入队: ${blockId.key} lang=$language len=${code.length} w=$widthPx rev=${spec.revision.hashCode()}")
            }
            coordinator.request(spec)
        }
        // 粘性快照面：新代次 Pending/Rendering 不回落源码卡，持上一版快照直至新代次落定
        //（Ready 原子换图；Failed/Idle 仍定格源码正面）。粘性只在显示端，协调器 Pending 语义不动。
        val sticky = remember(blockId) { StickyFace() }
        val livePayload = (state as? RichBlockState.Ready)?.payload
        if (livePayload != null) sticky.payload = livePayload
        when (state) {
            is RichBlockState.Failed, RichBlockState.Idle -> sticky.payload = null
            else -> Unit
        }
        val facePayload = livePayload ?: sticky.payload
        // 取证网：每帧卡面分支 + 三态真值；只在探针开启时打（滚动热路径零分配）。
        SideEffect {
            if (ProbeGate.ON) {
                val face = when {
                    facePayload != null -> "快照"
                    state is RichBlockState.Failed || streaming -> "源码"
                    else -> "挂起"
                }
                MineLog.w(
                    "RichRepro",
                    "卡面: $face live=${livePayload != null} 粘=${sticky.payload != null} 态=${state::class.simpleName}",
                )
            }
        }
        // 左上复制钮：快照面是图像、块源码零可达，复制取卡内 code（渲染管线同源）
        val context = LocalContext.current
        val onCopyCode: () -> Unit = {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("code", code))
        }
        if (facePayload != null) {
            SnapshotFace(
                payload = facePayload,
                language = language,
                spec = spec,
                onCopy = onCopyCode,
                modifier = Modifier.fillMaxWidth(),
            )
        } else if (state is RichBlockState.Failed || streaming) {
            // 失败定格 = 源码正面（D18 降级链不动）；流式挂起 = 直播代码（模型正在敲的字要可见）
            MarkdownCodeBlock(
                code = code,
                language = language,
                modifier = Modifier.fillMaxWidth(),
                hazeState = hazeState,
            )
        } else {
            // 首渲在飞（无粘性快照）= 中性占位面，源码文本不闪；Ready 原子换图。
            // 占位高优先用真值（见 knownAspect）：位图到达只换图不改高，气泡高度零跳变。
            RichPendingFace(language = language, aspectRatio = knownAspect, modifier = Modifier.fillMaxWidth())
        }
    }
}

// 粘性面持有器（非 Compose 态：stale 段无需触发重组）。
private class StickyFace {
    var payload: RichSnapshotPayload? = null
}

// 换图宽高比过渡时长（快照面比值动画时长）。
internal const val RichRatioSwapMillis = 220

// 流式刚结束到拉起首个 Mermaid 渲染前的让位窗：避开操作栏/统计栏入场动画（~220ms）与尾段结算帧。
private const val PostStreamMermaidGraceMs = 350L

// 中性占位面：首渲在飞时的安静面——与 SnapshotFace 同壳 + 居中语言徽标。
// aspectRatio > 0 = 磁盘索引真高（首现已知尺寸 ⇒ Ready 落地只换图不改高）；
// 否则 4:3 缺省（该源码从未渲染过，无真值可用——唯一还剩跳变的现场）。
// ⚠ 高度差不由气泡层 animateContentSize 摊平（BubbleParts 外壳零动画，2026-11-08 空白根治）：
// 所以占位高必须一开始就准，靠动画兜不住。
@Composable
private fun RichPendingFace(language: String, aspectRatio: Float, modifier: Modifier = Modifier) {
    val contour = MaterialTheme.shapes.large
    // 富内容面：描边保持裸 border、填充走 surface 收口；自绘面故单独读「显示消息气泡」门
    val visible = LocalMessageSurfaceVisible.current
    Box(
        modifier = modifier
            .aspectRatio(aspectRatio.takeIf { it > 0f } ?: (4f / 3f))
            .then(if (visible) Modifier.border(1.dp, MaterialTheme.colorScheme.outlineVariant, contour) else Modifier)
            .clip(contour)
            .then(if (visible) Modifier.surface(solidStyle(SchemeColorSlot.SurfaceContainer), contour) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = language,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.textColors.secondary,
        )
    }
}

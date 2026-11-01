package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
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
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.model.log.MineLog
import com.mine.minechat.core.model.log.ProbeGate
import com.mine.minechat.feature.chat.R
import com.mine.minechat.feature.chat.message.parts.LocalMessageSurfaceVisible
import com.mine.minechat.feature.chat.message.parts.richtext.MarkdownCodeBlock
import dev.chrisbanes.haze.HazeState

/**
 * 富内容**快照卡容器**（方案 §3.4 双层结构之列表层——零活 WebView）：
 * Ready ⇒ 快照面；Pending/Rendering ⇒ 粘性上一版快照；首次无快照 ⇒ 中性占位面；
 * Failed ⇒ 源码卡（D18 降级链）；流式挂起 ⇒ 源码卡。换卡高度突变由气泡层 animateContentSize 兜。
 *
 * 请求纪律：卡组合即 `request`（幂等，去抖在协调器）；spec 键 = 块 + 内容 + 宽（[BoxWithConstraints] 实测）+ 主题暗。
 * 离屏不取消（取消归宿主 T6，滚动回位走缓存命中）；激活双入口读 [LocalRichContentActivator]。
 *
 * 卡顿取证埋点触发 300 行硬门 ⇒ **面**（[RasterSnapshot]/[SvgSnapshot]）平移至 `RichSnapshotFaces.kt`。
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
            if (!ProbeGate.ON) return@LaunchedEffect
            coordinator.stateFor(blockId).collect { st ->
                val detail = (st as? RichBlockState.Failed)?.let { "(${it.reason})" } ?: ""
                MineLog.w("RichRepro", "状态: ${blockId.key} → ${st::class.simpleName}$detail")
            }
        }
        // 首渲成型信号：流式消息挂起首渲，流结束才一次性渲完整块（去抖是弱代理）；挂起期照常显示源码卡。
        val streaming = LocalRichStreamingMessageId.current == blockId.messageId
        LaunchedEffect(spec, streaming) {
            if (streaming) return@LaunchedEffect
            if (ProbeGate.ON) {
                MineLog.w("RichRepro", "入队: ${blockId.key} lang=$language len=${code.length} w=$widthPx rev=${spec.revision.hashCode()}")
            }
            coordinator.request(spec)
        }
        // 粘性快照面：同 blockId 新代次到访（Pending/Rendering）不回落源码卡——
        // 保持上一版快照直至新代次落定（Ready 原子换图；Failed/Idle 仍按 D18 定格源码正面）。
        // 协调器契约不动：Pending 语义照旧是「已排队/去抖中」（isIdle 释放判据依赖它），粘性只在显示端。
        // 治C 夜十：sticky 回归只按
        // blockId 键——换版本**持旧图**直至新图落定 ⇒ 卡高恒 3648、气泡高度零跳变；代价 = 旧图与新文
        // 同框约一拍（引擎重渲 ~150ms），内容级轻微重叠远轻于「684 掉档 → +2964 动画爬回 700ms」的
        // 高度级闪（夜四~夜九按 spec 键断桥的教训：掉档链从断桥处生长）。
        val sticky = remember(blockId) { StickyFace() }
        val livePayload = (state as? RichBlockState.Ready)?.payload
        if (livePayload != null) sticky.payload = livePayload
        when (state) {
            is RichBlockState.Failed, RichBlockState.Idle -> sticky.payload = null
            else -> Unit
        }
        val facePayload = livePayload ?: sticky.payload
        // TODO(debug) 取证网（结案后删）：每帧卡面分支 + 三态真值。——**只在探针开启时打**，
        // 否则每次重组都要拼字符串（滚动热路径分配）；组合期副作用也挪到 SideEffect。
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
        // 左上复制钮：快照面 = 图像，块源码在面内零可达——复制的 code 取自
        // 显示层变换后的 parts（渲染管线同源；皮不落库但块源码在卡即所得），静默复制对齐房规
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
                blur = blur,
                hazeState = hazeState,
            )
        } else {
            // 治B：首渲在飞（Idle/Pending/Rendering 无粘性快照）= 中性占位面，
            // 源码文本不再闪（真机定罪 17631 字代码卡亮 57-90ms）；Ready 原子换图。
            RichPendingFace(language = language, modifier = Modifier.fillMaxWidth())
        }
    }
}

/** 粘性面持有器（非 Compose 态：Ready 值已由订阅态覆盖，stale 段无需触发重组；同 DisplaySkin.LastShown 模式）。 */
private class StickyFace {
    var payload: RichSnapshotPayload? = null
}

/** 换图宽高比过渡时长（§3.9 预算内：典型比值跳变 ≤~300px ⇒ ~1.4px/帧@120Hz）。 */
private const val RichRatioSwapMillis = 220

/**
 * 中性占位面：首渲在飞时的安静面——与 [SnapshotFace] 同壳（轮廓/描边/
 * 底色）+ 4:3 缺省比（**取 SnapshotFace 的兜底同值**，未知真实比例时的最短跳变路径）+ 居中语言徽标。
 * 替代源码卡作 Idle/Pending 的首屏面：免 17631 字代码文本闪 57-90ms（真机探针定罪）；Ready 落地
 * 原子换图，高度差由气泡层 animateContentSize 摊平（反一帧暴增纪律 §3.9）。零动画零 IO——纯静态壳。
 */
@Composable
private fun RichPendingFace(language: String, modifier: Modifier = Modifier) {
    val contour = MaterialTheme.shapes.large
    // 富内容面不走 surfaceStylePack 收口（裸 border/background），故在此单独读「显示消息气泡」门
    val visible = LocalMessageSurfaceVisible.current
    Box(
        modifier = modifier
            .aspectRatio(4f / 3f)
            .then(if (visible) Modifier.border(1.dp, MaterialTheme.colorScheme.outlineVariant, contour) else Modifier)
            .clip(contour)
            .then(if (visible) Modifier.background(MaterialTheme.colorScheme.surfaceContainer) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = language,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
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
    // 高度动画纪律：换版本/换代次时粘性旧图 → 新图，宽高比 A→B 若
    // 瞬跳则与文本 Surface 的尺寸动画叠加出「先超出终值再回落」（真机右切复现）。比值改**值动画**：
    // 修饰链不动、仅目标值过渡，形状按帧重测——无 animateContentSize 在形状节点之上的圆角裁切坑。
    // 夜四·「全屏空盒」定罪：peek 未命中 ⇒ 位图解码在飞（47-73ms）期间盒子不得预张终值高度
    // （3648px 空盒 = 占满整屏无内容 = 用户「全屏空气泡」一帧定罪）。比值目标 = 位图就绪 ? 真实
    // 比 : 4:3 中性——位图落地即由比值动画平滑长到终值（与冷启动占位→图同路；SVG 路径无位图
    // 窥视，比值照旧走元数据）。
    val raster = payload.raster as? ByteArray
    val svgPath = payload.svg != null
    var bitmapReady by remember(raster) { mutableStateOf(svgPath || RichBitmapCache.peek(raster) != null) }
    LaunchedEffect(raster) {
        if (!bitmapReady && raster != null) {
            RichBitmapCache.await(raster)
            bitmapReady = true
        }
    }
    // 夜四→夜十：peek 未命中不再回落 4:3（684 掉档 → 文本+684 → 容器把 +2964 当增量动画播
    // ~700ms，真机曲线定罪）。改**持上一就绪比值**（业界通例 useOldImageOnUrlChange：旧图在位、
    // 盒子恒旧比值，新位图落地平滑过渡新比值）——换版卡高恒 3648，气泡高度零跳变。首次组合从未
    // 就绪过（无旧比值）才用 4:3 中性（夜四「全屏空盒」防线仍守：盒里无图不高张）。
    var heldRatio by remember { mutableFloatStateOf(-1f) } // -1 = 本卡从未就绪过
    val readyRatio = payload.aspectRatio.takeIf { it > 0f } ?: (4f / 3f)
    // 组合期不写状态（P1-6）：就绪比值记到 SideEffect；当帧 target 直接取 readyRatio，视觉不变。
    SideEffect { if (bitmapReady) heldRatio = readyRatio }
    val targetRatio = when {
        bitmapReady -> readyRatio
        heldRatio > 0f -> heldRatio
        else -> 4f / 3f
    }
    // TODO(debug) 取证网（结案后删）：快照面三态（仅探针开启时打，且不占组合期）。
    SideEffect {
        if (ProbeGate.ON) {
            MineLog.w(
                "RichRepro",
                "快照面: r=${raster?.size ?: -1} 就绪=$bitmapReady 持比=$heldRatio 目比=$targetRatio",
            )
        }
    }
    val ratio by animateFloatAsState(targetValue = targetRatio, animationSpec = tween(RichRatioSwapMillis), label = "richRatio")
    // 富内容面不走 surfaceStylePack 收口（裸 border/background），故在此单独读「显示消息气泡」门
    val surfaceVisible = LocalMessageSurfaceVisible.current
    // TODO(debug) 复现诊断（结案后移除）：换版本期卡片高度逐帧轨迹（比值动画是否在跑）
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
            .then(if (surfaceVisible) Modifier.border(1.dp, MaterialTheme.colorScheme.outlineVariant, contour) else Modifier)
            .clip(contour)
            .then(if (surfaceVisible) Modifier.background(MaterialTheme.colorScheme.surfaceContainer) else Modifier)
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

package com.mine.minechat.feature.chat.composer

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.component.BrandIcon
import com.mine.minechat.core.designsystem.component.LocalHomeZoomAnchor
import com.mine.minechat.core.designsystem.component.ShortDoubleTapGestureLayer
import com.mine.minechat.core.designsystem.component.rememberVibrator
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.feature.chat.R

// 左下模型图标尺寸（在 32dp 透明热区内居中，四周各留 4dp —— 图标中心与右侧发送按钮同轴）
private val modelBrandIconSize = 24.dp
// 胶囊单击/双击的震动时长（毫秒；对齐设置页滑块 SwipeHapticMs）
private const val pillHapticMs = 30L

/**
 * 输入栏底部按钮行（自 ComposerBar 拆出）：模型图标（左）+ 装饰胶囊热区（中）+ 发送/停止（右）。
 * 居中胶囊是主页缩放转场的锚点报告端（2026-09-21 用户拍板：拆共享元素飞行改整页缩放——
 * 胶囊中心经 onGloballyPositioned 上报 [LocalHomeZoomAnchor]，app 壳以此为聊天页收拢 /
 * 主页长出的缩放焦点）。面视觉（白线把手 + 生成周期呼吸/旋转四色描边）仍在胶囊节点自绘
 * （[drawDecorPillFace]），随整页变换一同缩放；气泡层只余挖 1dp 格线环（[drawDecorPillHole]）。
 * 2026-09-26 ④ B批拆包：三颗按钮各拆一件——[ComposerModelIconButton] / [ComposerDecorPill]（含
 * 生成周期动画基建与锚点上报）/ [ComposerSendStopButton]；主件只留 Box 三槽编排（有效 98 → ~34）。
 *
 * @param onAttachTap 单击胶囊（内部已震动反馈）→ 外层弹出附件面板
 * @param onPillDoubleClick 双击胶囊 → 主页（app 壳接线 HomeRoute）
 */
@Composable
internal fun ComposerBottomRow(
    modelName: String,
    onModelClick: () -> Unit,
    onAttachTap: () -> Unit,
    onPillDoubleClick: () -> Unit,
    onPillLongClick: () -> Unit,
    messageAnimation: Boolean,
    generating: Boolean,
    awaitingFirstToken: Boolean,
    /** 发送按钮上下文环数据（null = 不画；生成中按钮自行隐藏，见 [ContextRingOverlay]）。 */
    contextRing: ContextRingData? = null,
    onSendClick: () -> Unit,
    onCancelGenerate: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = ComposerDimens.barMargin)
            .height(ComposerDimens.buttonSize),
    ) {
        ComposerModelIconButton(
            modelName = modelName, onModelClick = onModelClick,
            modifier = Modifier.align(Alignment.CenterStart),
        )
        ComposerDecorPill(
            onAttachTap = onAttachTap, onPillDoubleClick = onPillDoubleClick, onPillLongClick = onPillLongClick,
            messageAnimation = messageAnimation, generating = generating, awaitingFirstToken = awaitingFirstToken,
            modifier = Modifier.align(Alignment.Center),
        )
        ComposerSendStopButton(
            generating = generating,
            contextRing = contextRing,
            onSendClick = onSendClick,
            onCancelGenerate = onCancelGenerate,
            modifier = Modifier.align(Alignment.CenterEnd),
        )
    }
}

/**
 * 模型图标按钮（2026-09-26 ④ B批拆包自 [ComposerBottomRow]）：左下（点击切换模型；无模型时回退通用模型图标）。
 * 无底盘（2026-09-24 用户拍板删圆盘）：盘面透明，只留 32dp 圆形热区 —— 尺寸 / 内缩 / 居中
 * 一律不动，图标中心仍在气泡内左侧 31dp（屏左 46dp），与右侧 32dp 发送按钮左右对称；
 * 涟漪与 M3 48dp 最小交互区由 Surface 保留（换裸 clickable 会一并丢掉）
 */
@Composable
private fun ComposerModelIconButton(
    modelName: String,
    onModelClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onModelClick,
        modifier = modifier.size(ComposerDimens.buttonSize),
        shape = CircleShape,
        color = Color.Transparent,
    ) {
        Box(contentAlignment = Alignment.Center) {
            if (modelName.isBlank()) {
                Icon(
                    imageVector = AppIcons.Settings_Model,
                    contentDescription = stringResource(R.string.chat_select_model),
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(modelBrandIconSize),
                )
            } else {
                BrandIcon(
                    name = modelName,
                    contentDescription = stringResource(R.string.chat_select_model),
                    modifier = Modifier.size(modelBrandIconSize),
                )
            }
        }
    }
}

/**
 * 装饰胶囊热区 + 面视觉（2026-09-26 ④ B批拆包自 [ComposerBottomRow]，生成周期动画基建随迁）：
 * 透明点击层（200ms 双击窗口）+ 面视觉自绘（白线把手/四色描边动画）；
 * 挖格线环仍在外层气泡 drawWithContent（见 [drawDecorPillHole]），此处不画背景。
 * 锚点报告挂在 size 之后：bounds = 整胶囊，中心即缩放焦点（缩放为 graphicsLayer 纯变换
 * 不触发重布局 → 锚点天然冻结在手势必现时刻，键盘收展等真实布局变化才重报）
 */
@Composable
private fun ComposerDecorPill(
    onAttachTap: () -> Unit,
    onPillDoubleClick: () -> Unit,
    onPillLongClick: () -> Unit,
    messageAnimation: Boolean,
    generating: Boolean,
    awaitingFirstToken: Boolean,
    modifier: Modifier = Modifier,
) {
    val vibrate = rememberVibrator()
    // 主页缩放锚点（designsystem 公共层桥上报 app 壳；@Preview 等未 provide 时 null → 壳侧回退默认锚点）
    val homeAnchor = LocalHomeZoomAnchor.current
    // 生成周期动态动画（自 ComposerBar 下移，随胶囊面走）：等待期呼吸闪烁（0.15↔1 · 2s 循环）、
    // 接收期旋转（2s/圈）。idle 不画，transition 空闲也转、开销可忽略
    val pillTransition = rememberInfiniteTransition(label = "pill-border")
    val pulseAlpha by pillTransition.animateFloat(
        initialValue = 0.15f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1000, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "pill-pulse",
    )
    val spinDeg by pillTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(2000, easing = LinearEasing), RepeatMode.Restart),
        label = "pill-spin",
    )
    ShortDoubleTapGestureLayer(
        onTap = { vibrate(pillHapticMs); onAttachTap() },
        onDoubleTap = { vibrate(pillHapticMs); onPillDoubleClick() },
        onLongPress = { onPillLongClick() },
        modifier = modifier
            .size(width = ComposerDimens.pillWidth, height = ComposerDimens.buttonSize)
            // Container Transform（2026-10-23）：报整块矩形（bounds+圆角的 morph 起点），不再只报中心
            .onGloballyPositioned { homeAnchor?.pillRect = it.boundsInRoot() },
        content = {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .drawBehind {
                        drawDecorPillFace(
                            messageAnimation = messageAnimation,
                            generating = generating,
                            awaitingFirstToken = awaitingFirstToken,
                            pulseAlpha = pulseAlpha,
                            spinDeg = spinDeg,
                        )
                    },
            )
        },
    )
}

/**
 * 发送/停止按钮（2026-09-26 ④ B批拆包自 [ComposerBottomRow]）：右下（灰圆外壳 + 内芯 SendStopIcon
 * 箭头↔方块旋转交叉淡入淡出，点击取消生成；2026-09-19 点阵圆环 SendDotRingIcon 试验版已按用户明令删除，
 * 本按钮恢复旧版原样）。
 *
 * 2026-10-22：圆内缘新增 1dp 上下文环（[ContextRingOverlay]，不放大 32dp 按钮）——空闲显示，
 * 生成中（停止态）隐藏。
 */
@Composable
private fun ComposerSendStopButton(
    generating: Boolean,
    contextRing: ContextRingData?,
    onSendClick: () -> Unit,
    onCancelGenerate: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val sendStopLabel = stringResource(if (generating) R.string.chat_stop else R.string.chat_send)
    Surface(
        onClick = if (generating) onCancelGenerate else onSendClick,
        modifier = modifier
            .size(ComposerDimens.buttonSize)
            .semantics { contentDescription = sendStopLabel },
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            SendStopIcon(generating = generating)
            if (!generating && contextRing != null) {
                ContextRingOverlay(data = contextRing, modifier = Modifier.matchParentSize())
            }
        }
    }
}

@Preview(showBackground = true, widthDp = 400)
@Composable
private fun ComposerBottomRowPreview() {
    MineChatTheme {
        ComposerBottomRow(
            modelName = "",
            onModelClick = {},
            onAttachTap = {},
            onPillDoubleClick = {},
            onPillLongClick = {},
            messageAnimation = false,
            generating = false,
            awaitingFirstToken = false,
            onSendClick = {},
            onCancelGenerate = {},
        )
    }
}

/** 上下文环预览：输入 50% + 输出 10%（默认 262000 窗口），验证三段色与圆头端点。 */
@Preview(showBackground = true, widthDp = 400)
@Composable
private fun ComposerBottomRowContextRingPreview() {
    MineChatTheme {
        ComposerBottomRow(
            modelName = "GPT-4o",
            onModelClick = {},
            onAttachTap = {},
            onPillDoubleClick = {},
            onPillLongClick = {},
            messageAnimation = false,
            generating = false,
            awaitingFirstToken = false,
            contextRing = ContextRingData(inputTokens = 131_000, outputTokens = 26_200, windowTokens = 262_000),
            onSendClick = {},
            onCancelGenerate = {},
        )
    }
}

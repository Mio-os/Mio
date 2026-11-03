package com.mine.minechat.feature.chat.composer

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.component.BrandIconType
import com.mine.minechat.core.designsystem.component.EntityIcon
import com.mine.minechat.core.designsystem.component.EntityIconStyle
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.feature.chat.R
import com.mine.minechat.feature.chat.voice.VoiceInputState
import kotlinx.coroutines.flow.StateFlow

// 左下模型图标尺寸（在 32dp 透明热区内居中，四周各留 4dp —— 图标中心与右侧发送按钮同轴）
private val modelBrandIconSize = 24.dp

/**
 * 输入栏底部按钮行（自 ComposerBar 拆出）：模型图标（左）+ 装饰胶囊热区（中）+ 发送/停止（右）。
 * 居中胶囊是主页缩放转场的锚点报告端（用户拍板：拆共享元素飞行改整页缩放——
 * 胶囊中心经 onGloballyPositioned 上报 [LocalHomeZoomAnchor]，app 壳以此为聊天页收拢 /
 * 主页长出的缩放焦点）。面视觉（白线把手 + 生成周期呼吸/旋转四色描边）仍在胶囊节点自绘
 * （[drawDecorPillFace]），随整页变换一同缩放；气泡层只余挖 1dp 格线环（[drawDecorPillHole]）
 * 与叠在缝上的上下文环。
 * ④ B批拆包：三颗按钮各拆一件——[ComposerModelIconButton] / [ComposerDecorPill]（含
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
    onPillLongPressEnd: () -> Unit,
    messageAnimation: Boolean,
    generating: Boolean,
    awaitingFirstToken: Boolean,
    onSendClick: () -> Unit,
    onCancelGenerate: () -> Unit,
    /** 语音输入状态/响度（null = 不启用语音；录音期胶囊显示波形）。 */
    voiceState: StateFlow<VoiceInputState>? = null,
    pillAmplitude: StateFlow<Float>? = null,
    /** 生成中且草稿非空 = 可插话（steer 按钮只在此时出现）。 */
    canSteer: Boolean = false,
    /** true = 有可撤回的插话 ⇒ 按钮显示「↓ 取消插话」。 */
    steerUndoable: Boolean = false,
    onSteerClick: () -> Unit = {},
    onUndoSteer: () -> Unit = {},
    onQueueNextTurn: () -> Unit = {},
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
            onPillLongPressEnd = onPillLongPressEnd,
            messageAnimation = messageAnimation, generating = generating, awaitingFirstToken = awaitingFirstToken,
            voiceState = voiceState, pillAmplitude = pillAmplitude,
            modifier = Modifier.align(Alignment.Center),
        )
        Row(
            modifier = Modifier.align(Alignment.CenterEnd),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (generating && canSteer) {
                ComposerSteerButton(
                    undoable = steerUndoable,
                    onSteer = onSteerClick,
                    onUndoSteer = onUndoSteer,
                    onQueueNextTurn = onQueueNextTurn,
                )
            }
            ComposerSendStopButton(
                generating = generating,
                onSendClick = onSendClick,
                onCancelGenerate = onCancelGenerate,
            )
        }
    }
}

/**
 * 生成中的「插话」按钮（steer）：只在 `generating && 草稿非空` 时出现在停止键左侧。
 * 实现见 [ComposerSteerButton]（已拆出本文件守 300 硬门）。
 */

/**
 * 模型图标按钮：左下（点击切换模型；无模型时回退通用模型图标）。
 * 无底盘：盘面透明，只留 32dp 圆形热区 —— 尺寸 / 内缩 / 居中
 * 一律不动，图标中心在气泡内左侧 28dp，
 * 与右侧 32dp 发送按钮左右对称；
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
                EntityIcon(
                    name = modelName,
                    type = BrandIconType.Model,
                    contentDescription = stringResource(R.string.chat_select_model),
                    style = EntityIconStyle(
                        size = modelBrandIconSize,
                        contentSize = modelBrandIconSize,
                    ),
                )
            }
        }
    }
}

/**
 * 装饰胶囊热区已拆独立件 [ComposerDecorPill]（ComposerPillButton.kt，
 * 2026-11-04 为守 300 硬门；含生成周期动画基建、锚点上报与语音波形接线）。
 */

/**
 * 发送/停止按钮：右下（灰圆外壳 + 内芯 SendStopIcon
 * 箭头↔方块旋转交叉淡入淡出，点击取消生成；点阵圆环 SendDotRingIcon 试验版已按用户明令删除，
 * 本按钮恢复旧版原样）。
 *
 * 曾在此圆内缘叠 1dp 上下文环；**用户拍板迁走**（圆周长太小、贴着箭头别扭）——
 * 环改画在输入栏胶囊外沿那条 1dp 缝上（见 [drawPillContextRing]），本按钮恢复干净圆面。
 */
@Composable
private fun ComposerSendStopButton(
    generating: Boolean,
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
            onPillLongPressEnd = {},
            messageAnimation = false,
            generating = false,
            awaitingFirstToken = false,
            onSendClick = {},
            onCancelGenerate = {},
        )
    }
}

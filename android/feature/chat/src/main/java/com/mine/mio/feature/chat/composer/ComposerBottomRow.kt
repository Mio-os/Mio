package com.mine.mio.feature.chat.composer

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.contextRingColors
import com.mine.mio.core.designsystem.theme.style.LocalComposerSupportsPillCutout
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.feature.chat.R
import kotlinx.coroutines.flow.StateFlow

// 输入栏底部按钮行：模型 chip（左）+ 胶囊和附件菜单（中）+ 发送/停止（右）。
// 当宿主 ComposerChrome 声明 LocalComposerSupportsPillCutout=true（已开启离屏层）时，
// 在本行同级绘制 1dp 装饰胶囊挖格线与上下文环；自定义硬框壳自动关闭挖孔防击穿。
@Composable
internal fun ComposerBottomRow(
    modelChip: @Composable () -> Unit,
    // 胶囊单击 = 附件短 sheet
    onAttachTap: () -> Unit,
    onPillDoubleClick: () -> Unit,
    // 长按开录，松手停止并识别。
    onPillVoiceStart: () -> Unit,
    onPillVoiceEnd: () -> Unit,
    messageAnimation: Boolean,
    generating: Boolean,
    awaitingFirstToken: Boolean,
    attachmentMenu: @Composable () -> Unit,
    onSendClick: () -> Unit,
    onCancelGenerate: () -> Unit,
    // 语音输入状态/响度（null = 不启用语音；录音期胶囊画波形）。
    voiceState: StateFlow<com.mine.mio.core.audio.VoiceInputState>? = null,
    pillAmplitude: StateFlow<Float>? = null,
    // 输入框有内容（草稿或附件）：有内容即可发送，生成中同样的键用于入队。
    canSend: Boolean = false,
    // 上下文环动画态；null = 不画（生成中让位 / 窗口未知）。
    contextRing: ContextRingState? = null,
    // 吸收输入框下缝与气泡底边距：视觉位置与总高不变，把居中胶囊纵向热区扩至 ~47dp
    topInset: Dp = 0.dp,
    bottomInset: Dp = 0.dp,
    modifier: Modifier = Modifier,
) {
    val ringColors = contextRingColors()
    val supportsPillCutout = LocalComposerSupportsPillCutout.current
    val cutoutModifier = if (supportsPillCutout) {
        Modifier.drawWithCache {
            val ring = decorPillRingGeometry(bottomInset = bottomInset)
            onDrawWithContent {
                drawContent()
                drawDecorPillHole(ring)
                drawPillContextRing(ring, contextRing, ringColors)
            }
        }
    } else {
        Modifier
    }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .then(cutoutModifier)
            .padding(horizontal = ComposerDimens.barMargin)
            .height(ComposerDimens.buttonSize + topInset + bottomInset),
    ) {
        Box(modifier = Modifier.align(Alignment.TopStart).padding(top = topInset).testTag("mio_chat_model_chip")) { modelChip() }
        Box(modifier = Modifier.align(Alignment.TopCenter)) {
            ComposerDecorPill(
                onAttachTap = onAttachTap,
                onPillDoubleClick = onPillDoubleClick,
                onPillVoiceStart = onPillVoiceStart,
                onPillVoiceEnd = onPillVoiceEnd,
                messageAnimation = messageAnimation,
                generating = generating,
                awaitingFirstToken = awaitingFirstToken,
                voiceState = voiceState,
                pillAmplitude = pillAmplitude,
                topTouchInset = topInset,
                bottomTouchInset = bottomInset,
            )
            Box(modifier = Modifier.align(Alignment.TopCenter).padding(top = topInset)) {
                attachmentMenu()
            }
        }
        // 右侧只剩发送/停止一颗
        ComposerSendStopButton(
            generating = generating,
            canSend = canSend,
            onSendClick = onSendClick,
            onCancelGenerate = onCancelGenerate,
            modifier = Modifier.align(Alignment.TopEnd).padding(top = topInset),
        )
    }
}

// 发送/停止按钮：右下外壳跟随当前 StylePack pill 形状 + 箭头↔方块旋转交叉淡入淡出。
// 单键双态：空闲有内容 = 发送；生成中有内容 = 入队；生成中无内容 = 停止（判据是「有没有内容」）。
@Composable
private fun ComposerSendStopButton(
    generating: Boolean,
    canSend: Boolean,
    onSendClick: () -> Unit,
    onCancelGenerate: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // 生成中：有内容 = 发送（入队）图标，无内容 = 停止图标
    val showStop = generating && !canSend
    val sendStopLabel = stringResource(if (showStop) R.string.chat_stop else R.string.chat_send)
    val sendStopAction = if (showStop) onCancelGenerate else onSendClick
    val pillShape = LocalMioStyleKit.current.tokens.shapes.pill
    // 外层 Box 不裁剪保留外阴影，内层 Box 裁剪涟漪并响应 clickable（绕开 M3 Surface 48dp 最小触达膨胀）
    Box(
        modifier = modifier
            .size(ComposerDimens.buttonSize)
            .surface(LocalSurfaceEngine.current.surface(SurfaceSlot.ControlRaised), pillShape),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(pillShape)
                .clickable(role = Role.Button, onClick = sendStopAction)
                .testTag("mio_chat_send_stop")
                .semantics { contentDescription = sendStopLabel },
            contentAlignment = Alignment.Center,
        ) {
            SendStopIcon(generating = showStop)
        }
    }
}

@Preview(showBackground = true, widthDp = 400)
@Composable
private fun ComposerBottomRowPreview() {
    MioTheme {
        ComposerBottomRow(
            modelChip = {},
            onAttachTap = {},
            onPillDoubleClick = {},
            onPillVoiceStart = {},
            onPillVoiceEnd = {},
            messageAnimation = false,
            generating = false,
            awaitingFirstToken = false,
            attachmentMenu = {},
            canSend = true,
            onSendClick = {},
            onCancelGenerate = {},
        )
    }
}

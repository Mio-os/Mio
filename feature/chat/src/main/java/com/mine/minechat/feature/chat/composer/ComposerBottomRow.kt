package com.mine.minechat.feature.chat.composer

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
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
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.style.SchemeColorSlot
import com.mine.minechat.core.designsystem.theme.style.solidStyle
import com.mine.minechat.core.designsystem.theme.style.surface
import com.mine.minechat.feature.chat.R
import kotlinx.coroutines.flow.StateFlow

// 输入栏底部按钮行：模型 chip（左）+ 胶囊热区（中，长按 = 手势选择器）+ 发送/停止（右，唯一按钮）。
// 模型 chip 与配置菜单以槽位注入（各自自带锚定菜单），本行只管排布。
@Composable
internal fun ComposerBottomRow(
    modelChip: @Composable () -> Unit,
    // 胶囊单击 = 附件短 sheet
    onAttachTap: () -> Unit,
    onPillDoubleClick: () -> Unit,
    // 长按手势选择：语音区进/出（进 = 开录，离/在场松手 = 停录识别）
    onPillVoiceStart: () -> Unit,
    onPillVoiceEnd: () -> Unit,
    // 手势选择器配置区松手：打开配置菜单（configMenus 槽随开合态锚在胶囊上）
    onPillConfigClick: () -> Unit,
    messageAnimation: Boolean,
    generating: Boolean,
    awaitingFirstToken: Boolean,
    // 配置菜单宿主（锚定胶囊），开合态由调用方持有
    configMenus: @Composable () -> Unit,
    onSendClick: () -> Unit,
    onCancelGenerate: () -> Unit,
    // 语音输入状态/响度（null = 不启用语音；录音期胶囊画波形）。
    voiceState: StateFlow<com.mine.minechat.feature.chat.voice.VoiceInputState>? = null,
    pillAmplitude: StateFlow<Float>? = null,
    // 输入框有内容（草稿或附件）：有内容即可发送，生成中同样的键用于入队。
    canSend: Boolean = false,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = ComposerDimens.barMargin)
            .height(ComposerDimens.buttonSize),
    ) {
        Box(modifier = Modifier.align(Alignment.CenterStart)) { modelChip() }
        Box(modifier = Modifier.align(Alignment.Center)) {
            ComposerDecorPill(
                onAttachTap = onAttachTap,
                onPillDoubleClick = onPillDoubleClick,
                onPillVoiceStart = onPillVoiceStart,
                onPillVoiceEnd = onPillVoiceEnd,
                onPillConfigClick = onPillConfigClick,
                messageAnimation = messageAnimation,
                generating = generating,
                awaitingFirstToken = awaitingFirstToken,
                voiceState = voiceState,
                pillAmplitude = pillAmplitude,
            )
            configMenus()
        }
        // 右侧只剩发送/停止一颗
        ComposerSendStopButton(
            generating = generating,
            canSend = canSend,
            onSendClick = onSendClick,
            onCancelGenerate = onCancelGenerate,
            modifier = Modifier.align(Alignment.CenterEnd),
        )
    }
}

// 发送/停止按钮：右下灰圆外壳 + 箭头↔方块旋转交叉淡入淡出。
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
    // 填充归 surface 收口（surfaceContainerHigh 纯色槽）
    Surface(
        onClick = if (showStop) onCancelGenerate else onSendClick,
        modifier = modifier
            .size(ComposerDimens.buttonSize)
            .semantics { contentDescription = sendStopLabel }
            .surface(solidStyle(SchemeColorSlot.SurfaceContainerHigh), CircleShape),
        shape = CircleShape,
        color = Color.Transparent,
    ) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            SendStopIcon(generating = showStop)
        }
    }
}

@Preview(showBackground = true, widthDp = 400)
@Composable
private fun ComposerBottomRowPreview() {
    MineChatTheme {
        ComposerBottomRow(
            modelChip = {},
            onAttachTap = {},
            onPillDoubleClick = {},
            onPillVoiceStart = {},
            onPillVoiceEnd = {},
            onPillConfigClick = {},
            messageAnimation = false,
            generating = false,
            awaitingFirstToken = false,
            configMenus = {},
            canSend = true,
            onSendClick = {},
            onCancelGenerate = {},
        )
    }
}

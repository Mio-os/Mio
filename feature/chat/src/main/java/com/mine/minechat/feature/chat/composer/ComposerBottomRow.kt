package com.mine.minechat.feature.chat.composer

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import com.mine.minechat.feature.chat.R
import kotlinx.coroutines.flow.StateFlow

// 底部行右组内距：配置盒与发送键之间的缝
private val endGroupGap = 8.dp

// 输入栏底部按钮行：模型 chip（左）+ 装饰胶囊热区（中，缩放转场锚点上报端）+ 配置盒与发送/停止（右）。
// 模型 chip 与配置盒由调用方以槽位注入（各自自带锚定菜单），本行只管排布。
@Composable
internal fun ComposerBottomRow(
    modelChip: @Composable () -> Unit,
    onAttachTap: () -> Unit,
    onPillDoubleClick: () -> Unit,
    onPillLongClick: () -> Unit,
    onPillLongPressEnd: () -> Unit,
    messageAnimation: Boolean,
    generating: Boolean,
    awaitingFirstToken: Boolean,
    configBox: @Composable () -> Unit,
    onSendClick: () -> Unit,
    onCancelGenerate: () -> Unit,
    // 语音输入状态/响度（null = 不启用语音；录音期胶囊显示波形）。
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
        ComposerDecorPill(
            onAttachTap = onAttachTap,
            onPillDoubleClick = onPillDoubleClick, onPillLongClick = onPillLongClick,
            onPillLongPressEnd = onPillLongPressEnd,
            messageAnimation = messageAnimation, generating = generating, awaitingFirstToken = awaitingFirstToken,
            voiceState = voiceState, pillAmplitude = pillAmplitude,
            modifier = Modifier.align(Alignment.Center),
        )
        // 右侧组：配置盒 + 发送（发送恒最右）
        Row(
            horizontalArrangement = Arrangement.spacedBy(endGroupGap),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.align(Alignment.CenterEnd),
        ) {
            configBox()
            ComposerSendStopButton(
                generating = generating,
                canSend = canSend,
                onSendClick = onSendClick,
                onCancelGenerate = onCancelGenerate,
            )
        }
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
) {
    // 生成中：有内容 = 发送（入队）图标，无内容 = 停止图标
    val showStop = generating && !canSend
    val sendStopLabel = stringResource(if (showStop) R.string.chat_stop else R.string.chat_send)
    Surface(
        onClick = if (showStop) onCancelGenerate else onSendClick,
        modifier = Modifier
            .size(ComposerDimens.buttonSize)
            .semantics { contentDescription = sendStopLabel },
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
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
            onPillLongClick = {},
            onPillLongPressEnd = {},
            messageAnimation = false,
            generating = false,
            awaitingFirstToken = false,
            configBox = {},
            canSend = true,
            onSendClick = {},
            onCancelGenerate = {},
        )
    }
}

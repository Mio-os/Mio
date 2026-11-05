package com.mine.minechat.feature.chat.composer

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

// 输入栏底部按钮行：模型图标（左）+ 装饰胶囊热区（中，缩放转场锚点上报端）+ 发送/停止（右）。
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
    // 语音输入状态/响度（null = 不启用语音；录音期胶囊显示波形）。
    voiceState: StateFlow<VoiceInputState>? = null,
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
        // 右侧只有**一个**圆钮（用户拍板 2026-11-04：不再有独立插话键，直接复用发送键）
        ComposerSendStopButton(
            generating = generating,
            canSend = canSend,
            onSendClick = onSendClick,
            onCancelGenerate = onCancelGenerate,
            modifier = Modifier.align(Alignment.CenterEnd),
        )
    }
}

// 模型图标按钮：左下点击切换模型，无模型时回退通用模型图标；盘面透明只留 32dp 热区，与右侧发送按钮对称。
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
    Surface(
        onClick = if (showStop) onCancelGenerate else onSendClick,
        modifier = modifier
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
            modelName = "",
            onModelClick = {},
            onAttachTap = {},
            onPillDoubleClick = {},
            onPillLongClick = {},
            onPillLongPressEnd = {},
            messageAnimation = false,
            generating = false,
            awaitingFirstToken = false,
            canSend = true,
            onSendClick = {},
            onCancelGenerate = {},
        )
    }
}

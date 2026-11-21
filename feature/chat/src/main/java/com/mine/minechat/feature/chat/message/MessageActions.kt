package com.mine.minechat.feature.chat.message

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.feature.chat.R
import com.mine.minechat.feature.chat.voice.TtsPlaybackPhase

// 消息操作行尺寸：16dp 图标；圆裁剪内边距横向 12dp、纵向 8dp（只放宽横向，行高不变）
private val ActionButtonSize = 28.dp
private val ActionIconSize = 16.dp
private val ActionButtonPaddingH = 12.dp
private val ActionButtonPaddingV = 8.dp
private val ActionButtonGap = 4.dp

// 摘要底栏仅提供复制，其余消息保留原有版本切换与快捷按钮。
@Composable
internal fun MessageActions(
    messageId: String,
    message: ChatMessage,
    versions: List<String>?,
    onCopy: () -> Unit,
    onRegenerate: () -> Unit,
    onSwipeVersion: (String, Int) -> Unit,
    ttsPhase: TtsPlaybackPhase? = null,
    onListen: (() -> Unit)? = null,
) {
    val isSummary = message.parts.any { it is ChatMessagePart.Summary }
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (!isSummary) {
            MessageVersionSwitcher(messageId = messageId, versions = versions, onSwipeVersion = onSwipeVersion)
        }
        MessageActionIcon(
            icon = AppIcons.Chat_CopyOutline,
            description = stringResource(R.string.chat_copy),
            onClick = onCopy,
        )
        if (!isSummary) {
            MessageActionIcon(
                icon = AppIcons.Chat_Retry,
                description = stringResource(R.string.chat_regenerate),
                onClick = onRegenerate,
            )
            if (ttsPhase != null && onListen != null) {
                ListenActionIcon(phase = ttsPhase, onClick = onListen)
            }
        }
    }
}

// 版本切换块（仅多版本时渲染）：← n/N → + 间距。
@Composable
private fun MessageVersionSwitcher(
    messageId: String,
    versions: List<String>?,
    onSwipeVersion: (String, Int) -> Unit,
) {
    val total = versions?.size ?: 0
    if (total <= 1) return
    val index = versions?.indexOf(messageId) ?: -1
    IconButton(
        onClick = { onSwipeVersion(messageId, -1) },
        enabled = index > 0,
        modifier = Modifier.size(ActionButtonSize),
    ) {
        Icon(
            imageVector = AppIcons.Chevron_Right,
            contentDescription = stringResource(R.string.chat_prev_version),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.rotate(180f).size(ActionIconSize),
        )
    }
    Text(
        text = "${index + 1}/$total",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.textColors.secondary,
    )
    IconButton(
        onClick = { onSwipeVersion(messageId, 1) },
        enabled = index < total - 1,
        modifier = Modifier.size(ActionButtonSize),
    ) {
        Icon(
            imageVector = AppIcons.Chevron_Right,
            contentDescription = stringResource(R.string.chat_next_version),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(ActionIconSize),
        )
    }
    Spacer(Modifier.width(ActionButtonGap))
}

@Composable
private fun MessageActionIcon(
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
) {
    Icon(
        imageVector = icon,
        contentDescription = description,
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier
            .clip(CircleShape)
            .clickable(onClick = onClick)
            .padding(horizontal = ActionButtonPaddingH, vertical = ActionButtonPaddingV)
            .size(ActionIconSize),
    )
}

// 「听」按钮三态：空闲 = 喇叭 / 合成中 = 转圈 / 播放中 = 停止块。
@Composable
private fun ListenActionIcon(
    phase: TtsPlaybackPhase,
    onClick: () -> Unit,
) {
    when (phase) {
        TtsPlaybackPhase.Loading -> CircularProgressIndicator(
            modifier = Modifier
                .clip(CircleShape)
                .padding(horizontal = ActionButtonPaddingH, vertical = ActionButtonPaddingV)
                .size(ActionIconSize),
            strokeWidth = 2.dp,
        )
        TtsPlaybackPhase.Playing -> Icon(
            imageVector = AppIcons.Chat_Stop,
            contentDescription = stringResource(R.string.chat_listen_stop),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .clip(CircleShape)
                .clickable(onClick = onClick)
                .padding(horizontal = ActionButtonPaddingH, vertical = ActionButtonPaddingV)
                .size(ActionIconSize),
        )
        TtsPlaybackPhase.Idle -> Icon(
            imageVector = AppIcons.Settings_Voice,
            contentDescription = stringResource(R.string.chat_listen),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .clip(CircleShape)
                .clickable(onClick = onClick)
                .padding(horizontal = ActionButtonPaddingH, vertical = ActionButtonPaddingV)
                .size(ActionIconSize),
        )
    }
}

// 提取可复制纯文本（Text + 压缩摘要正文 + A2UI 卡 raw 原文〔M2.3：显示走卡、原文归用户——复制/编辑
// 预填必须拿得到模型吐的原始 JSON〕，跳过思考/工具）。
internal fun List<ChatMessagePart>.copyableText(): String =
    mapNotNull { it.copyableContent() }.joinToString("\n")

internal fun ChatMessagePart.hasCopyableText(): Boolean = !copyableContent().isNullOrBlank()

private fun ChatMessagePart.copyableContent(): String? = when (this) {
    is ChatMessagePart.Text -> content
    is ChatMessagePart.Summary -> content
    is ChatMessagePart.A2ui -> raw
    else -> null
}

// 复制到剪贴板（成功后静默）。
internal fun copyTextToClipboard(context: Context, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    clipboard.setPrimaryClip(ClipData.newPlainText("message", text))
}

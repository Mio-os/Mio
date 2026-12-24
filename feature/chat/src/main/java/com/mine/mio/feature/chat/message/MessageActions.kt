package com.mine.mio.feature.chat.message

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.icon.AppIcons
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.feature.chat.R
import com.mine.mio.core.audio.TtsPlaybackPhase
import com.mine.mio.core.designsystem.theme.mioBorders

// 消息操作行尺寸：16dp 图标；横向锁 44dp 防相邻钮误触，纵向保持 32dp 紧凑行高（由 Compose 48dp 触控扩展覆盖上下留白）
private val ActionButtonWidth = Dimens.touchTargetMin
private val ActionButtonHeight = 32.dp
private val ActionIconSize = 16.dp
private val ActionButtonGap = 4.dp

// 摘要底栏仅提供复制；单轨语义下仅首条用户消息前的开场白显示 < 1/N > 切换器并隐藏重试；生成中禁写。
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
    hasCopyableText: Boolean = true,
    isGreeting: Boolean = false,
    sessionBusy: Boolean = false,
) {
    val isSummary = message.parts.any { it is ChatMessagePart.Summary }
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (!isSummary && isGreeting) {
            MessageVersionSwitcher(
                messageId = messageId,
                versions = versions,
                enabled = !sessionBusy,
                onSwipeVersion = onSwipeVersion,
            )
        }
        if (hasCopyableText) {
            MessageActionIcon(
                icon = AppIcons.Chat_CopyOutline,
                description = stringResource(com.mine.mio.core.contentui.R.string.chat_copy),
                onClick = onCopy,
            )
        }
        if (!isSummary) {
            if (!isGreeting && !sessionBusy) {
                MessageActionIcon(
                    icon = AppIcons.Chat_Retry,
                    description = stringResource(R.string.chat_regenerate),
                    onClick = onRegenerate,
                )
            }
            if (ttsPhase != null && onListen != null) {
                ListenActionIcon(phase = ttsPhase, onClick = onListen)
            }
        }
    }
}

// 开场白版本切换块（仅首条用户消息前且多版本时渲染）：← n/N → + 间距。
@Composable
private fun MessageVersionSwitcher(
    messageId: String,
    versions: List<String>?,
    enabled: Boolean,
    onSwipeVersion: (String, Int) -> Unit,
) {
    val total = versions?.size ?: 0
    if (total <= 1) return
    val index = versions?.indexOf(messageId) ?: -1
    Box(
        modifier = Modifier
            .defaultMinSize(minWidth = ActionButtonWidth, minHeight = ActionButtonHeight)
            .clip(CircleShape)
            .clickable(enabled = enabled && index > 0, role = Role.Button, onClick = { onSwipeVersion(messageId, -1) }),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = AppIcons.Chevron_Right,
            contentDescription = stringResource(R.string.chat_prev_version),
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (enabled && index > 0) 1f else 0.38f),
            modifier = Modifier.rotate(180f).size(ActionIconSize),
        )
    }
    Text(
        text = "${index + 1}/$total",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.textColors.secondary,
    )
    Box(
        modifier = Modifier
            .defaultMinSize(minWidth = ActionButtonWidth, minHeight = ActionButtonHeight)
            .clip(CircleShape)
            .clickable(enabled = enabled && index < total - 1, role = Role.Button, onClick = { onSwipeVersion(messageId, 1) }),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = AppIcons.Chevron_Right,
            contentDescription = stringResource(R.string.chat_next_version),
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (enabled && index < total - 1) 1f else 0.38f),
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
    Box(
        modifier = Modifier
            .defaultMinSize(minWidth = ActionButtonWidth, minHeight = ActionButtonHeight)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = description,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(ActionIconSize),
        )
    }
}

// 「听」按钮三态：空闲 = 喇叭 / 合成中 = 转圈 / 播放中 = 停止块。
@Composable
private fun ListenActionIcon(
    phase: TtsPlaybackPhase,
    onClick: () -> Unit,
) {
    when (phase) {
        TtsPlaybackPhase.Loading -> Box(
            modifier = Modifier.defaultMinSize(minWidth = ActionButtonWidth, minHeight = ActionButtonHeight),
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(ActionIconSize),
                strokeWidth = MaterialTheme.mioBorders.strong,
            )
        }
        TtsPlaybackPhase.Playing -> MessageActionIcon(
            icon = AppIcons.Chat_Stop,
            description = stringResource(R.string.chat_listen_stop),
            onClick = onClick,
        )
        TtsPlaybackPhase.Idle -> MessageActionIcon(
            icon = AppIcons.Settings_Voice,
            description = stringResource(R.string.chat_listen),
            onClick = onClick,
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

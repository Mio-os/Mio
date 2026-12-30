package com.mine.mio.feature.chat.message

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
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
import com.mine.mio.core.designsystem.component.MioCircularProgressIndicator
import com.mine.mio.core.designsystem.component.MioIconButton
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.feature.chat.R
import com.mine.mio.core.audio.TtsPlaybackPhase
import com.mine.mio.core.designsystem.theme.mioBorders

// 消息操作行尺寸：16dp 图标；圆裁剪内边距横向 12dp、纵向 8dp（只放宽横向，行高不变）
private val ActionButtonSize = 28.dp
private val ActionIconSize = 16.dp
private val ActionButtonPaddingH = 12.dp
private val ActionButtonPaddingV = 8.dp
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
    val iconPack = LocalMioIconPack.current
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
                icon = iconPack.resolve(MioIconKey.Copy),
                description = stringResource(com.mine.mio.core.contentui.R.string.chat_copy),
                onClick = onCopy,
            )
        }
        if (!isSummary) {
            if (!isGreeting && !sessionBusy) {
                MessageActionIcon(
                    icon = iconPack.resolve(MioIconKey.Retry),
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
    val chevronIcon = LocalMioIconPack.current.resolve(MioIconKey.ChevronRight)
    MioIconButton(
        onClick = { onSwipeVersion(messageId, -1) },
        enabled = enabled && index > 0,
        modifier = Modifier.size(ActionButtonSize),
    ) {
        Icon(
            imageVector = chevronIcon,
            contentDescription = stringResource(R.string.chat_prev_version),
            tint = MaterialTheme.styleColors.colorScheme.onSurfaceVariant,
            modifier = Modifier.rotate(180f).size(ActionIconSize),
        )
    }
    Text(
        text = "${index + 1}/$total",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.textColors.secondary,
    )
    MioIconButton(
        onClick = { onSwipeVersion(messageId, 1) },
        enabled = enabled && index < total - 1,
        modifier = Modifier.size(ActionButtonSize),
    ) {
        Icon(
            imageVector = chevronIcon,
            contentDescription = stringResource(R.string.chat_next_version),
            tint = MaterialTheme.styleColors.colorScheme.onSurfaceVariant,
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
        tint = MaterialTheme.styleColors.colorScheme.onSurfaceVariant,
        modifier = Modifier
            .clip(MaterialTheme.mioShapes.pill)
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
    val pillShape = MaterialTheme.mioShapes.pill
    val iconPack = LocalMioIconPack.current
    when (phase) {
        TtsPlaybackPhase.Loading -> MioCircularProgressIndicator(
            modifier = Modifier
                .clip(pillShape)
                .padding(horizontal = ActionButtonPaddingH, vertical = ActionButtonPaddingV)
                .size(ActionIconSize),
            strokeWidth = MaterialTheme.mioBorders.strong,
        )
        TtsPlaybackPhase.Playing -> Icon(
            imageVector = iconPack.resolve(MioIconKey.Stop),
            contentDescription = stringResource(R.string.chat_listen_stop),
            tint = MaterialTheme.styleColors.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .clip(pillShape)
                .clickable(onClick = onClick)
                .padding(horizontal = ActionButtonPaddingH, vertical = ActionButtonPaddingV)
                .size(ActionIconSize),
        )
        TtsPlaybackPhase.Idle -> Icon(
            imageVector = iconPack.resolve(MioIconKey.SettingsVoice),
            contentDescription = stringResource(R.string.chat_listen),
            tint = MaterialTheme.styleColors.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .clip(pillShape)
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

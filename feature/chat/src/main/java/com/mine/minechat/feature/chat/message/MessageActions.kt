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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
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

// 消息操作行：版本切换 + 复制 + 重新生成 + 听 + 更多（编辑/删除）；编辑预填取原文 Text parts。
// 摘要行只留「复制」，三个写操作一律不挂（判定取库里的原始 parts）。
@Composable
internal fun MessageActions(
    messageId: String,
    message: ChatMessage,
    versions: List<String>?,
    onCopy: () -> Unit,
    displayParts: List<ChatMessagePart> = message.parts,
    onRegenerate: () -> Unit,
    onSwipeVersion: (String, Int) -> Unit,
    onDelete: (String) -> Unit,
    onEdit: (String, String) -> Unit,
    // 编辑进全屏编辑器（导航层注入）：参数 = 消息 id + 预填原文。
    // 非 null ⇒「编辑」直接跳编辑器，不弹 3~8 行小框；null ⇒ 退回内置弹窗。
    onExpandEdit: ((String, String) -> Unit)? = null,
    // 助手消息的朗读相位（null = 用户行/无朗读能力，不显示听按钮）。
    ttsPhase: TtsPlaybackPhase? = null,
    // 听开关（入参 = 待合成文本）；null = 无朗读能力。
    onListen: ((String) -> Unit)? = null,
) {
    var showMoreSheet by remember { mutableStateOf(false) }
    // 编辑对话框状态上提到本层：面板关闭即销毁，对话框藏在面板内部会连坐拆除
    var showEditDialog by remember { mutableStateOf(false) }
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
            // 听按钮（助手消息专属）：空闲 = 喇叭 / 合成中 = 转圈 / 播放中 = 停止
            if (ttsPhase != null && onListen != null) {
                ListenActionIcon(phase = ttsPhase, onClick = { onListen(message.parts.speakableText()) })
            }
            MessageActionIcon(
                icon = AppIcons.Chat_More,
                description = stringResource(R.string.chat_more),
                onClick = { showMoreSheet = true },
            )
        }
    }

    if (showMoreSheet) {
        val context = LocalContext.current
        val displayText = remember(message.parts, displayParts) {
            if (displayParts === message.parts) null
            else displayParts.copyableText().takeIf { it != message.parts.copyableText() }
        }
        MessageMoreSheet(
            onDelete = { onDelete(message.id) },
            // 有全屏入口就直接进编辑器；否则退回内置小框
            onEdit = {
                if (onExpandEdit != null) {
                    onExpandEdit(message.id, message.parts.copyableText())
                } else {
                    showEditDialog = true
                }
            },
            onCopyDisplay = displayText?.let { text -> { copyTextToClipboard(context, text) } },
            onDismiss = { showMoreSheet = false },
        )
    }

    // 编辑对话框挂在面板之外：面板 dismiss 拆除不影响它正常弹出。
    // 预填 = copyableText（M2.3：含 A2UI 卡 raw 原文——编辑框里看得见、改得着模型吐的原始 JSON）
    if (showEditDialog) {
        MessageEditDialog(
            initial = message.parts.copyableText(),
            onConfirm = { text ->
                showEditDialog = false
                onEdit(message.id, text)
            },
            onDismiss = { showEditDialog = false },
        )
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

// 朗读文本（M2.3 与复制分家）：不含 A2UI raw——朗读念 JSON 是垃圾；也不含摘要（原 copyableText 语义里
// TTS 一直只吃 Text+Summary，此处维持，复制侧多拿 raw 不影响听）。
internal fun List<ChatMessagePart>.speakableText(): String =
    mapNotNull { part ->
        when (part) {
            is ChatMessagePart.Text -> part.content
            is ChatMessagePart.Summary -> part.content
            else -> null
        }
    }.joinToString("\n") { it }

// 复制到剪贴板（成功后静默）。
internal fun copyTextToClipboard(context: Context, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    clipboard.setPrimaryClip(ClipData.newPlainText("message", text))
}

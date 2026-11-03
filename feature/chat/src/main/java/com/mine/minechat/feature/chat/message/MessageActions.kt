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
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.feature.chat.R
import com.mine.minechat.feature.chat.voice.TtsPlaybackPhase

// 消息操作行尺寸（对齐 MR：16dp 图标 + 8dp 圆裁剪内边距；版本切换按钮沿用 28dp）
// 用户拍板：**只放宽横向**——圆裁剪内边距横向 8 → 12（图标图形间距 16 → 24dp），
// 纵向维持 8dp 原值（故行高不变；四边等距 padding 会连带长高，横向/纵向必须分开写），版本切换按钮未动
private val ActionButtonSize = 28.dp
private val ActionIconSize = 16.dp
private val ActionButtonPaddingH = 12.dp
private val ActionButtonPaddingV = 8.dp
private val ActionButtonGap = 4.dp

/**
 * 消息操作行（对齐 MR：版本切换 + 复制 + 重新生成 + 更多；前两者所有消息都有，
 * 版本切换仅助手多版本时显示，「更多」弹出底部面板：编辑 / 删除）。
 * 自 MessageBubble.kt 拆出（§7.3 行数规范）；编辑对话框预填取**原文** Text parts
 * （显示正则方案 B 自洽约束：变换文回填库会二次变换，见 DisplayRegexTransformer KDoc）。
 * ④ B批拆包：版本切换块拆 [MessageVersionSwitcher]（total/index 派生值随唯一消费方迁入）；
 * Row 骨架 + 三动作钮 + 面板/对话框留守。
 *
 * ⚠ **摘要行（1⁺c，方案 §9 / §12 🔴）只留「复制」，三个写操作一律不挂**：它是 `role = Assistant` 的
 * 真消息行，通用气泡操作会**自动挂上去** —— 点重生成会给摘要生一条回复（链当场乱）、编辑会把它变成正文、
 * **删除会沿 `parent_id` CASCADE 掉折叠点之后的整段对话**（唯一会真丢用户数据的一处）。
 * 判定取**库里的原始 parts**（显示变换不参与：换肤永不产生/消灭 Summary part）。
 */
@Composable
internal fun MessageActions(
    messageId: String,
    message: ChatMessage,
    versions: List<String>?,
    onCopy: () -> Unit,
    onCopyDisplay: (() -> Unit)? = null,
    onRegenerate: () -> Unit,
    onSwipeVersion: (String, Int) -> Unit,
    onDelete: (String) -> Unit,
    onEdit: (String, String) -> Unit,
    /** 末条消息的朗读相位（null = 非末条，不显示听按钮）。 */
    ttsPhase: TtsPlaybackPhase? = null,
    /** 听开关（入参 = 待合成文本）；null = 无朗读能力。 */
    onListen: ((String) -> Unit)? = null,
) {
    var showMoreSheet by remember { mutableStateOf(false) }
    // 编辑对话框状态上提到本层（与面板平级）：面板关闭即销毁，若对话框藏在面板内部会随之连坐拆除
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
            // 听（2026-11-04 用户令：末条专属，位置在重生成与更多之间）：三态——
            // 空闲 = 喇叭 / 合成中 = 转圈（用户令「点击临时换图标，别让人以为卡了」）/ 播放中 = 停止
            if (ttsPhase != null && onListen != null) {
                ListenActionIcon(phase = ttsPhase, onClick = { onListen(message.parts.copyableText()) })
            }
            MessageActionIcon(
                icon = AppIcons.Chat_More,
                description = stringResource(R.string.chat_more),
                onClick = { showMoreSheet = true },
            )
        }
    }

    if (showMoreSheet) {
        MessageMoreSheet(
            onDelete = { onDelete(message.id) },
            onEdit = { showEditDialog = true },
            onCopyDisplay = onCopyDisplay,
            onDismiss = { showMoreSheet = false },
        )
    }

    // 编辑对话框挂在面板之外：面板 dismiss 拆除不影响它正常弹出
    if (showEditDialog) {
        MessageEditDialog(
            initial = message.parts.filterIsInstance<ChatMessagePart.Text>().joinToString("\n") { it.content },
            onConfirm = { text ->
                showEditDialog = false
                onEdit(message.id, text)
            },
            onDismiss = { showEditDialog = false },
        )
    }
}

/**
 * 版本切换块（仅多版本时渲染，单版本/无版本早 return 零节点）：← n/N → + 间距。
 * total/index 派生值随唯一消费方迁入；子件把按钮直接发射进父 Row，行内排布语义不变。
 * ④ B批拆包自 [MessageActions]。
 */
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
        color = MaterialTheme.colorScheme.onSurfaceVariant,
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

/**
 * 「听」按钮三态（2026-11-04 用户令）：空闲 = 声波喇叭 / 合成中 = 16dp 转圈（图标临时换装，
 * 不让人以为卡死）/ 播放中 = 停止块（再点即停）。热区与 [MessageActionIcon] 逐字节同构。
 */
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

/**
 * 操作行占位（甲案 2026-11-02「高度恒定律」）：与 [MessageActions] 行**同构**的空骨架——
 * 上下 8dp padding + 16dp 图标槽 = 行高 32dp，与真行逐字节一致（图标/内边距均为 dp，不受字体
 * 缩放影响）。流式期撑住终态行高，生成结束同帧换装真行——高度零增量 ⇒ 收尾底边零位移
 * （官方依据 = Compose lists 文档「异步落地前后保持尺寸一致 + 占位」）。零交互：Spacer 无
 * clickable（流式期按钮不可点），空骨架非假数据。
 */
@Composable
internal fun MessageActionsPlaceholder() {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Spacer(
            Modifier
                .padding(vertical = ActionButtonPaddingV)
                .size(ActionIconSize),
        )
    }
}

/** 提取可复制纯文本（Text + 压缩摘要正文，跳过思考/工具）；原文/显示层两路复制共用同一提取。 */
internal fun List<ChatMessagePart>.copyableText(): String =
    mapNotNull { part ->
        when (part) {
            is ChatMessagePart.Text -> part.content
            is ChatMessagePart.Summary -> part.content
            else -> null
        }
    }.joinToString("\n") { it }

/** 复制到剪贴板（对齐 MR：成功后静默，不做提示）。 */
internal fun copyTextToClipboard(context: Context, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    clipboard.setPrimaryClip(ClipData.newPlainText("message", text))
}

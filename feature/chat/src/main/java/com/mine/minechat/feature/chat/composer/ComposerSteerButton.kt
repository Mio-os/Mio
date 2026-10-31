package com.mine.minechat.feature.chat.composer

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.mine.minechat.feature.chat.R

/**
 * 生成中的「插话 / 取消插话」按钮（自 `ComposerBottomRow` 拆出，守单 .kt 300 硬门）：
 * 只在 `generating && (可插话 || 有可撤回的插话)` 时出现在停止键左侧。
 *
 * 用户拍板的状态机：
 * - **↑**（未插话）= 点一下把当前草稿插进当前回合；长按 = 排到下一条（本回合收口后自动开新一轮）；
 * - **↓**（刚插完、尚未被下一步消费）= 点一下撤回该条，草稿/附件回到输入框；
 * - 该条被消费后由上层把 `undoable` 置 false，按钮自动回到 ↑（不出现「点了没反应」）。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ComposerSteerButton(
    undoable: Boolean,
    onSteer: () -> Unit,
    onUndoSteer: () -> Unit,
    onQueueNextTurn: () -> Unit,
) {
    val label = stringResource(if (undoable) R.string.chat_steer_undo else R.string.chat_steer)
    Surface(
        modifier = Modifier
            .size(ComposerDimens.buttonSize)
            .semantics { contentDescription = label }
            .combinedClickable(
                onClick = { if (undoable) onUndoSteer() else onSteer() },
                onLongClick = { if (!undoable) onQueueNextTurn() },
            ),
        shape = CircleShape,
        color = if (undoable) {
            MaterialTheme.colorScheme.secondaryContainer
        } else {
            MaterialTheme.colorScheme.primaryContainer
        },
    ) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            // 同一个箭头图标：↑ = 插话；旋转 180° = ↓ 取消插话
            Box(modifier = Modifier.rotate(if (undoable) 180f else 0f)) {
                SendStopIcon(generating = false)
            }
        }
    }
}
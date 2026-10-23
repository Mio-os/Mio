package com.mine.minechat.feature.chat.composer

import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.feature.chat.ChatGenerationHost
import com.mine.minechat.feature.chat.attachments.discardPending
import com.mine.minechat.feature.chat.attachments.savePastedText

/**
 * 输入栏的两个写入口实现（2026-10-23 自 `ChatGenerationHost` 拆出——该文件触 300 行硬门）：
 * 超长粘贴转文件、移除附件（含待发文件当场删除）。宿主只留最小内部门面，业务规则住这里。
 */

/**
 * 超长粘贴（> [LargePasteThreshold] 字符）→ 立即落盘为待发文件附件（与「选文件」同族，零特判），
 * 输入框只留其余内容；连粘多次 = 多个文件。
 *
 * **静默转换，零提示**（2026-10-23 用户令）——附件 chip 出现在输入框上方那一行，本身就是回执；
 * 只有**写盘失败**才出声（不静默丢文本）。
 */
internal fun ChatGenerationHost.onAddPastedText(text: String) {
    if (text.length <= LargePasteThreshold) return
    launchInternal {
        val part = savePastedText(hostApplication, text)
        if (part == null) {
            postErrorInternal("超长粘贴保存失败，请重试或改用选文件")
        } else {
            onAddAttachments(listOf(part))
        }
    }
}

/**
 * 长按移除附件：待发文件当场删掉（性能债务 #7——原先只是从列表里摘掉，文件留在 upload 里再无人引用）。
 * 只碰待发目录，已发目录里的文件可能有消息行引用，一律不动。
 */
internal fun ChatGenerationHost.onRemoveAttachment(index: Int) {
    val removed: ChatMessagePart = attachmentsSnapshot.getOrNull(index) ?: return
    updateUiInternal { it.copy(attachments = it.attachments.filterIndexed { i, _ -> i != index }) }
    launchInternal { discardPending(hostApplication, listOf(removed)) }
}

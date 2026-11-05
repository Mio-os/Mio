package com.mine.minechat.feature.chat.composer

import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.feature.chat.ChatGenerationHost
import com.mine.minechat.feature.chat.attachments.discardPending
import com.mine.minechat.feature.chat.attachments.savePastedText

// 超长粘贴：超过阈值立即落盘为待发文件附件，输入框只留其余内容；仅写盘失败才报错。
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

// 长按移除附件：待发文件当场删掉；已发目录里的文件可能有消息行引用，一律不动。
internal fun ChatGenerationHost.onRemoveAttachment(index: Int) {
    val removed: ChatMessagePart = attachmentsSnapshot.getOrNull(index) ?: return
    updateUiInternal { it.copy(attachments = it.attachments.filterIndexed { i, _ -> i != index }) }
    launchInternal { discardPending(hostApplication, listOf(removed)) }
}

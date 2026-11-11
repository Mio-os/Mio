package com.mine.minechat.feature.chat.composer

import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.feature.chat.ChatGenerationHost
import com.mine.minechat.feature.chat.attachments.discardPending
import com.mine.minechat.feature.chat.attachments.localPathOrNull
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

// 长按移除附件：新鲜导入（拍照/图库/文件）当场删掉；复用附件（应用内再引用）可能仍被历史
// 消息行引用——有引用只摘 chip 不删文件（引用守卫，防误删历史正在用的文件）。
internal fun ChatGenerationHost.onRemoveAttachment(index: Int) {
    val removed: ChatMessagePart = attachmentsSnapshot.getOrNull(index) ?: return
    updateUiInternal { it.copy(attachments = it.attachments.filterIndexed { i, _ -> i != index }) }
    launchInternal {
        if (removed.localPathOrNull()?.let { messageRepo.isAttachmentReferenced(it) } == true) return@launchInternal
        discardPending(hostApplication, listOf(removed))
    }
}

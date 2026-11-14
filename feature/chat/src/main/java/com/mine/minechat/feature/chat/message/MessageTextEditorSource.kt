package com.mine.minechat.feature.chat.message

import com.mine.minechat.core.editor.source.EditorSource
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

// 消息正文的编辑源：全屏编辑器里看到的/改的就是这条消息的 parts 原文。
//
// 数据归宿：保存 = 调宿主传入的 onCommit（最终落到 ChatMessageOps.onEditMessage 重写 parts）；
// 编辑器不持有任何持久状态 —— 它只是这次编辑的工作面。
//
// 为什么不订阅宿主做外部回灌：本编辑器是独立路由页，打开期间这条消息不可能被别处改写
// （列表仍被遮挡且不产生写入），订阅只会把用户正在写的草稿覆盖掉。
class MessageTextEditorSource(
    private val initialText: String,
    private val onCommit: (String) -> Unit,
    override val title: String? = null,
) : EditorSource {

    // 单次发射即可：外部不会变（见类头说明）
    override val text: Flow<String> = flowOf(initialText)

    override fun currentText(): String = initialText

    override fun updateText(text: String) = onCommit(text)
}

package com.mine.minechat.feature.chat.composer

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow

// 草稿双向同步：外部 draft（发送/切会话清空）灌回输入框，用户输入上报 ViewModel。
// 超长粘贴（插入段超阈值）交给 onLargePaste 落盘成文件附件；外部灌入用 externalSet 标记跳过，不误转文件。
@Composable
internal fun ComposerDraftSync(
    draft: String,
    textFieldState: TextFieldState,
    onDraftChange: (String) -> Unit,
    onLargePaste: ((String) -> Unit)?,
) {
    // externalSet 必须跨重组存活（两个 effect 分处不同组合），否则收集器看不到外部灌入标记
    val externalSet = remember { mutableStateOf(false) }
    // 外部草稿变化（发送清空 / 新建会话清空）→ 同步回输入框
    LaunchedEffect(draft) {
        if (textFieldState.text.toString() != draft) {
            externalSet.value = true
            textFieldState.setTextAndPlaceCursorAtEnd(draft)
        }
    }
    // 用户输入 → 上报 ViewModel，保持 draft 始终等于输入框内容
    LaunchedEffect(textFieldState, onLargePaste) {
        var last = textFieldState.text.toString()
        snapshotFlow { textFieldState.text.toString() }.collect { now ->
            if (externalSet.value) {
                externalSet.value = false
                last = now
                onDraftChange(now)
                return@collect
            }
            val span = if (onLargePaste != null && now.length - last.length > LargePasteThreshold) {
                insertedSpan(last, now)
            } else {
                null
            }
            if (onLargePaste != null && span != null && span.count() > LargePasteThreshold) {
                val pasted = now.substring(span.first, span.last + 1)
                val remain = now.removeRange(span.first, span.last + 1)
                externalSet.value = true // 自己这拍回灌不算用户输入
                textFieldState.setTextAndPlaceCursorAtEnd(remain)
                last = remain
                onDraftChange(remain)
                onLargePaste(pasted)
            } else {
                last = now
                onDraftChange(now)
            }
        }
    }
}

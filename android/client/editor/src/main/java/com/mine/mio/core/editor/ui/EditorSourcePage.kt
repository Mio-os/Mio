package com.mine.mio.core.editor.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.mine.mio.core.editor.doc.EditorDocument
import com.mine.mio.core.editor.format.FileKind
import com.mine.mio.core.editor.source.EditorSource

// 通用文本编辑页（EditorSource 版）：从「一段可读写文本」进编辑，不碰文件、不碰业务。
//
// 与 ContainerFileEditScreen 的分工：
//   · 本页 = 宿主给了 EditorSource（字段文本 / 任意内存文本）；
//   · 那一页 = 文件场景，自己读盘、守磁盘变化、按原编码写回。
// 二者共用同一个 AdvancedEditorPage 渲染面 —— 编辑器内核只认 EditorDocument。
//
// 编辑语义 = **草稿 + 显式保存**（2026-11-14 用户裁定）：
//   ① 进入时取一次初值建文档，之后编辑只改本地文档**不碰宿主**；
//   ② 顶栏「保存」= 写回宿主的源 + 退出；
//   ③ 未保存直接退出 = **放弃**（脏态由 AdvancedEditorPage 自己弹「放弃修改？」确认）。
// 绝不能做成「输入即写」——那会让用户返回/放弃时改动仍然生效，等于没有放弃。
//
// 也不订阅 source.text 做实时回灌：宿主在本页之上被遮挡，外部改动不可能发生；
// 订阅反而会在外部发射时把用户正在编辑的草稿覆盖掉。
@Composable
fun EditorSourcePage(
    source: EditorSource,
    onBack: () -> Unit,
) {
    // 首帧用同步值建文档：Flow 首次发射有延迟，等它会闪一帧空白
    val initialText = remember(source) { source.currentText() }
    val doc = remember(source) { EditorDocument.of(initialText) }
    var dirty by remember(source) { mutableStateOf(false) }
    // 读取 Snapshot 修订号：每次按键回灌后驱动重组，确保 lineCount / charCount / blockCount 实时同步
    val revision = doc.revision

    val state = remember(doc, revision, dirty, source.title, source.readOnly) {
        AdvancedEditorUiState(
            loading = false,
            document = doc,
            title = source.title.orEmpty(),
            kind = FileKind.Text,
            readOnly = source.readOnly,
            dirty = dirty,
            lineCount = doc.lineCount,
            charCount = doc.length,
        )
    }

    AdvancedEditorPage(
        state = state,
        // 未保存退出：脏态由骨架弹确认（放弃 = 什么都不写，源保持原样）
        onBack = onBack,
        // 保存 = 写回源 + 退出。这是唯一把改动交给宿主的时刻。
        onSave = if (source.readOnly) {
            null
        } else {
            {
                source.updateText(doc.text())
                dirty = false
                onBack()
            }
        },
        onCommitBlock = { fromLine, toLine, text ->
            doc.replaceBlock(fromLine, toLine, text)
            dirty = true
        },
    )
}

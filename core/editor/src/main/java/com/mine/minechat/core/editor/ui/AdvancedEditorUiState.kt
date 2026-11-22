package com.mine.minechat.core.editor.ui

import com.mine.minechat.core.designsystem.component.AppSnackbarNotice
import com.mine.minechat.core.editor.doc.EditorDocument
import com.mine.minechat.core.editor.format.FileKind

// 编辑器可见状态：一个页面要渲染的全部信息，Screen 只消费它、不自己算。
// 与 doc 模型分开：模型是内容真相，UiState 是「这一帧该画什么」。
//
// ⚠ 行数/字符数/脏标记刻意是**显式字段**而不是 `document?.xxx` 派生属性：
// document 是可变对象（dirty 是普通 var），`copy()` 出的新 UiState 字段全等 ⇒ 与旧值 == ⇒
// Compose 判定「参数没变」跳过重组，保存按钮/状态栏会永远停在首帧值（曾真机复现：保存点不动）。
// 每次编辑必须同步这些字段，让 equals 能感知变化。
data class AdvancedEditorUiState(
    // 加载中（读文件 + 建索引）
    val loading: Boolean = true,
    // 加载失败原因（可读文本，绝不吞掉）
    val errorText: String? = null,

    // 文档（null = 尚未加载完成）
    val document: EditorDocument? = null,

    // 标题（文件名）
    val title: String = "",
    // 文件相对路径（工作区场景用于保存）
    val relPath: String = "",

    // 文件种类（决定语法 / 等宽 / 语言名）
    val kind: FileKind = FileKind.Text,
    // 当前编码（状态栏显示；保存按它写回）
    val encodingName: String = "UTF-8",

    // 只读（三档降级里的只读档、或文件本身不可写）
    val readOnly: Boolean = false,
    // 只读原因（必须对用户可见，不能静默变只读）
    val readOnlyReason: String? = null,

    // 自动换行（大文件默认关）
    val wrap: Boolean = true,
    // 是否正在保存
    val saving: Boolean = false,
    // 一次性提示（保存成功 / 失败原因）
    val snackbar: AppSnackbarNotice? = null,

    // ── 由文档派生但必须显式存储的镜像字段（见类头说明）──
    // 行数 / 字符数（状态栏）
    val lineCount: Int = 0,
    val charCount: Int = 0,
    // 是否有未保存修改
    val dirty: Boolean = false,
) {
    // 是否可保存（只读 / 保存中 / 无修改 / 加载中 / 出错都不给保存）
    val canSave: Boolean get() = !readOnly && !saving && dirty && !loading && errorText == null
}

package com.mine.minechat.core.editor.source

import kotlinx.coroutines.flow.Flow

// 编辑数据源契约（core:editor 的对外入口）。
//
// 定位：全屏编辑器不认识任何业务，只认识「一段可读写的文本」。
// 谁来提供这段文本（世界书条目 / 记忆正文 / 工作区文件 / ……）由宿主实现本接口，
// 编辑器只通过它读、写、订阅。
//
// 三条铁律（2026-11-14 用户拍板，见 design/功能/输入框放大编辑器/数据所有权审计.md）：
//   ① **唯一真相在宿主**：本接口暴露的 text 必须是宿主原有状态的投影，
//      **不允许为适配编辑器再造一份独立的 MutableStateFlow<String>**（那等于两份草稿）。
//   ② **不含 save()**：更新文本状态 ≠ 持久化。落库/写文件由宿主自己的业务逻辑负责，
//      编辑器不得接管 —— 否则 core:editor 会被迫认识 18 种业务保存机制。
//   ③ **双向**：编辑器改动要立刻写进宿主；宿主侧变化（外部改值）也要能被编辑器观察到。
interface EditorSource {

    // 当前文本的响应式视图。宿主持有 StateFlow<UiState> 时用 map 投影，不要新建状态。
    val text: Flow<String>

    // 同步取当前值（首帧初始化用；避免 Flow 首次发射延迟导致闪空）
    fun currentText(): String

    // 实时写入（编辑器每次文本变化都调用）
    fun updateText(text: String)

    // 只读（内置预设条目等场景由宿主决定）
    val readOnly: Boolean get() = false

    // 展示标题（编辑器顶栏）。null = 用默认文案
    val title: String? get() = null
}

package com.mine.minechat.core.editor.ui

import com.mine.minechat.core.editor.format.FileKind
import com.mine.minechat.core.model.text.WindowedTextSource

// 只读浏览页状态（M1.5）：不清求"全部内容"，只持有窗口化源 + 已加载的页缓存。
//
// pageCache 的键 = 页号（0 起，每页 PAGE_LINES 行）。
// 刻意不设上限：页大小 200 行 × 约 60 字节 ≈ 12KB/页，滚 100 页也只 1.2MB；
// 真滚到几百页时用户早已离开这一屏，届时清缓存反而带来重读抖动。
data class ReadOnlyViewerUiState(
    val title: String = "",
    val relPath: String = "",
    val kind: FileKind = FileKind.Text,
    // 窗口化文本源（null = 尚未打开）
    val source: WindowedTextSource? = null,
    val encodingName: String = "UTF-8",
    // 总行数（打开时由源给出，不读全文）
    val lineCount: Int = 0,
    val loading: Boolean = true,
    // 打开失败原因（可读文本，绝不吞掉）
    val errorText: String? = null,
    // 只读原因（必须对用户可见）
    val readOnlyReason: String? = null,
    // 已加载的页：页号 → 该页的行
    val pageCache: Map<Int, List<String>> = emptyMap(),
) {
    // 该页是否已加载（UI 判占位用）
    fun isPageLoaded(page: Int): Boolean = pageCache.containsKey(page)

    // 每页固定行数（分页粒度）：200 行/页在手机上约 3~4 屏，够大且重读代价低
    companion object {
        const val PAGE_LINES = 200
    }
}

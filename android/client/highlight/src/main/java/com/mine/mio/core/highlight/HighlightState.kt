package com.mine.mio.core.highlight

// 单行结束后的跨行词法状态（不可变值类型）：
// 用于行级状态机在下一行 O(1) 续扫，并在行编辑/流式更新时通过等值判据短路传播（bail-out）。
data class HighlightState(
    internal val syntaxName: String = "",
    internal val spanId: String = "",
    internal val dynamicCloseRegex: String = "",
    internal val subState: HighlightState? = null,
) {
    val isInitial: Boolean get() = spanId.isEmpty()

    companion object {
        val Initial = HighlightState()
    }
}

// 单行高亮结果：该行的非跨行 token 序列 + 行末状态。
data class LineHighlightResult(
    val tokens: List<HighlightToken>,
    val endState: HighlightState,
)

// 整段代码的不可变行级高亮快照：供流式代码块、查看器与编辑器跨帧复用前序未变行（零重扫）。
class HighlightedCodeLines(
    val language: String,
    val lines: List<String>,
    val tokensByLine: List<List<HighlightToken>>,
    val endStates: List<HighlightState>,
) {
    val lineCount: Int get() = lines.size

    companion object {
        val Empty = HighlightedCodeLines("", emptyList(), emptyList(), emptyList())
    }
}

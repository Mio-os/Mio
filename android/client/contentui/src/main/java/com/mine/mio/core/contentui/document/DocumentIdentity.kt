package com.mine.mio.core.contentui.document

/** Opaque content identity allocated by the host; no chat model enters this module. */
data class DocumentId(val value: String)

// 语义修复模式：进行中（允许未闭围栏/半标签容错）vs 终态规范编译。
enum class CompletionMode { STREAMING_REPAIR, TERMINAL }

// 决定文档语义产物的全量配置指纹（任一字段变化触发完整重编，绝不复用不兼容旧稿）。
data class DisplayOptions(
    val markdownEnabled: Boolean = true,
    val latexEnabled: Boolean = true,
    val htmlEnabled: Boolean = true,
    val mermaidEnabled: Boolean = true,
    val skinFingerprint: Long = 0L,
    val macroFingerprint: Long = 0L,
)

// 源版本戳：chainEpoch 区分纯追加链与非追加重置（编辑/换肤/重生成）；revision 单调递增；
// monotonicAppendVerified=true 表示上游会话已证明本次为同 epoch 纯追加，编译器可免全串 startsWith 扫描。
data class SourceStamp(
    val chainEpoch: Long,
    val revision: Long,
    val completionMode: CompletionMode,
    val monotonicAppendVerified: Boolean = false,
)

// 半开 UTF-16 字符区间 [start, end)。
data class SourceSpan(val start: Int, val end: Int) {
    init {
        require(start >= 0 && end >= start) { "Invalid SourceSpan [$start, $end)" }
    }

    val length: Int get() = end - start
    val isEmpty: Boolean get() = start == end

    fun contains(offset: Int): Boolean = offset in start until end

    fun overlaps(other: SourceSpan): Boolean = start < other.end && other.start < end

    fun intersect(other: SourceSpan): SourceSpan? {
        val s = maxOf(start, other.start)
        val e = minOf(end, other.end)
        return if (s <= e) SourceSpan(s, e) else null
    }

    companion object {
        val EMPTY = SourceSpan(0, 0)
    }
}

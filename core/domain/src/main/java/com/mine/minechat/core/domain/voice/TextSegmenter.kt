package com.mine.minechat.core.domain.voice

// 长文分段器（纯函数，JVM 可测）：TTS 单次请求有长度硬上限，超限直接 400，必须先切。
// 切分按优先级：段落边界 → 句末标点 → 逗号等次级停顿 → 硬切。不合并短段、不清理文本。
internal object TextSegmenter {

    // 句末标点（保留标点本身在段尾）
    private const val SENTENCE_END = "。！？!?…"

    // 次级停顿：句子仍超长时退到这里
    private const val CLAUSE_END = "，、；：,;:"

    // 把 text 切成若干段，每段 <= maxChars；空白文本返回空列表，maxChars<=0 抛 IllegalArgumentException
    fun split(text: String, maxChars: Int): List<String> {
        require(maxChars > 0) { "分段上限必须为正数（当前 $maxChars）" }
        if (text.isBlank()) return emptyList()
        if (text.length <= maxChars) return listOf(text)

        val segments = mutableListOf<String>()
        var rest = text

        while (rest.isNotEmpty()) {
            if (rest.length <= maxChars) {
                segments += rest
                break
            }
            val window = rest.substring(0, maxChars)
            val cut = bestCut(window)
            val segment = rest.substring(0, cut)
            // 防线：cut 必须推进，否则死循环
            check(cut > 0) { "分段器未推进（cut=$cut），text.length=${text.length}, maxChars=$maxChars" }
            segments += segment
            rest = rest.substring(cut)
        }
        return segments
    }

    // 在窗口内找切点（段 = window[0, cut)）：段落边界 → 句末标点 → 次级停顿 → 硬切
    private fun bestCut(window: String): Int {
        // 1) 段落边界：找最后一个 "\n\n"，保留其在段尾
        val para = window.lastIndexOf("\n\n")
        if (para > 0) return para + 2

        // 2) 句末标点：把标点留在段尾
        val sentence = window.indexOfLast { it in SENTENCE_END }
        if (sentence > 0) return sentence + 1

        // 3) 次级停顿：逗号等，同样保留标点
        val clause = window.indexOfLast { it in CLAUSE_END }
        if (clause > 0) return clause + 1

        // 4) 全无标点：按上限硬切（避开 UTF-16 代理对，否则 emoji 会劈成两半）
        return safeHardCut(window)
    }

    // 硬切时避开代理对：窗口末位是高代理则前移一位，防止切出半个字符
    private fun safeHardCut(window: String): Int {
        val at = window.length
        if (at > 1 && window[at - 1].isHighSurrogate()) return at - 1
        return at
    }
}

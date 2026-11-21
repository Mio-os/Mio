package com.mine.minechat.core.knowledge.chunk

// 文本切块（纯函数）：段落边界优先拼接，超 chunkSize 封块；单段超长走滑动硬切（带重叠保上下文）。
// 空白文本返回空表。
object Chunker {

    const val DEFAULT_CHUNK_SIZE = 800
    const val DEFAULT_OVERLAP = 160

    fun chunk(
        text: String,
        chunkSize: Int = DEFAULT_CHUNK_SIZE,
        overlap: Int = DEFAULT_OVERLAP,
    ): List<String> {
        require(chunkSize > 0) { "chunkSize 必须为正" }
        val normalized = text.replace("\r\n", "\n").replace('\r', '\n').trim()
        if (normalized.isEmpty()) return emptyList()
        val paragraphs = normalized.split(Regex("\\n{2,}")).map { it.trim() }.filter { it.isNotEmpty() }

        val result = mutableListOf<String>()
        val buffer = StringBuilder()
        fun flush() {
            if (buffer.isNotBlank()) result += buffer.toString()
            buffer.setLength(0)
        }
        for (para in paragraphs) {
            if (para.length > chunkSize) {
                flush()
                result += windowSplit(para, chunkSize, overlap.coerceIn(0, chunkSize - 1))
                continue
            }
            val sep = if (buffer.isEmpty()) "" else "\n\n"
            if (buffer.length + sep.length + para.length > chunkSize) {
                flush()
                buffer.append(para)
            } else {
                buffer.append(sep).append(para)
            }
        }
        flush()
        return result
    }

    // 超长段硬滑窗：窗宽 chunkSize，步长 chunkSize-overlap。
    private fun windowSplit(para: String, chunkSize: Int, overlap: Int): List<String> {
        val step = chunkSize - overlap
        val out = mutableListOf<String>()
        var start = 0
        while (start < para.length) {
            val end = (start + chunkSize).coerceAtMost(para.length)
            out += para.substring(start, end)
            if (end == para.length) break
            start += step
        }
        return out
    }
}

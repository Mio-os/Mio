package com.mine.minechat.core.knowledge.chunk

/**
 * 文本切块（纯函数，JVM 单测）：段落边界优先 + 滑动窗口封顶（方案 §6.3：约 800 字 / 重叠 160，实测可调）。
 * 规则：
 *  1. 归一换行（\r\n / \r → \n），按空行切段落；
 *  2. 段落能拼则拼进当前块（段落间以空行连接），超过 [chunkSize] 才封块——块尽量落在段落边界；
 *  3. 单段超长（> chunkSize）→ 硬滑窗切：窗宽 [chunkSize]、步长 chunkSize-overlap（重叠保上下文连续）。
 * 空白文本返回空表（导入侧转「文件内容为空」FAILED，不产零块文档）。
 */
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

    /** 超长段硬滑窗：窗宽 chunkSize，每次前移 chunkSize-overlap 字（尾窗贴段尾即止）。 */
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

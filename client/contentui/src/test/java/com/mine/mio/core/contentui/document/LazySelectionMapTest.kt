package com.mine.mio.core.contentui.document

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 验证 MarkdownSourceMap.s2ToS3 懒求值：
// 1) 流式全量与增量编译阶段绝不提前构建 s2ToS3 选区映射（0 额外块树遍历）；
// 2) 首次访问 sourceMap.s2ToS3 或 s3ToS1 时按不可变块快照精确求值并缓存结果。
class LazySelectionMapTest {

    @Test
    fun streamingCompileDefersSelectionMapUntilExplicitlyAccessed() {
        val compiler = ChatDocumentCompiler()
        val id = DocumentId("thinking-lazy")
        val opts = DisplayOptions(markdownEnabled = true, latexEnabled = true, htmlEnabled = true)

        val part1 = "第一段 **加粗** 和 `code`\n\n- 列表项 1\n- 列表项 2\n\n"
        val doc1 = compiler.compile(id, SourceStamp(1L, 1L, CompletionMode.STREAMING_REPAIR), opts, part1)
        assertFalse(doc1.sourceMap.isSelectionMapBuilt, "首次流式编译不应提前构建 s2ToS3")

        val part2 = part1 + "第二段普通文本追加"
        val doc2 = compiler.compile(id, SourceStamp(1L, 2L, CompletionMode.STREAMING_REPAIR), opts, part2)
        assertFalse(doc2.sourceMap.isSelectionMapBuilt, "尾段增量编译不应提前构建 s2ToS3")

        val part3 = part2 + "继续纯文本追加"
        val doc3 = compiler.compile(id, SourceStamp(1L, 3L, CompletionMode.STREAMING_REPAIR), opts, part3)
        assertFalse(doc3.sourceMap.isSelectionMapBuilt, "ActiveTail 快速追加不应提前构建 s2ToS3")

        // 触发按需访问后精确求值
        val s2ToS3 = doc3.sourceMap.s2ToS3
        assertTrue(doc3.sourceMap.isSelectionMapBuilt)
        assertTrue(s2ToS3.toLength > 0)
        val expected = buildS2ToS3Map(doc3.blocks, doc3.sourceMap.s1ToS2.toLength)
        assertEquals(expected.edits, s2ToS3.edits)
        assertEquals(expected.toLength, s2ToS3.toLength)
    }
}

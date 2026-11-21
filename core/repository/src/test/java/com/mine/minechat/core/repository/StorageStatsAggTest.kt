package com.mine.minechat.core.repository

import com.mine.minechat.core.database.dao.PartFilePathRow
import com.mine.minechat.core.database.dao.PartUsageAggRow
import com.mine.minechat.core.domain.repository.GalleryImageStorage
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.net.URI

// accumulateStorageStats 归纳单测：同一组列对不同 type 含义不同（文本行是真字节/字符数，
// 图片行是 path 串长度必须忽略），在此钉死；type 字面量按落库 wire 值写死
class StorageStatsAggTest {

    private fun agg(
        type: String,
        partCount: Int,
        byteTotal: Long = 0L,
        charTotal: Long = 0L,
        id: String = "a1",
        name: String = "助手1",
        avatar: String = "av1",
    ) = PartUsageAggRow(type, partCount, byteTotal, charTotal, id, name, avatar)

    private fun file(type: String, path: String, id: String = "a1") = PartFilePathRow(type, path, id)

    // 造与 Android Uri.fromFile 同形态的 url（file:// + 百分号转义路径）；
    // 不能用 File.toURI() 代替——Windows 上产出的形态不进解码分支，用例会假绿
    private fun androidFileUrlOf(f: File): String {
        val p = f.absolutePath.replace(File.separatorChar, '/')
        val rooted = if (p.startsWith("/")) p else "/$p"
        return URI("file", "", rooted, null).toASCIIString()
    }

    @Test
    fun `文本类三种 type 合并累加且按助手分组`() {
        val stats = accumulateStorageStats(
            aggRows = listOf(
                agg("text", 1, byteTotal = 100, charTotal = 40),
                agg("thinking", 1, byteTotal = 50, charTotal = 20),
                agg("tool", 1, byteTotal = 25, charTotal = 10),
                agg("text", 1, byteTotal = 7, charTotal = 3, id = "a2", name = "助手2", avatar = "av2"),
            ),
            fileRows = emptyList(),
            gallery = GalleryImageStorage(0, 0L),
        )

        assertEquals(182L, stats.textBytes)
        assertEquals(73L, stats.textCharCount)
        assertEquals(175L, stats.assistantUsages[0].textBytes, "text+thinking+tool 三行按助手合并（100+50+25）")
        assertEquals(7L, stats.assistantUsages[1].textBytes)
        assertEquals("助手1", stats.assistantUsages[0].assistantName)
    }

    @Test
    fun `图库计数独立于消息图片引用数和路径长度`() {
        val stats = accumulateStorageStats(
            // path 串被 SQL 顺手 SUM 了长度，必须一分不计入
            aggRows = listOf(
                agg("image", partCount = 3, byteTotal = 39, charTotal = 39),
                agg("document", partCount = 2, byteTotal = 26, charTotal = 26),
            ),
            fileRows = emptyList(),
            gallery = GalleryImageStorage(4, 128L),
        )

        assertEquals(0L, stats.textBytes, "图片/文件的 path 长度不得计入文本字节")
        assertEquals(0L, stats.textCharCount, "图片/文件的 path 长度不得计入字符数")
        assertEquals(128L, stats.imageBytes)
        assertEquals(0L, stats.documentBytes)
        assertEquals(4, stats.imageCount)
        assertEquals(2, stats.documentCount)
    }

    @Test
    fun `助手图片占用按实有文件统计而图库总量独立`() {
        val real = File.createTempFile("phase5-agg", ".bin")
        try {
            real.writeBytes(ByteArray(2048))
            val stats = accumulateStorageStats(
                aggRows = listOf(agg("image", partCount = 2)),
                fileRows = listOf(
                    file("image", "file://${real.absolutePath}"),
                    file("image", "${real.absolutePath}.does-not-exist"),
                ),
                gallery = GalleryImageStorage(1, 4096L),
            )

            assertEquals(4096L, stats.imageBytes)
            assertEquals(1, stats.imageCount)
            assertEquals(2048L, stats.assistantUsages.single().imageBytes)
        } finally {
            real.delete()
        }
    }

    @Test
    fun `百分号转义的附件 url 解码后计入真实字节数`() {
        // 空格 + 中文 + `+` 同时出现：Uri.fromFile 只转义前两者
        val real = File.createTempFile("phase5 我的+附件", ".bin")
        try {
            real.writeBytes(ByteArray(4096))
            val url = androidFileUrlOf(real)

            // 前置断言：本用例必须真的踩在「转义形态」上，否则解码分支测不到却依旧绿
            assertTrue(url.contains("%"), "前置条件：url 应含百分号转义，实际=$url")
            assertFalse(
                File(url.removePrefix("file://")).exists(),
                "前置条件：裸剥前缀（改前形态）应指向不存在的路径，否则本用例区分不了修复前后",
            )

            val stats = accumulateStorageStats(
                aggRows = listOf(agg("document", partCount = 1)),
                fileRows = listOf(file("document", url)),
                gallery = GalleryImageStorage(0, 0L),
            )

            assertEquals(4096L, stats.documentBytes, "转义 url 解码后应计出真实磁盘字节数")
            assertEquals(4096L, stats.assistantUsages.single().documentBytes)
        } finally {
            real.delete()
        }
    }

    @Test
    fun `非 file 协议 url 计零不抛`() {
        val stats = accumulateStorageStats(
            aggRows = listOf(agg("image", partCount = 2)),
            fileRows = listOf(
                file("image", "https://example.com/a%20b.png"),
                file("image", "content://media/external/images/1"),
            ),
            gallery = GalleryImageStorage(2, 0L),
        )

        assertEquals(0L, stats.assistantUsages.single().imageBytes)
        assertEquals(0L, stats.imageBytes)
        assertEquals(2, stats.imageCount)
    }

    @Test
    fun `文件行归属助手取不到时不抛且总数照计`() {
        val real = File.createTempFile("phase5-agg", ".bin")
        try {
            real.writeBytes(ByteArray(10))
            val stats = accumulateStorageStats(
                aggRows = listOf(agg("text", 1, byteTotal = 5, charTotal = 5, id = "a1")),
                // 文件行指向一个聚合行里不存在的助手（并发删除才能造出的形态）
                fileRows = listOf(file("document", "file://${real.absolutePath}", id = "ghost")),
                gallery = GalleryImageStorage(0, 0L),
            )

            assertEquals(10L, stats.documentBytes, "总数照计")
            assertEquals(1, stats.assistantUsages.size, "不为幽灵助手建账")
            assertEquals(0L, stats.assistantUsages.single().documentBytes)
        } finally {
            real.delete()
        }
    }

    @Test
    fun `未知 type 只建账不累加`() {
        val stats = accumulateStorageStats(
            aggRows = listOf(agg("video", partCount = 7, byteTotal = 999, charTotal = 999, id = "a9")),
            fileRows = emptyList(),
            gallery = GalleryImageStorage(0, 0L),
        )

        assertEquals(0L, stats.textBytes)
        assertEquals(0, stats.imageCount)
        assertEquals(0, stats.documentCount)
        val usage = stats.assistantUsages.single()
        assertEquals("a9", usage.assistantId)
        assertTrue(usage.totalBytes == 0L, "未知 type 不进任何桶，但助手仍出现在列表里（同改前语义）")
    }
}
package com.mine.minechat.core.domain.variable

import com.mine.minechat.core.model.WorldBook
import com.mine.minechat.core.model.WorldBookEntry
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * [VariableEnablement] 启用判定测试（对拍 `variable_def.ts:316-317` + `is_extra_model_supported.ts:12`）：
 * 标记 = 标题里的 `[mvu_update]` / `[mvu_plot]`，大小写不敏感、子串、禁用条目照算。
 */
class VariableEnablementTest {

    private fun entry(title: String, enabled: Boolean = true) =
        WorldBookEntry(entryId = title.hashCode().toString(), title = title, enabled = enabled)

    private fun book(vararg entries: WorldBookEntry, enabled: Boolean = true) =
        WorldBook(id = "b${entries.hashCode()}", name = "书", entries = entries.toList(), enabled = enabled)

    private fun check(vararg books: WorldBook) = VariableEnablement.isUpdateEnabled(books.toList())

    @Test
    fun `无书即未启用`() {
        assertFalse(check())
    }

    @Test
    fun `无标记的条目不启用`() {
        assertFalse(check(book(entry("变量规则"), entry("好感度设定"))))
    }

    @Test
    fun `mvu_update 标记启用`() {
        assertTrue(check(book(entry("[mvu_update]"))))
    }

    @Test
    fun `mvu_plot 标记同样启用`() {
        assertTrue(check(book(entry("[mvu_plot]"))))
    }

    @Test
    fun `大小写不敏感`() {
        assertTrue(check(book(entry("[MVU_UPDATE]"), entry("[Mvu_Plot]"))))
    }

    @Test
    fun `标记夹在标题中间是子串命中`() {
        assertTrue(check(book(entry("变量更新规则 [mvu_update] 蓝灯"))))
    }

    @Test
    fun `禁用条目照算`() {
        // 宿主 entries.some 无启用态过滤（is_extra_model_supported.ts:12）：启用判定是「卡声明了 MVU」的静态事实
        assertTrue(check(book(entry("[mvu_update]", enabled = false))))
    }

    @Test
    fun `书级 enabled 是休眠字段不参与判定`() {
        assertTrue(check(book(entry("[mvu_update]"), enabled = false)))
    }

    @Test
    fun `多书任一命中即启用`() {
        val plain = book(entry("无标记"))
        val marked = book(entry("[mvu_update]"))
        assertTrue(check(plain, marked))
        assertFalse(check(plain, book(entry("还是无标记"))))
    }

    @Test
    fun `只查标题不查正文`() {
        // 宿主 test 的是 entry.comment（= 本端条目标题）；正文里写标记不算声明
        val contentOnly = WorldBookEntry(entryId = "1", title = "规则", content = "[mvu_update] 伪装")
        assertFalse(check(book(contentOnly)))
    }
}

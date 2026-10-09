package com.mine.minechat.core.domain.variable

import com.mine.minechat.core.model.VariableUpdateStatus
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * 变量引擎：**集合两族** —— `_.insert`/`_.assign`（`update_variables.ts:1022-1288`）与
 * `_.delete`/`_.remove`/`_.unset`（`:1290-1493`）。
 *
 * 这两族最容易踩的三处：插入 vs 覆盖由**参数类型**（数字 vs 字符串）决定、对象合并是 lodash 深合并、
 * 删除的第 2 参在数组上是「下标或值」的二选一。
 */
class VariableEngineCollectionTest {

    // ===== _.insert / _.assign =====

    @Test
    fun `insert 两参把值追加到数组尾部`() {
        assertVariableDocument(
            """{"items":[1,2]}""",
            """{"items":[1]}""",
            "<UpdateVariable>_.insert('items', 2);</UpdateVariable>",
        )
    }

    @Test
    fun `insert 三参数字下标是插入而不是覆盖`() {
        // update_variables.ts:1213：`splice(idx,0,v)`
        assertVariableDocument(
            """{"items":[9,1,2]}""",
            """{"items":[1,2]}""",
            "<UpdateVariable>_.insert('items', 0, 9);</UpdateVariable>",
        )
    }

    @Test
    fun `insert 三参字符串下标是原地覆盖`() {
        // update_variables.ts:1226：字符串键不满足 `typeof === 'number'` ⇒ 走 `collection[key] = v`
        assertVariableDocument(
            """{"items":[9,2]}""",
            """{"items":[1,2]}""",
            """<UpdateVariable>_.insert('items', "0", 9);</UpdateVariable>""",
        )
    }

    @Test
    fun `insert 两参对象走深合并且长数组尾部保留`() {
        // lodash `_.merge`：`{a:[1,2,3]}` + `{a:[9]}` → `{a:[9,2,3]}`
        assertVariableDocument(
            """{"a":[9,2,3],"b":2}""",
            """{"a":[1,2,3],"b":1}""",
            """<UpdateVariable>_.insert('', {"a": [9], "b": 2});</UpdateVariable>""",
        )
    }

    @Test
    fun `assign 是 insert 的别名`() {
        // update_variables.ts:888-896
        assertVariableDocument(
            """{"items":[1,2]}""",
            """{"items":[1]}""",
            "<UpdateVariable>_.assign('items', 2);</UpdateVariable>",
        )
    }

    @Test
    fun `insert 目标是原语时拒绝`() {
        val result = applyVariables("""{"hp":3}""", "<UpdateVariable>_.insert('hp', 9);</UpdateVariable>")
        assertEquals(VariableUpdateStatus.ParseError, result.status)
    }

    @Test
    fun `insert 目标路径不存在时拒绝`() {
        // MVU 把 undefined 当原语拒绝（`_.isObject(undefined) === false`），不会顺手建层
        val result = applyVariables("{}", "<UpdateVariable>_.insert('items', 1);</UpdateVariable>")
        assertEquals(VariableUpdateStatus.ParseError, result.status)
    }

    // ===== _.delete =====

    @Test
    fun `delete 一参删掉整个节点`() {
        assertVariableDocument("""{"mp":1}""", """{"hp":3,"mp":1}""", "<UpdateVariable>_.delete('hp');</UpdateVariable>")
    }

    @Test
    fun `unset 是 delete 的别名`() {
        assertVariableDocument("""{"mp":1}""", """{"hp":3,"mp":1}""", "<UpdateVariable>_.unset('hp');</UpdateVariable>")
    }

    @Test
    fun `delete 两参对非数字目标按深度相等删数组元素`() {
        // update_variables.ts:1443-1445：非数字目标走 `_.isEqual` 值匹配
        assertVariableDocument(
            """{"items":["a","c"]}""",
            """{"items":["a","b","c"]}""",
            """<UpdateVariable>_.delete('items', "b");</UpdateVariable>""",
        )
    }

    @Test
    fun `delete 两参对数字目标按下标删数组元素`() {
        // 同一个命令位置，数字与非数字是两条完全不同的语义（:1440-1445）
        assertVariableDocument(
            """{"items":[1,2]}""",
            """{"items":[1,2,3]}""",
            "<UpdateVariable>_.delete('items', 2);</UpdateVariable>",
        )
    }

    @Test
    fun `delete 一参删数组元素走快车道`() {
        assertVariableDocument(
            """{"items":[1,3]}""",
            """{"items":[1,2,3]}""",
            "<UpdateVariable>_.delete('items[1]');</UpdateVariable>",
        )
    }

    @Test
    fun `delete 越界下标拒绝且数据不变`() {
        // update_variables.ts:1448 + :1487-1490：`0 <= idx < length` 不成立 ⇒ 报错不动
        val result = applyVariables("""{"items":[1,2]}""", "<UpdateVariable>_.delete('items', 9);</UpdateVariable>")
        assertEquals(VariableUpdateStatus.ParseError, result.status)
    }
}
package com.mine.minechat.core.domain.variable

import com.mine.minechat.core.model.VariableUpdateStatus
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/**
 * 变量引擎：**JSONPatch 方言 + 结局折算**。
 *
 * 补丁那条路径的每一环都反直觉：op 是小写英文单词而不是命令名、路径不能走 `pathFix`、
 * 未闭合的补丁块会把**它之后的整段正文**遮掉。
 */
class VariableEnginePatchTest {

    // ===== JSONPatch 方言 =====

    @Test
    fun `补丁的 delta 与 remove 两种 op`() {
        assertVariableDocument(
            """{"hp":12,"mp":1}""",
            """{"hp":10,"mp":1,"tmp":9}""",
            """
            <JsonPatch>
            [
              {"op": "delta", "path": "/hp", "value": 2},
              {"op": "remove", "path": "/tmp"}
            ]
            </JsonPatch>
            """.trimIndent(),
        )
    }

    @Test
    fun `补丁路径里的点号是字面量不是分隔符`() {
        // jsonPatchPathToCommandPath + 跳过 pathFix（update_variables.ts:824-831）
        assertVariableDocument(
            """{"主角.备注":"x"}""",
            """{"主角.备注":null}""",
            """<JsonPatch>[{"op": "replace", "path": "/主角.备注", "value": "x"}]</JsonPatch>""",
        )
    }

    @Test
    fun `补丁的 move 是静默空操作`() {
        // 主 switch 没有 move 分支（:928-1631）：不报错、不改数据，但命令确实「执行」了
        val result = applyVariables("""{"a":1}""", """<JsonPatch>[{"op": "move", "from": "/a", "to": "/b"}]</JsonPatch>""")
        assertEquals(VariableUpdateStatus.Ok, result.status)
        assertEquals("""{"a":1}""", result.statData)
    }

    @Test
    fun `未知 op 静默丢弃`() {
        // MVU 的 op 映射没有 default 分支 ⇒ copy/test 不产生任何命令，也不报错
        val result = applyVariables("""{"a":1}""", """<JsonPatch>[{"op": "copy", "path": "/a", "from": "/a"}]</JsonPatch>""")
        assertEquals(VariableUpdateStatus.NoCommands, result.status)
        assertNull(result.statData)
    }

    @Test
    fun `未闭合的补丁块把它之后的正文一起遮蔽`() {
        // update_variables.ts:474-480 + structured_update.ts:229-230
        val result = applyVariables(
            "{}",
            "<JsonPatch>[{\"op\":\"replace\",\"path\":\"/a\",\"value\":1}]\n" +
                "<UpdateVariable>_.set('b', 2);</UpdateVariable>",
        )
        assertEquals(VariableUpdateStatus.ParseError, result.status)
        assertNull(result.statData, "未闭合补丁之后的一切（含更新块里的命令）都不该执行")
    }

    @Test
    fun `补丁里长得像命令的字符串不会被再执行一次`() {
        assertVariableDocument(
            """{"note":"_.set('hacked', 1);"}""",
            """{"note":"old"}""",
            """<JsonPatch>[{"op": "replace", "path": "/note", "value": "_.set('hacked', 1);"}]</JsonPatch>""",
        )
    }

    @Test
    fun `YAML 形的补丁块也能解析`() {
        // §5.9 第 11 条收口：MVU 的级联含 YAML（parseString），YAML 写法的补丁不再解析失败
        assertVariableDocument(
            """{"hp":12}""",
            """{"hp":10}""",
            "<JsonPatch>\n- op: delta\n  path: /hp\n  value: 2\n</JsonPatch>",
        )
    }

    // ===== 结局折算 =====

    @Test
    fun `部分成功记 Partial 且成功的那几条要落库`() {
        // MVU 是「跳过失败的一条、继续跑后面的」，不是整批回滚（:869-880）
        val result = applyVariables("""{"hp":3}""", "<UpdateVariable>_.set('hp', 5); _.set('missing', 1);</UpdateVariable>")
        assertEquals(VariableUpdateStatus.Partial, result.status)
        assertEquals("""{"hp":5}""", result.statData)
        assertEquals(1, result.rejections.size)
    }

    @Test
    fun `全部失败记 ParseError 且不写快照`() {
        val result = applyVariables("{}", "<UpdateVariable>_.set('a', 1); _.set('b', 2);</UpdateVariable>")
        assertEquals(VariableUpdateStatus.ParseError, result.status)
        assertNull(result.statData)
    }

    @Test
    fun `上一份快照损坏时拒绝执行`() {
        val result = applyVariables("{ 这不是 JSON", "<UpdateVariable>_.set('a', 1);</UpdateVariable>")
        assertEquals(VariableUpdateStatus.ParseError, result.status)
        assertNull(result.statData)
    }

    @Test
    fun `raw_update 留档更新块原文`() {
        val result = applyVariables("""{"hp":0}""", "前言\n<UpdateVariable>_.set('hp', 1);</UpdateVariable>\n后记")
        assertEquals("<UpdateVariable>_.set('hp', 1);</UpdateVariable>", result.rawUpdate)
    }
}
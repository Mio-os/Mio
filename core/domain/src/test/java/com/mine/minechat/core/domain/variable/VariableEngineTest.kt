package com.mine.minechat.core.domain.variable

import com.mine.minechat.core.model.VariableUpdateStatus
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * 变量引擎：**命令提取边界 + `_.set` + `_.add` + 值求值级联**（M1 的 L1 层）。
 * 集合两族见 `VariableEngineCollectionTest`，JSONPatch 与结局折算见 `VariableEnginePatchTest`。
 *
 * 多数用例的 `previous` 里已经放好了目标键 —— 这不是为了省事，而是 MVU 的硬规则：
 * `_.set`/`_.add` 的路径**必须已存在**，否则整条命令被跳过（`update_variables.ts:933-938` /
 * `:1497-1505`）。真实卡片靠 `[initvar]` 先把路径铺出来，所以预置键恰好就是真实初值的样子。
 */
class VariableEngineTest {

    // ===== 命令提取的边界 =====

    @Test
    fun `没有块也没有命令是正常态`() {
        val result = applyVariables(null, "今天天气不错，什么都没发生。")
        assertEquals(VariableUpdateStatus.NoCommands, result.status)
        assertNull(result.statData)
    }

    @Test
    fun `有块但一条有效命令都没有是事故`() {
        val result = applyVariables("{}", "<UpdateVariable>\n这里没有命令\n</UpdateVariable>")
        assertEquals(VariableUpdateStatus.ParseError, result.status)
        assertNull(result.statData, "事故楼不写新快照")
    }

    @Test
    fun `思考区里的命令不执行`() {
        // MVU 把 think/thinking/reasoning/analysis/analyze 整段遮蔽（模型常在思考里演示命令）
        assertVariableDocument(
            """{"mp":3}""",
            """{"mp":0}""",
            " thinking\n_.set('mp', 999);\n\n<UpdateVariable>_.set('mp', 3);</UpdateVariable>",
        )
    }

    @Test
    fun `命令值里含括号和分号也能正确配对`() {
        // 这就是 MVU 放弃正则、改用括号计数的原因（update_variables.ts:432-439）
        assertVariableDocument(
            """{"note":"a _.set('x',null); b"}""",
            """{"note":""}""",
            """<UpdateVariable>_.set('note', "a _.set('x',null); b");</UpdateVariable>""",
        )
    }

    // ===== _.set =====

    @Test
    fun `set 写入普通值`() {
        assertVariableDocument("""{"hp":10}""", """{"hp":0}""", "<UpdateVariable>_.set('hp', 10);</UpdateVariable>")
    }

    @Test
    fun `set 路径不存在时拒绝且不建层`() {
        val result = applyVariables("{}", "<UpdateVariable>_.set('a.b', 1);</UpdateVariable>")
        assertEquals(VariableUpdateStatus.ParseError, result.status)
        assertNull(result.statData)
    }

    @Test
    fun `set 保留 VWD 的描述位只改值位`() {
        // update_variables.ts:954-970：`[值, 描述]` 只改 [0]
        assertVariableDocument(
            """{"hp":[5,"生命值"]}""",
            """{"hp":[3,"生命值"]}""",
            "<UpdateVariable>_.set('hp', 5);</UpdateVariable>",
        )
    }

    @Test
    fun `set 旧值是数字时新值字符串会被转成数字`() {
        // update_variables.ts:971-976
        assertVariableDocument("""{"hp":7}""", """{"hp":3}""", "<UpdateVariable>_.set('hp', '7');</UpdateVariable>")
    }

    @Test
    fun `set 数字强转失败时拒绝而不是写入 null`() {
        // MVU 会写入 NaN → JSON.stringify 成 null（静默把数字位变成 null）；本端有意拒绝（D10）
        val result = applyVariables("""{"hp":3}""", "<UpdateVariable>_.set('hp', 'abc');</UpdateVariable>")
        assertEquals(VariableUpdateStatus.ParseError, result.status)
        assertNull(result.statData)
    }

    @Test
    fun `set 根路径整体替换文档`() {
        // update_variables.ts:979-981
        assertVariableDocument(
            """{"a":1}""",
            """{"old":true}""",
            """<UpdateVariable>_.set('', {"a": 1});</UpdateVariable>""",
        )
    }

    // ===== _.add =====

    @Test
    fun `add 做数值增量并保留 VWD 描述`() {
        // update_variables.ts:1586-1590
        assertVariableDocument(
            """{"hp":[5,"生命值"]}""",
            """{"hp":[3,"生命值"]}""",
            "<UpdateVariable>_.add('hp', 2);</UpdateVariable>",
        )
    }

    @Test
    fun `add 做纯数值增量`() {
        assertVariableDocument("""{"hp":5}""", """{"hp":3}""", "<UpdateVariable>_.add('hp', 2);</UpdateVariable>")
    }

    @Test
    fun `add 的增量必须是数字`() {
        val result = applyVariables("""{"hp":3}""", "<UpdateVariable>_.add('hp', '2');</UpdateVariable>")
        assertEquals(VariableUpdateStatus.ParseError, result.status)
    }

    @Test
    fun `add 不做字符串拼接`() {
        // 源码里布尔取反与字符串拼接都没有实现（toggle 测试整段被注释）
        val result = applyVariables("""{"name":"a"}""", "<UpdateVariable>_.add('name', 2);</UpdateVariable>")
        assertEquals(VariableUpdateStatus.ParseError, result.status)
    }

    // ===== 求值级联 =====

    @Test
    fun `单引号对象按 JSON5 解析`() {
        assertVariableDocument(
            """{"obj":{"a":1}}""",
            """{"obj":null}""",
            "<UpdateVariable>_.set('obj', {'a': 1});</UpdateVariable>",
        )
    }

    @Test
    fun `四则表达式被求值`() {
        assertVariableDocument("""{"hp":5}""", """{"hp":0}""", "<UpdateVariable>_.set('hp', 2 + 3);</UpdateVariable>")
    }

    @Test
    fun `裸词按字符串写入而不是被当成 JSON`() {
        // 回归：kotlinx 的 `parseToJsonElement` 会把裸 token 当字符串收下（`isString=false`），
        // 若照抄它的宽容，单引号分支/四则分支/mathjs 拒绝分支会全部变成死代码
        assertVariableDocument(
            """{"name":"hello"}""",
            """{"name":""}""",
            "<UpdateVariable>_.set('name', hello);</UpdateVariable>",
        )
    }

    @Test
    fun `超出四则的表达式拒绝而不是退化成字符串`() {
        // D10：MVU 能算 sqrt(16)=4；本端必须拒绝，否则变量槽里会躺一个字符串 "sqrt(16)"
        val result = applyVariables("""{"hp":0}""", "<UpdateVariable>_.set('hp', sqrt(16));</UpdateVariable>")
        assertEquals(VariableUpdateStatus.ParseError, result.status)
        assertNull(result.statData)
        assertTrue(result.rejections.any { it.contains("mathjs") }, "拒绝原因必须可读：${result.rejections}")
    }
}
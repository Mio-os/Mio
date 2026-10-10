package com.mine.minechat.core.domain.variable

import com.mine.minechat.core.model.VariableUpdateStatus
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * [InitVarLoader]：`variable_init.ts` 移植的**语义级**测试——每条用例对着 KDoc 里的一条编号语义。
 * 书序一律由调用方传入（全局在前），loader 只认传入序。
 */
class InitVarLoaderTest {

    private fun load(
        greeting: String = "",
        globals: List<InitVarLoader.Source> = emptyList(),
        privates: List<InitVarLoader.Source> = emptyList(),
        resolve: (String) -> String = { it },
    ) = InitVarLoader.load(greeting, globals, privates, resolve)

    private fun source(bookId: String, title: String, content: String) =
        InitVarLoader.Source(bookId, title, content)

    private fun assertData(expected: String, result: VariableEngine.InitResult?) {
        assertTrue(result != null, "应为非 null 结果")
        assertEquals(Json.parseToJsonElement(expected), Json.parseToJsonElement(result!!.statData))
    }

    // ===== 语义 1：无启用书 ⇒ 早退 =====

    @Test
    fun `无任何书直接返回 null`() {
        assertNull(load(greeting = "<initvar>\n x: 1\n</initvar>"))
    }

    // ===== 语义 2/3：条目匹配、块壳/围栏/宏 =====

    @Test
    fun `块壳提取加围栏剥离`() {
        val content = "前置说明\n<initvar>\n```yaml\nhp: 3\n```\n</initvar>\n后置说明"
        assertData("""{"hp":3}""", load(privates = listOf(source("p1", "[InitVar]", content))))
    }

    @Test
    fun `没有块壳则整条内容当初始值`() {
        assertData("""{"hp":3}""", load(privates = listOf(source("p1", "[initvar]", "hp: 3"))))
    }

    @Test
    fun `标题不含标记的条目被跳过`() {
        assertNull(load(privates = listOf(source("p1", "普通条目", "hp: 3"))))
    }

    @Test
    fun `禁用与否由调用方决定这里照收`() {
        // MVU :271 只看 comment；enabled 在 Source 里根本不存在 ⇒ 禁用条目由调用方一并传入
        assertData("""{"hp":3}""", load(privates = listOf(source("p1", "[INITVAR] 初始值", "hp: 3"))))
    }

    @Test
    fun `条目内容过宏`() {
        val result = load(
            privates = listOf(source("p1", "[initvar]", "name: {{user}}")),
            resolve = { it.replace("{{user}}", "Alice") },
        )
        assertData("""{"name":"Alice"}""", result)
    }

    // ===== 语义 4：书内 correctlyMerge（深合并 + 数组整体替换）=====

    @Test
    fun `书内两条目深合并且数组整体替换`() {
        val entries = listOf(
            source("p1", "[initvar]", "主角:\n  好感度: 0\n  标签: [a, b]"),
            source("p1", "[initvar] 二段", "主角:\n  好感度: 5\n  标签: [c]"),
        )
        // correctlyMerge：数组被 [c] 整体替换（不是按下标合并成 [c,b]）
        assertData("""{"主角":{"好感度":5,"标签":["c"]}}""", load(privates = entries))
    }

    // ===== 语义 5：跨书浅合并、已有优先（先扫的书赢）=====

    @Test
    fun `跨书浅合并且先扫的全局书顶层赢`() {
        assertData(
            """{"a":1,"b":2,"c":3}""",
            load(
                globals = listOf(source("g1", "[initvar]", "a: 1\nb: 2")),
                privates = listOf(source("p1", "[initvar]", "a: 9\nc: 3")),
            ),
        )
    }

    // ===== 语义 4/6 的失败面 =====

    @Test
    fun `条目解析失败整书弃其他书继续`() {
        // `[1, 2` 是跨不过去的坏流式（裸词补引号也救不回未闭合）
        val result = load(
            globals = listOf(source("g1", "[initvar]", "hp: 3")),
            privates = listOf(source("p1", "[initvar]", "hp: [1, 2")),
        )
        assertData("""{"hp":3}""", result)
    }

    @Test
    fun `全军覆没时写 ParseError 空数据行`() {
        val result = load(privates = listOf(source("p1", "[initvar]", "!!!坏数据!!!")))
        assertTrue(result != null)
        assertEquals("", result!!.statData)
        assertEquals(VariableUpdateStatus.ParseError, result.status)
    }

    @Test
    fun `平凡结果不写行`() {
        // 书存在但没有任何 [initvar] 条目、开场白也空 ⇒ 不写行（M1 简化）
        assertNull(load(privates = listOf(source("p1", "普通", "正文而已"))))
    }

    // ===== 语义 6：开场白级块 =====

    @Test
    fun `开场白块整体替换且全局书重新垫底私有书跳过`() {
        val result = load(
            greeting = "你好！<initvar>\nx: 9\n</initvar>",
            globals = listOf(source("g1", "[initvar]", "g: 1")),
            privates = listOf(source("p1", "[initvar]", "p: 2")),
        )
        assertData("""{"g":1,"x":9}""", result)
        // 账本序 = 扫描序（全局书在前）
        assertEquals("""{"g1":[],"p1":[]}""", result!!.initializedLorebooks)
    }

    @Test
    fun `开场白块全失败则不覆盖`() {
        val result = load(
            greeting = "<initvar>\n!!!坏!!!\n</initvar>",
            globals = listOf(source("g1", "[initvar]", "g: 1")),
        )
        assertData("""{"g":1}""", result)
    }

    @Test
    fun `开场白多个块依次合并`() {
        val result = load(
            greeting = "<initvar>\na: 1\n</initvar> 中间 <initvar>\nb: 2\n</initvar>",
            privates = listOf(source("p1", "[initvar]", "ignored: 1")),
        )
        assertData("""{"a":1,"b":2}""", result)
    }

    // ===== 语义 7/8：开场白 UpdateVariable 与状态 =====

    @Test
    fun `开场白更新块在初值之上执行`() {
        // ⚠ 私有书初值被开场白块**整体替换丢弃**（MVU :180 覆盖后只重跑全局书）——故无 unused 键
        val result = load(
            greeting = "<initvar>\nhp: 3\n</initvar>\n正文\n<UpdateVariable>_.set('hp', 5);</UpdateVariable>",
            privates = listOf(source("p1", "[initvar]", "unused: 0")),
        )
        assertData("""{"hp":5}""", result)
        assertEquals(VariableUpdateStatus.Ok, result!!.status)
        assertEquals("<UpdateVariable>_.set('hp', 5);</UpdateVariable>", result.rawUpdate)
    }

    @Test
    fun `无任何命令时状态是 Initialized`() {
        val result = load(privates = listOf(source("p1", "[initvar]", "hp: 3")))
        assertEquals(VariableUpdateStatus.Initialized, result!!.status)
        assertNull(result.rawUpdate)
    }

    @Test
    fun `账本记全部参与的书`() {
        val result = load(
            globals = listOf(source("g1", "[initvar]", "g: 1"), source("g2", "无标记", "x: 1")),
            privates = listOf(source("p1", "[initvar]", "p: 2")),
        )
        assertEquals("""{"g1":[],"g2":[],"p1":[]}""", result!!.initializedLorebooks)
    }
}
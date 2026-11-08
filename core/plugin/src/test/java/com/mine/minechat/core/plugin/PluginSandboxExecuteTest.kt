package com.mine.minechat.core.plugin

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.test.assertFailsWith

// M0 样例执行：纯 JS 计算 / JSON 处理 / 桥白名单——插件脚本的基本执行形态与宿主能力收口。
class PluginSandboxExecuteTest {

    @Test
    fun `字符串加工与函数定义`() {
        val result = PluginSandbox().execute(
            """
            function greet(name) { return '你好, ' + name + '!'; }
            greet('MineChat');
            """.trimIndent(),
        )
        assertEquals("你好, MineChat!", result, "函数定义与字符串拼接（样例：字符串加工类）")
    }

    @Test
    fun `JSON 解析与序列化`() {
        val result = PluginSandbox().execute(
            """
            var obj = JSON.parse('{"name":"天气工具","params":{"city":"东京"}}');
            obj.params.city = '大阪';
            JSON.stringify(obj);
            """.trimIndent(),
        )
        assertTrue(result.toString().contains("大阪"), "JSON 处理（样例：参数解析类）")
        assertTrue(result.toString().contains("天气工具"))
    }

    @Test
    fun `桥白名单——注册件可调且收参`() {
        val received = mutableListOf<List<String>>()
        val sandbox = PluginSandbox()
        val result = sandbox.execute(
            "mc_echo('a', 'b');",
            bridges = mapOf(
                "mc_echo" to PluginBridge { args ->
                    received += args
                    args.joinToString("-")
                },
            ),
        )
        assertEquals("a-b", result, "注册过的桥可调，参数按序收达 Kotlin 侧")
        assertEquals(listOf(listOf("a", "b")), received)
    }

    @Test
    fun `未注册的宿主能力不可见`() {
        val sandbox = PluginSandbox()
        val result = sandbox.execute(
            "typeof mc_secret;",
            bridges = mapOf("mc_echo" to PluginBridge { "ok" }),
        )
        assertEquals("undefined", result, "白名单外一律 undefined——宿主能力零泄漏")
    }

    @Test
    fun `脚本抛错转可读异常`() {
        val e = assertFailsWith<PluginSandboxException> {
            PluginSandbox().execute("null.x;")
        }
        assertTrue(e.message!!.contains("插件脚本执行失败"), "脚本错误统一收敛为可读异常出口")
    }

    @Test
    fun `末表达式为 undefined 时返回 null`() {
        val result = PluginSandbox().execute("var a = 1;")
        assertEquals(null, result, "无值产物归一为 null（工具层契约）")
    }
}

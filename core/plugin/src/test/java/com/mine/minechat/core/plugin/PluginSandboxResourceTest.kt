package com.mine.minechat.core.plugin

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.test.assertFailsWith

// M0 资源耗尽防线（方案 D8 第三层）：死循环被指令预算掐断、墙钟超时兜底、正常脚本零误伤。
class PluginSandboxResourceTest {

    @Test
    fun `死循环被指令预算掐断`() {
        val sandbox = PluginSandbox(instructionBudget = 1_000_000, timeoutMs = 60_000)
        val start = System.currentTimeMillis()
        val e = assertFailsWith<PluginSandboxException> {
            sandbox.execute("while (true) { }")
        }
        assertTrue(e.message!!.contains("指令预算"), "预算耗尽给可读文案")
        val elapsed = System.currentTimeMillis() - start
        assertTrue(elapsed < 10_000, "死循环在秒级内被掐断（实测 ${elapsed}ms），不拖死宿主")
    }

    @Test
    fun `墙钟超时兜底掐断长跑脚本`() {
        val sandbox = PluginSandbox(instructionBudget = Int.MAX_VALUE, timeoutMs = 300)
        val start = System.currentTimeMillis()
        val e = assertFailsWith<PluginSandboxException> {
            sandbox.execute(
                """
                var s = 'x';
                while (true) { s = s + s; if (s.length > 100000) { s = 'x'; } }
                """.trimIndent(),
            )
        }
        assertTrue(e.message!!.contains("超时"), "墙钟超时给可读文案")
        val elapsed = System.currentTimeMillis() - start
        assertTrue(elapsed < 5_000, "超时在毫秒级精度生效（实测 ${elapsed}ms）")
    }

    @Test
    fun `正常脚本不受预算与超时影响`() {
        val sandbox = PluginSandbox(instructionBudget = 10_000_000, timeoutMs = 10_000)
        val result = sandbox.execute(
            """
            var total = 0;
            for (var i = 0; i < 100000; i++) { total += i; }
            total;
            """.trimIndent(),
        )
        assertTrue((result as Number).toDouble() == 4_999_950_000.0, "10 万次循环正常跑完（预算内零误伤）")
    }
}

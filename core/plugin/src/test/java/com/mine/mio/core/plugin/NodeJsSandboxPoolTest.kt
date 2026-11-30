package com.mine.mio.core.plugin

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// Node.js 常驻沙箱池单测（P1-4）：验证同插件复用单进程免冷启、桥 RPC 往返、evict 即时重建与死循环超时强杀。
class NodeJsSandboxPoolTest {

    @Test
    fun `同插件连续调用复用常驻Worker进程且RPC桥正常往返`() = runBlocking {
        val engine = NodeJsSandboxEngine()
        try {
            val script = """
                let counter = 0;
                async function onHook(x) {
                  counter += 1;
                  const echoed = await __mio_call("echo", [String(x)]);
                  return counter + ":" + echoed;
                }
            """.trimIndent()
            val key = PluginSandboxKey("p_pool", "v1", "echo")
            val bridges = mapOf("echo" to PluginBridge { args -> "host:${args.firstOrNull().orEmpty()}" })

            val r1 = engine.executePooled(key, script, "p_pool.js", bridges, null, "onHook('a')", 10_000L)
            val r2 = engine.executePooled(key, script, "p_pool.js", bridges, null, "onHook('b')", 10_000L)
            val r3 = engine.executePooled(key, script, "p_pool.js", bridges, null, "onHook('c')", 10_000L)

            assertEquals("1:host:a", r1)
            assertEquals("2:host:b", r2)
            assertEquals("3:host:c", r3)
            assertEquals(1, engine.pool.spawnCount.get(), "连续 3 次钩子必须复用同一个常驻 Node 进程")

            // evict 后下次调用必须重建新进程（counter 归零）
            engine.evict("p_pool")
            val r4 = engine.executePooled(key, script, "p_pool.js", bridges, null, "onHook('d')", 10_000L)
            assertEquals("1:host:d", r4)
            assertEquals(2, engine.pool.spawnCount.get())
        } finally {
            engine.close()
        }
    }

    @Test
    fun `常驻Worker遭遇死循环超时后强杀并自动重建自愈`() = runBlocking {
        val engine = NodeJsSandboxEngine()
        try {
            val script = """
                function run(hang) {
                  if (hang) { while (true) {} }
                  return "alive";
                }
            """.trimIndent()
            val key = PluginSandboxKey("p_hang", "v1", "")

            assertEquals("alive", engine.executePooled(key, script, "p_hang.js", emptyMap(), null, "run(false)", 5_000L))
            val err = assertThrows(PluginSandboxException::class.java) {
                runBlocking { engine.executePooled(key, script, "p_hang.js", emptyMap(), null, "run(true)", 300L) }
            }
            assertTrue(err.message.orEmpty().contains("超时"))

            // 强杀淘汰后再次调用应重建新进程并恢复正常
            assertEquals("alive", engine.executePooled(key, script, "p_hang.js", emptyMap(), null, "run(false)", 5_000L))
            assertEquals(2, engine.pool.spawnCount.get())
        } finally {
            engine.close()
        }
    }
}

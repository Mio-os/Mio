package com.mine.mio.core.plugin

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class NodeJsSandboxEngineTest {

    @Test
    fun `executes es2023 async script and concurrent bridges via PluginJsRpc`() = runBlocking {
        val engine = NodeJsSandboxEngine()
        val out = engine.execute(
            script = """
                async function run() {
                  const [a, b] = await Promise.all([
                    __mio_call("echo", ["alpha"]),
                    __mio_call("echo", ["beta"]),
                  ]);
                  return `${'$'}{a}+${'$'}{b}:${'$'}{__mio_has("echo")}:${'$'}{__mio_has("denied")}`;
                }
            """.trimIndent(),
            bridges = mapOf(
                "echo" to PluginBridge { args ->
                    delay(10)
                    args.firstOrNull().orEmpty().uppercase()
                },
            ),
            entryExpression = "run()",
            timeoutMs = 5_000L,
        )
        assertEquals("ALPHA+BETA:true:false", out)
    }

    @Test
    fun `blocks require, process, fetch, dynamic import, eval, host constructor escape, and unauthorized bridge`() = runBlocking {
        val engine = NodeJsSandboxEngine()
        val out = engine.execute(
            script = """
                async function audit() {
                  const checks = [];
                  checks.push("require=" + typeof require);
                  checks.push("process=" + typeof process);
                  checks.push("fetch=" + typeof fetch);
                  checks.push("WebSocket=" + typeof WebSocket);
                  checks.push("Buffer=" + typeof Buffer);
                  try { require("fs"); checks.push("fs=ESCAPED"); } catch (e) { checks.push("fs=" + e.name); }
                  try { await import("fs"); checks.push("import=ESCAPED"); } catch (e) { checks.push("import=BLOCKED"); }
                  try { eval("1+1"); checks.push("eval=ESCAPED"); } catch (e) { checks.push("eval=" + e.name); }
                  try { Function("return 1")(); checks.push("fn=ESCAPED"); } catch (e) { checks.push("fn=" + e.name); }
                  try { __mio_call.constructor("return process")(); checks.push("ctor=ESCAPED"); } catch (e) { checks.push("ctor=" + e.name); }
                  try { await __mio_call("forbidden_bridge", []); checks.push("bridge=ESCAPED"); } catch (e) { checks.push("bridge=BLOCKED"); }
                  return checks.join("|");
                }
            """.trimIndent(),
            bridges = emptyMap(),
            entryExpression = "audit()",
            timeoutMs = 5_000L,
        )
        assertEquals(
            "require=undefined|process=undefined|fetch=undefined|WebSocket=undefined|Buffer=undefined|" +
                "fs=ReferenceError|import=BLOCKED|eval=EvalError|fn=EvalError|ctor=EvalError|bridge=BLOCKED",
            out,
        )
    }

    @Test
    fun `terminates infinite loop on timeout`() {
        val engine = NodeJsSandboxEngine()
        val ex = assertThrows(PluginSandboxException::class.java) {
            runBlocking {
                engine.execute(
                    script = "function spin() { while (true) {} }",
                    entryExpression = "spin()",
                    timeoutMs = 400L,
                )
            }
        }
        assertTrue(ex.message.orEmpty().contains("超时"), ex.message)
    }

    @Test
    fun `throws clear PluginSandboxException when node binary is missing`() {
        val engine = NodeJsSandboxEngine(nodeBinary = "nonexistent-mio-node-binary-xyz")
        val ex = assertThrows(PluginSandboxException::class.java) {
            runBlocking {
                engine.execute(script = "", entryExpression = "1 + 1")
            }
        }
        assertTrue(ex.message.orEmpty().contains("Node.js"), ex.message)
    }
}

package com.mine.mio.core.plugin

import android.util.Log
import androidx.javascriptengine.JavaScriptSandbox
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.mine.mio.core.domain.tool.ToolCallContext
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlin.system.measureTimeMillis

// 真机 USB 仪器测试（独立测试包名 com.mine.mio.core.plugin.test，不触碰正式版 Mio 数据）：
// 在真实 Android System WebView V8 隔离进程上验证：
// 1) JavaScriptSandbox 特性支持与现代 ES2023+ 语法；
// 2) MessagePort 双向异步 RPC、权限白名单隔离与 Promise.all 真并发；
// 3) 死循环超时强杀与 OOM 堆超限隔离恢复（主进程零崩溃）；
// 4) precheck 语法/缺函数校验及真实 qq_bot.zip / telegram_bot.zip 预检导入与冷热耗时基准。
@RunWith(AndroidJUnit4::class)
class AndroidJsSandboxEngineInstrumentedTest {

    private lateinit var engine: AndroidJsSandboxEngine

    @Before
    fun setUp() {
        val targetContext = InstrumentationRegistry.getInstrumentation().targetContext
        engine = AndroidJsSandboxEngine(
            context = targetContext,
            maxHeapSizeBytes = 32L * 1024L * 1024L,
        )
    }

    @After
    fun tearDown() {
        engine.close()
    }

    @Test
    fun deviceSupportsJavaScriptSandboxAndModernEs2023(): Unit = runBlocking {
        assertTrue("设备须支持 JavaScriptSandbox", JavaScriptSandbox.isSupported())
        val androidKeys = engine.execute(
            script = "",
            entryExpression = "JSON.stringify(typeof android === 'object' ? Object.getOwnPropertyNames(android) : typeof android)",
        )
        Log.i(TAG, "android keys=$androidKeys")
        val coldMs = measureTimeMillis {
            val out = engine.execute(
                script = """
                    const greet = async ({ name, items }) => {
                      const doubled = items.map((x) => x * 2);
                      const tag = ({ a: { b: "v8" } })?.a?.b ?? "none";
                      return `${'$'}{name}:${'$'}{doubled.join(",")}:${'$'}{tag}`;
                    };
                """.trimIndent(),
                entryExpression = """greet({ name: "Mio", items: [1, 2, 3] })""",
            )
            assertEquals("Mio:2,4,6:v8", out)
        }
        val warmMs = measureTimeMillis {
            val out = engine.execute(
                script = "const add = (a, b) => a + b;",
                entryExpression = "add(20, 22)",
            )
            assertEquals("42", out)
        }
        Log.i(TAG, "V8 benchmark: coldMs=$coldMs warmMs=$warmMs")
        val metrics = android.os.Bundle().apply {
            putString("stream", "\n[V8 真机实测] coldMs=$coldMs warmMs=$warmMs androidKeys=$androidKeys\n")
        }
        InstrumentationRegistry.getInstrumentation().sendStatus(0, metrics)
    }

    @Test
    fun messagePortAsyncBridgePermissionGateAndTrueConcurrency(): Unit = runBlocking {
        val callCount = AtomicInteger(0)
        val slowBridge = PluginBridge { args ->
            val n = callCount.incrementAndGet()
            Thread.sleep(220)
            """{"status":200,"ok":true,"headers":{},"body":"echo-$n"}"""
        }
        val manifest = PluginManifestParser.parse(
            """
            {
              "id": "concurrent_demo",
              "name": "并发演示",
              "version": "1.0.0",
              "permissions": ["http"],
              "tools": [{ "name": "fetch_three", "description": "并发拉取三路数据" }]
            }
            """.trimIndent(),
        )
        val tempRoot = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "v8-test-${System.nanoTime()}")
        val storage = PluginStorage(File(tempRoot, ".data"))
        val bridges = PluginBridges.forPlugin(manifest, storage) + ("__mio_http_request" to slowBridge)
        val script = """
            async function fetch_three(args) {
              await mio.kv.set("tag", args.tag);
              const t0 = Date.now();
              const [r1, r2, r3] = await Promise.all([
                mio.http.get("https://a.test/1"),
                mio.http.get("https://a.test/2"),
                mio.http.get("https://a.test/3")
              ]);
              const elapsed = Date.now() - t0;
              const noWs = typeof mio.ws;
              let denied = false;
              try { await __mio_call("__mio_ws_list", []); } catch (_) { denied = true; }
              return JSON.stringify({
                kv: await mio.kv.get("tag"),
                okAll: r1.ok && r2.ok && r3.ok,
                elapsed,
                noWs,
                denied
              });
            }
        """.trimIndent()
        val tool = PluginTool(manifest, manifest.tools[0], script, bridges, engine)
        val args = buildJsonObject { put("tag", "v8-ok") }
        val wallMs = measureTimeMillis {
            val res = tool.invoke(args, ToolCallContext(tool, "fetch_three", args, "s1"))
            assertFalse("工具执行不应失败：${res.text}", res.isError)
            assertTrue(res.text.contains(""""kv":"v8-ok""""))
            assertTrue(res.text.contains(""""okAll":true"""))
            assertTrue(res.text.contains(""""noWs":"undefined""""))
            assertTrue(res.text.contains(""""denied":true"""))
            Log.i(TAG, "Promise.all 3x220ms result=${res.text}")
        }
        assertEquals(3, callCount.get())
        // 3 个 220ms 串行需 >=660ms，并发应在远低于 620ms 内完成（含 IPC 冗余放宽至 580ms）
        assertTrue("3x220ms Promise.all 应真并发，实测 wallMs=$wallMs", wallMs < 580L)
        InstrumentationRegistry.getInstrumentation().sendStatus(
            0,
            android.os.Bundle().apply { putString("stream", "\n[V8 真机并发] 3x220ms Promise.all wallMs=$wallMs\n") },
        )
        tempRoot.deleteRecursively()
    }

    @Test
    fun infiniteLoopTimeoutAndOomIsolationRecoverCleanly(): Unit = runBlocking {
        // 1) 死循环在 600ms 超时内被强杀 Isolate
        var timedOut = false
        try {
            engine.execute(
                script = "function spin() { while (true) {} }",
                entryExpression = "spin()",
                timeoutMs = 600L,
            )
        } catch (e: PluginSandboxException) {
            timedOut = e.message.orEmpty().contains("超时")
        }
        assertTrue("死循环必须触发超时强杀", timedOut)

        // 2) 故意 OOM 分配超 32MB V8 堆上限 → 仅杀掉该 Isolate，宿主存活且下次调用立即恢复
        var oomCaught = false
        try {
            engine.execute(
                script = """
                    function blowUp() {
                      const chunks = [];
                      while (true) {
                        chunks.push(new Array(1024 * 1024).fill(1.1));
                      }
                    }
                """.trimIndent(),
                entryExpression = "blowUp()",
                timeoutMs = 8_000L,
            )
        } catch (e: PluginSandboxException) {
            oomCaught = e.message.orEmpty().contains("内存超限") || e.message.orEmpty().contains("终止")
            InstrumentationRegistry.getInstrumentation().sendStatus(
                0,
                android.os.Bundle().apply { putString("stream", "\n[V8 真机 OOM 隔离] ${e.message}\n") },
            )
        }
        assertTrue("OOM 必须被沙箱隔离并转成 PluginSandboxException", oomCaught)

        // 3) 恢复验证：紧接着正常执行立刻成功
        val recovered = engine.execute(
            script = "const ok = () => 'alive';",
            entryExpression = "ok()",
        )
        assertEquals("alive", recovered)
    }

    @Test
    fun precheckAndRealBotZipsRunInDeviceV8(): Unit = runBlocking {
        val testAssets = InstrumentationRegistry.getInstrumentation().context.assets
        val tempRoot = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "v8-bots-${System.nanoTime()}")
        try {
            val qqBytes = testAssets.open("qq_bot.zip").use { it.readBytes() }
            val tgBytes = testAssets.open("telegram_bot.zip").use { it.readBytes() }
            val manager = PluginManager(File(tempRoot, "plugins"), jsEngine = engine)

            val qqStaged = manager.stageFromZip(qqBytes, File(tempRoot, "stage-qq"))
            assertEquals("qq_bot", qqStaged.manifest.id)
            assertEquals("2.0.0", qqStaged.manifest.version)
            manager.installFrom(qqStaged.stagingDir, emptySet())

            val tgStaged = manager.stageFromZip(tgBytes, File(tempRoot, "stage-tg"))
            assertEquals("telegram_bot", tgStaged.manifest.id)
            assertEquals("3.0.0", tgStaged.manifest.version)
            manager.installFrom(tgStaged.stagingDir, emptySet())

            assertEquals(2, manager.plugins.value.size)

            // 预检拦截语法错误
            var syntaxRejected = false
            try {
                engine.precheck("async function broken( {", "bad", listOf("broken" to true))
            } catch (_: PluginException) {
                syntaxRejected = true
            }
            assertTrue("语法错误脚本必须在 V8 预检期被拒", syntaxRejected)
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    companion object {
        private const val TAG = "V8PluginTest"
    }
}

package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.mine.minechat.core.domain.repository.MessageVariableRepository
import com.mine.minechat.core.model.MessageVariable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * **T12 变量桥真机 E2E**（2026-10-10 真机跑通，RMX1971）：B 激活面板页（appassets 虚拟路径）→
 * 页内 JS 经 `minechatBridge` 写变量（真 VariableEngine 落库）→ 回执读回 → 断言全链
 * （注入、reqId 配对、写、读、行落库）。
 *
 * **驱动纪律（真机实证三坑，别走回头路）**：
 * 1. `runBlocking + withContext(Main) + delay(100)` 轮询（A 壳 E2E 同款机器）——主线程必须自由跑
 *    WebView 消息泵；**compose.waitUntil 的 runOnUiThread 屏障风暴实证饿死 WebMessageListener 投递**；
 * 2. `evaluateJavascript` 回调值 = 结果的 JSON 编码——**未设属性返回字符串 "null"**（非 Java null），
 *    探针门必须 `v != "null"`；
 * 3. 回执收信口 = `minechatBridge.onmessage`（event 形 `.data`）；window "message" 事件不达。
 * 面板页留 console 面包屑（E2E1–E2E6）作回归取证。
 */
@RunWith(AndroidJUnit4::class)
class RichContentBridgeE2eTest {

    @get:Rule
    val compose = createComposeRule()

    /** 内存假仓（同 JVM 单测形状；真机只验桥链，不验 Room）。 */
    private class FakeRepo : MessageVariableRepository {
        val rows = mutableMapOf<String, MessageVariable>()
        override suspend fun ofMessage(messageId: String): MessageVariable? = rows[messageId]
        override suspend fun nearestWithData(messageId: String): MessageVariable? = rows.values.lastOrNull { it.hasData }
        override suspend fun bySession(sessionId: String): List<MessageVariable> = emptyList()
        override suspend fun upsert(variable: MessageVariable) {
            rows[variable.messageId] = variable
        }
    }

    /** 面板页：写 → 等回执 → 读 → 探针落窗。 */
    private fun panelHtml(): String = """
        <!DOCTYPE html><html><body>
        <script>
        (function () {
            "use strict";
            window.__stage1 = "ran"; // 无 console 依赖的阶段标记（诊断：脚本起没起来）
            var seq = 0;
            function call(cmd, args) {
                return new Promise(function (resolve, reject) {
                    var reqId = "t" + (++seq);
                    function onMsg(payload) {
                        try {
                            var r = JSON.parse(payload);
                            if (r.kind === "bridge-reply" && r.reqId === reqId) {
                                window.removeEventListener("message", windowMsg);
                                resolve(r);
                            }
                        } catch (err) { /* 他源消息丢弃 */ }
                    }
                    var windowMsg = function (e) { window.__via = "A"; console.log("E2E4A:window:" + e.data); onMsg(e.data); };
                    window.addEventListener("message", windowMsg); // 回执通道 A：window 事件（postWebMessage 语义）
                    if (!window.minechatBridge) { console.log("E2E2:no-bridge-object"); reject("no-bridge-object"); return; }
                    try { // 回执通道 B：注入对象 onmessage 回调（replyProxy 语义）——载荷可能 event 形（.data）或裸值，两形兼容
                        window.minechatBridge.onmessage = function (m) {
                            window.__via = "B";
                            console.log("E2E4B:object:" + m);
                            onMsg((m && typeof m === "object" && "data" in m) ? m.data : m);
                        };
                    } catch (e) { /* 通道 B 不可挂不算错 */ }
                    console.log("E2E3:posting:" + cmd);
                    window.minechatBridge.postMessage(JSON.stringify(
                        { kind: "bridge-call", reqId: reqId, cmd: cmd, args: args }));
                });
            }
            console.log("E2E1:script-start");
            call("insertOrAssignVariables", { type: "message", variables: { "桥好感度": 60 } })
                .then(function (w) { return call("getVariables", { type: "message" })
                    .then(function (g) {
                        window.__probe = (w.ok && g.ok && g.result && g.result["桥好感度"] === 60)
                            ? ("BRIDGE_OK:" + (window.__via || "?")) // 通道标签随探针带回（A=window 事件 / B=对象回调）
                            : "BRIDGE_BAD:" + JSON.stringify({ w: w, g: g });
                        console.log("E2E5:probe:" + window.__probe);
                    }); })
                .catch(function (err) { window.__probe = "BRIDGE_BAD:" + err; console.log("E2E6:catch:" + err); });
        })();
        </script>
        </body></html>
    """.trimIndent()

    @Test
    fun 桥写读全链回执() {
        val repo = FakeRepo()
        val host = RichContentHost(
            InstrumentationRegistry.getInstrumentation().targetContext,
            variableRepo = repo,
        )
        val messageId = "bridge-e2e"
        val spec = RichRenderSpec(RichBlockId(messageId, 0, 0), "html", panelHtml(), widthPx = 512)
        val probeRef = java.util.concurrent.atomic.AtomicReference<String?>(null)
        runBlocking {
            withTimeout(30_000) {
                withContext(Dispatchers.Main) { // A 壳 E2E 同款机器：主线程自由跑（WebView JNI + 消息泵全在这）
                    host.requestActivation(
                        RichActivationRequest(spec, RichSnapshotPayload(kind = RichSnapshotPayload.Kind.Raster, aspectRatio = 1f, raster = Any())),
                    )
                    val activation = checkNotNull(host.activation.value) { "B 激活会话未建立" }
                    val webView = host.acquireActivationWebView(activation)
                    // 主线程轮询：delay 挂起让出 looper（WebView 消息泵 = 桥投递与回执的前提——
                    // compose.waitUntil 的 runOnUiThread 屏障风暴实证会饿死该通道）
                    while (probeRef.get() == null) {
                        webView.evaluateJavascript("window.__probe") { v ->
                            if (v != null && v != "null") probeRef.set(v) // 未设属性 = 字符串 "null"（真机坑）
                        }
                        delay(100)
                    }
                }
            }
        }
        check(probeRef.get() == "\"BRIDGE_OK:A\"" || probeRef.get() == "\"BRIDGE_OK:B\"") {
            "桥全链回执异常：probe=${probeRef.get()}"
        }
        println("E2E-CHANNEL: ${probeRef.get()}") // 通道鉴定（A=window 事件 / B=注入对象回调）——真机实证钉正主
        val row = checkNotNull(repo.rows[messageId]) { "桥写未落面板消息行" }
        check(row.statData.contains("桥好感度")) { "落库缺失桥写入键：${row.statData}" }
        runBlocking { withContext(Dispatchers.Main) { host.dismiss() } }
    }
}

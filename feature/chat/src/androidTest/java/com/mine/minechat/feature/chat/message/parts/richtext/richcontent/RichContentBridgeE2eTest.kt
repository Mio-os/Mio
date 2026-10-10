package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.mine.minechat.core.domain.repository.MessageVariableRepository
import com.mine.minechat.core.model.MessageVariable
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * **T12 变量桥真机 E2E**：B 激活层直载面板页 → 页内 JS 经 `minechatBridge` 写变量 → 回执读回
 * → 断言桥全链（注入对象存在、reqId 配对、写落库、读回新值）。
 *
 * ⚠ **未实测记录（2026-10-10）**：装机通道 PMS 故障期（RMX1971 侧 adb 装 test APK 报 -99，
 * 见台账 T11 记录）——本文件随修复后的整队回归补跑（package=…richcontent 全量）。
 * 驱动纪律 = evaluateJavascript 探针轮询（compose waitUntil 同府上真机测试）。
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
            var seq = 0;
            function call(cmd, args) {
                return new Promise(function (resolve, reject) {
                    var reqId = "t" + (++seq);
                    function onMsg(e) {
                        try {
                            var r = JSON.parse(e.data);
                            if (r.kind === "bridge-reply" && r.reqId === reqId) {
                                window.removeEventListener("message", onMsg);
                                resolve(r);
                            }
                        } catch (err) { /* 他源消息丢弃 */ }
                    }
                    window.addEventListener("message", onMsg);
                    if (!window.minechatBridge) { reject("no-bridge-object"); return; }
                    window.minechatBridge.postMessage(JSON.stringify(
                        { kind: "bridge-call", reqId: reqId, cmd: cmd, args: args }));
                });
            }
            call("insertOrAssignVariables", { type: "message", variables: { "桥好感度": 60 } })
                .then(function (w) { return call("getVariables", { type: "message" })
                    .then(function (g) {
                        window.__probe = JSON.stringify({
                            write: w.ok, value: g.ok && g.result && g.result["桥好感度"],
                        });
                    }); })
                .catch(function (err) { window.__probe = "error:" + err; });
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
        host.requestActivation(
            RichActivationRequest(spec, RichSnapshotPayload(kind = RichSnapshotPayload.Kind.Raster, aspectRatio = 1f, raster = Any())),
        )
        val activation = checkNotNull(host.activation.value) { "B 激活会话未建立" }
        val webView = host.acquireActivationWebView(activation)

        var probe: String? = null
        compose.waitUntil(timeoutMillis = 30_000) {
            // 探针轮询：evaluateJavascript 回调在主线程异步落窗（页面已离场 = 恒 null ⇒ 走超时口）
            webView.evaluateJavascript("window.__probe") { value -> if (value != null) probe = value }
            probe != null
        }
        check(probe == "{\"write\":true,\"value\":60}") { "桥全链回执异常：probe=$probe" }
        val row = checkNotNull(repo.rows[messageId]) { "桥写未落面板消息行" }
        check(row.statData.contains("桥好感度")) { "落库缺失桥写入键：${row.statData}" }
        host.dismiss()
    }
}

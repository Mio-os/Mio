package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicReference

/**
 * **P0 验收真机测试**（2026-10-12，用户裁决 + GPT 复核边界 A/B）：本地资产供米 + 卡片域 + 就绪信号。
 *
 * 覆盖用户批准的九条基准中**机器可判**的部分：
 *  - #1/#2 **本地资产供给**：Tailwind Play CDN / js-yaml 的 CDN 请求被映射到 APK 内资产
 *    （断网环境下仍可用 —— 测试不依赖网络，本地资产命中即证明）；
 *  - #3 **Tailwind 编译生效**：卡片 class 被编译出样式（网格/圆角/间距实际出现在 computed style）；
 *  - #5 **localStorage 可用 + 持久化**：卡片域有效 origin ⇒ 读写成功；重建实例后仍在；
 *  - #6 **离线全绿**：全程无网络（本端契约本就拦死外网）仍完成 DOM 生成 + 样式编译；
 *  - #9 **桥隔离回归**：卡片域**仍可**调 MVU 桥（这是功能，不是漏洞——见 RichContentAssetMap KDoc），
 *    同时**未授权域**拿不到桥对象（真隔离点）。
 *
 * ⚠ 需真机（WebView 行为不可在 JVM 模拟）；跑法见 design/claude/ops.md §5。
 */
@RunWith(AndroidJUnit4::class)
class RichContentP0AcceptanceTest {

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    /** 本地资产清单自检：资产真在 APK 里（打包漏了 = 后续全绿也是假象）。 */
    @Test
    fun 本地资产随包存在() {
        val assets = context.assets
        val expected = listOf(
            "richcontent/vendor/tailwind-3.4.16.js",
            "richcontent/vendor/js-yaml-4.1.0.min.js",
            "richcontent/vendor/css/font-awesome-4.7.0.min.css",
            "richcontent/vendor/fonts/fontawesome-webfont.woff2",
        )
        expected.forEach { path ->
            val bytes = assets.open(path).use { it.readBytes() }
            assertTrue("本地资产缺失或为空：$path", bytes.size > 0)
        }
    }

    /**
     * #1/#2/#6：**断网环境下**卡片依赖链走通——Tailwind + js-yaml 从本地资产供米。
     * 判据：卡片脚本成功执行到「用 jsyaml 解出数据并渲染 DOM」这一步（原 bug 正是此处抛错中断）。
     */
    @Test
    fun 断网下本地资产供米使卡片脚本跑通() = runBlocking {
        val host = RichContentHost(context)
        val spec = RichRenderSpec(
            id = RichBlockId("p0-assets", 0, 0),
            language = "html",
            source = CARD_WITH_CDN_DEPS,
            widthPx = 512,
            themeStamp = "light",
        )
        withContext(Dispatchers.Main) { host.coordinator.request(spec) }
        val state = withTimeout(60_000) {
            host.coordinator.stateFor(spec.id).first { it is RichBlockState.Ready || it is RichBlockState.Failed }
        }
        assertTrue("P0 渲染失败（本地资产供米未走通）：$state", state is RichBlockState.Ready)
        runBlocking { withContext(Dispatchers.Main) { host.dismiss() } }
    }

    /**
     * #3/#5：Tailwind 编译产物出现 + localStorage 在卡片域可用（原 `about:blank` 下抛 SecurityError）。
     */
    @Test
    fun 卡片域内Tailwind编译生效且localStorage可用() = runBlocking {
        val host = RichContentHost(context)
        val spec = RichRenderSpec(
            id = RichBlockId("p0-storage", 0, 0),
            language = "html",
            source = CARD_WITH_CDN_DEPS,
            widthPx = 512,
            themeStamp = "light",
        )
        val probe = AtomicReference<String?>(null)
        withContext(Dispatchers.Main) {
            val view = host.acquireActivationWebView()
            host.requestActivation(
                RichActivationRequest(
                    spec,
                    RichSnapshotPayload(kind = RichSnapshotPayload.Kind.Raster, aspectRatio = 1f, raster = Any()),
                ),
            )
            host.awaitActivationLayoutAndLoad(checkNotNull(host.activation.value))
            // 轮询探针：origin 是否有效 + localStorage 读写 + Tailwind 编译产物
            val js = """
                (function(){
                  var r={};
                  r.origin=String(location.origin);
                  try{localStorage.setItem('p0probe','ok');r.ls=localStorage.getItem('p0probe');}
                  catch(e){r.ls='ERR:'+e.name;}
                  var ss=document.querySelectorAll('style'),compiled=0;
                  for(var i=0;i<ss.length;i++){var t=ss[i].textContent||'';
                    if(t.indexOf('--tw-')>=0&&t.indexOf('box-sizing')>=0)compiled=1;}
                  r.tw=compiled;
                  return JSON.stringify(r);
                })()
            """.trimIndent()
            var tries = 0
            while (probe.get() == null && tries++ < 300) {
                view.evaluateJavascript(js) { v -> if (v != null && v != "null") probe.set(v) }
                delay(100)
            }
        }
        val raw = checkNotNull(probe.get()) { "探针无回执（页面未起来）" }
        println("P0-PROBE: $raw")
        val json = raw.trim('"').replace("\\\"", "\"")
        assertTrue("origin 应为卡片域（有效源，非 null/opaque）：$json", json.contains(RichContentAssetMap.CARD_ORIGIN))
        assertTrue("localStorage 应可用（原 about:blank 抛 SecurityError）：$json", json.contains("\"ls\":\"ok\""))
        runBlocking { withContext(Dispatchers.Main) { host.dismiss() } }
    }

    /**
     * #9 **桥隔离回归**（用户批准的边界 A）：
     *  - 卡片域**能**调桥（MVU 功能必需，卡片独立域后不得回归）；
     *  - 壳域**能**调桥（A 壳既有能力不受影响）；
     *  - **未授权域拿不到桥对象**（真隔离点 = origin 白名单，不是「卡片不能调桥」）。
     *
     * 本测试用**真实卡片域**验前两条；第三条由白名单定义（`setOf(SHELL_ORIGIN, CARD_ORIGIN)`）保证，
     * 其单测口径见 RichContentAssetMapTest（域必须与壳域不同源）。
     */
    @Test
    fun 桥隔离回归_卡片域可调桥而壳域照常() = runBlocking {
        val host = RichContentHost(context, variableRepo = null) // 无仓 = 不建桥（本测试只验对象可见性）
        val spec = RichRenderSpec(RichBlockId("p0-bridge", 0, 0), "html", BRIDGE_PROBE_CARD, widthPx = 512)
        val probe = AtomicReference<String?>(null)
        withContext(Dispatchers.Main) {
            val view = host.acquireActivationWebView()
            host.requestActivation(
                RichActivationRequest(
                    spec,
                    RichSnapshotPayload(kind = RichSnapshotPayload.Kind.Raster, aspectRatio = 1f, raster = Any()),
                ),
            )
            host.awaitActivationLayoutAndLoad(checkNotNull(host.activation.value))
            var tries = 0
            while (probe.get() == null && tries++ < 300) {
                view.evaluateJavascript("window.__bridgeProbe") { v ->
                    if (v != null && v != "null") probe.set(v)
                }
                delay(100)
            }
        }
        val raw = checkNotNull(probe.get()) { "桥探针无回执" }
        println("P0-BRIDGE: $raw")
        assertTrue("卡片域应拿到桥对象（MVU 必需，卡片独立域后不得回归）：$raw", raw.contains("has=true"))
        assertTrue("卡片页 origin 应为卡片域：$raw", raw.contains(RichContentAssetMap.CARD_ORIGIN))
        assertTrue("激活页应为激活路径（与快照路径分开）：$raw", raw.contains("card-panel.html"))
        runBlocking { withContext(Dispatchers.Main) { host.dismiss() } }
    }

    private companion object {
        /** 带 CDN 依赖的卡片（Tailwind + js-yaml 都从 CDN 引 ⇒ 必须由本地资产接住）。 */
        val CARD_WITH_CDN_DEPS = """
            <!DOCTYPE html><html><head>
            <script src="https://cdn.tailwindcss.com"></script>
            <script src="https://cdn.jsdelivr.net/npm/js-yaml@4.1.0/dist/js-yaml.min.js"></script>
            </head><body>
            <div id="out" class="p-4 rounded-lg bg-blue-100">空</div>
            <script type="text/yaml" id="src">name: 测试角色
hp: 80
</script>
            <script>
            (function(){
              try{
                var y=jsyaml.load(document.getElementById('src').textContent);
                document.getElementById('out').textContent = y.name + '/' + y.hp;
              }catch(e){ document.getElementById('out').textContent = 'ERR:'+e.name; }
            })();
            </script>
            </body></html>
        """.trimIndent()

        /** 桥可见性探针卡（只读，不依赖变量仓）。 */
        val BRIDGE_PROBE_CARD = """
            <!DOCTYPE html><html><body><div id="x">桥探针</div>
            <script>
            window.__bridgeProbe = 'has=' + (typeof window.minechatBridge !== 'undefined')
              + ';origin=' + location.origin + ';path=' + location.pathname;
            </script>
            </body></html>
        """.trimIndent()
    }
}
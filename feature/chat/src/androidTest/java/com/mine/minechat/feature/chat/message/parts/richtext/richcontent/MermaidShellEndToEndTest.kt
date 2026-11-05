package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebView
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewClientCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

// A 壳真机端到端：WebView → asset-loader 壳加载 → mermaid 渲染 → SVG 回执解码的整链机器闸。
// 断言只钉存在性与形态（SVG 含 <svg、宽高比有限正值），避免随 mermaid 版本漂移误伤。
@RunWith(AndroidJUnit4::class)
class MermaidShellEndToEndTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun 壳渲染mermaid图并回传SVG() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val payload = runBlocking {
            withContext(Dispatchers.Main) { // WebView JNI 全在主线程（坑点 #1）；测试线程阻塞等结果，主线程自由跑
                val webView = WebView(context)
                val assetLoader = WebViewAssetLoader.Builder()
                    .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(context))
                    .build()
                webView.webViewClient = object : WebViewClientCompat() {
                    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest) =
                        assetLoader.shouldInterceptRequest(request.url)

                    // 裸 WebView 必须覆写渲染进程亡回调，否则泄漏实例会连累整队测试。
                    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean = true
                }
                webView.settings.javaScriptEnabled = true // A 壳基线（JS 开；file/content 仍关，见 T7 安全契约）
                val engine = MermaidShellEngine({ webView }) {
                    MermaidThemeVariables.themeName(dark = false) to
                        MermaidThemeVariables.from(lightColorScheme(), dark = false)
                }
                val payload = withTimeout(60_000) {
                    engine.render(
                        RichRenderSpec(
                            id = RichBlockId(messageId = "e2e", partIndex = 0, ordinal = 0),
                            language = "mermaid",
                            source = "graph TD\nA[开始] --> B{判断}\nB -->|是| C[结束]\nB -->|否| A",
                            widthPx = 360,
                        ),
                    )
                }
                webView.destroy() // 整队卫生：测完销毁泄漏实例（渲染进程关联 + 内存面都清）
                payload
            }
        }
        assertTrue("回执应含 <svg", payload.svg.orEmpty().contains("<svg"))
        assertTrue("宽高比应为有限正值：${payload.aspectRatio}", payload.aspectRatio > 0f && payload.aspectRatio.isFinite())
        assertTrue("产物应为矢量档", payload.kind == RichSnapshotPayload.Kind.Svg)
    }
}

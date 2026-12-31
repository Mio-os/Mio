package com.mine.mio.feature.chat.message.parts.richtext.richcontent

import android.content.Context
import android.webkit.WebView
import androidx.compose.material3.ColorScheme
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.model.log.ProbeGate
import com.mine.mio.core.websandbox.REPAIR_VH_JS
import com.mine.mio.core.websandbox.SandboxBridgeDispatcher
import com.mine.mio.core.websandbox.SandboxBridgeMount
import com.mine.mio.core.websandbox.SandboxThemeCss
import com.mine.mio.core.websandbox.VIEWPORT_CHANNEL_BATTERY_JS
import com.mine.mio.core.websandbox.assertNotWrapContentHeight
import com.mine.mio.core.websandbox.calibrateVhChannel
import com.mine.mio.core.websandbox.ensureViewportMeta
import com.mine.mio.core.websandbox.evalWebViewJs
import com.mine.mio.core.websandbox.injectIntoHead
import com.mine.mio.core.websandbox.pinBodyHeightAtSource
import com.mine.mio.core.websandbox.releaseSandboxWebView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.File

// 富内容进程宿主（Koin single）：持有全局唯一 WebView 实例（惰性首任务建）+ 协调器 + 快照仓 + 激活态。
// A 壳走 appassets 壳域，全屏 HTML 走卡片域虚拟路径内存直供；网络关拦非本地域，已知 CDN 映射到 APK 内资产；
// B 激活期另挂公用桥。渲染进程崩溃即销毁重建，收层归还销毁实例；全入口仅主线程。
internal class RichContentHost(
    context: Context,
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val wiring = RichContentWebViewWiring(appContext)
    private var themeColors: Pair<String, Map<String, String>> = "default" to emptyMap()
    private var themeSharpGeometry: Boolean = false
    private var themeBorderWidthDp: Float? = null
    private var htmlThemeStyleTag: String = ""
    private var webView: WebView? = null
    private var repairJob: Job? = null

    private val activationSession = RichActivationSession(
        scope = scope,
        view = ::currentWebView,
        resetView = ::destroySharedWebView,
        hasView = { webView != null },
        load = ::loadActivationContent,
    )

    private val bridgeMount: SandboxBridgeMount = SandboxBridgeMount(
        scope = scope,
        dispatcher = SandboxBridgeDispatcher(),
        allowedOriginRules = setOf(SHELL_ORIGIN, RichContentAssetMap.CARD_ORIGIN),
        logTag = "RichBridgeMount",
    )

    private var vhBroken: Boolean? = null
    private val _activation = MutableStateFlow<RichActivation?>(null)
    val activation: StateFlow<RichActivation?> = _activation

    init {
        RichContentMemoryGate.host = this
    }

    fun onTrimMemory(level: Int) {
        if (level >= TRIM_RUNNING_CRITICAL) releaseIdleWebView(level)
    }

    private fun releaseIdleWebView(level: Int) {
        if (webView == null || _activation.value != null) return
        destroySharedWebView()
        MineLog.w(TAG, "内存压力释放空闲 WebView（level=$level）")
    }

    fun updateTheme(
        dark: Boolean,
        colorScheme: ColorScheme,
        sharpGeometry: Boolean = false,
        fontFamilyCss: String? = null,
        codeFontFamilyCss: String? = null,
        borderWidthDp: Float? = null,
    ) {
        themeSharpGeometry = sharpGeometry
        themeBorderWidthDp = borderWidthDp
        themeColors = MermaidThemeVariables.themeName(dark) to MermaidThemeVariables.from(
            colorScheme = colorScheme,
            dark = dark,
            fontFamily = fontFamilyCss,
        )
        htmlThemeStyleTag = SandboxThemeCss.styleTag(
            scheme = colorScheme,
            dark = dark,
            sharpGeometry = sharpGeometry,
            fontFamilyCss = fontFamilyCss,
            codeFontFamilyCss = codeFontFamilyCss,
            borderWidthDp = borderWidthDp,
        )
    }

    // Mermaid 源码与 HTML 全屏激活唯一入口。
    fun requestActivation(request: RichActivationRequest) {
        _activation.value = when (request) {
            is RichActivationRequest.MermaidSource ->
                RichActivation("mermaid", null, activationSession.begin(), mermaidSource = request.source)
            is RichActivationRequest.Html ->
                RichActivation("html", request.source, activationSession.begin())
        }
    }

    fun dismiss() {
        _activation.value = null
        cancelRepairJob()
        activationSession.endActivation()
        wiring.panelSource = null
        bridgeMount.detach()
        scope.launch { destroySharedWebView() }
    }

    private fun destroySharedWebView() {
        cancelRepairJob()
        webView?.let(::releaseSandboxWebView)
        webView = null
    }

    private fun cancelRepairJob() {
        repairJob?.cancel()
        repairJob = null
    }

    internal fun isWebViewCreated(): Boolean = webView != null

    fun acquireActivationWebView(): WebView = activationSession.acquire()

    suspend fun awaitActivationLayoutAndLoad(activation: RichActivation) = activationSession.awaitLayoutAndLoad(activation)

    fun refreshActivation() = activationSession.refresh()

    fun activationBack() = activationSession.back()

    val activationLiveState: StateFlow<RichActivationLiveState> = activationSession.liveState
    fun retryActivation() = activationSession.retryLive(::currentWebView) // 失败面重试：reload 重走就绪链

    // 装载本体：供源契约补齐（meta + 坏设备钉高）→ 装载 → 探针/兜底。
    private suspend fun loadActivationContent(activation: RichActivation) {
        cancelRepairJob()
        val view = currentWebView()
        // 装载前复校：Compose 组合期可能覆写子 View 的 LP ⇒ 创建期断言之外的第二现场。
        assertNotWrapContentHeight(view, owner = "loadActivationContent")
        if (activation.html != null) {
            // 视口契约补齐：AI 页常缺 viewport meta，本层自供源故投递前统一补 meta（页面自带则尊重）。
            // vh 通道坏（布局级问题）时兜底钉 body 高；判据 = 直探 vh 通道（见 RichViewportContract）。
            val broken = vhBroken ?: calibrateVhChannel(view).also { vhBroken = it }
            var source = ensureViewportMeta(activation.html)
            if (htmlThemeStyleTag.isNotEmpty()) {
                source = injectIntoHead(source, htmlThemeStyleTag)
            }
            if (broken) {
                MineLog.w(TAG, "vh 通道实测为坏（pinBodyHeightAtSource 兜底生效）：请查该路径的 WebView LayoutParams")
                val density = view.resources.displayMetrics.density.coerceAtLeast(1f)
                source = pinBodyHeightAtSource(source, (view.height / density).toInt())
            }
            // 激活层走卡片域：存储隔离 + localStorage 可用 + 桥 origin 门含卡片域。
            // HTML 全屏使用隔离的卡片域路径。
            wiring.panelSource = source
            bridgeMount.attach(view) // 先于 load ⇒ 页面脚本起来时注入对象已在（幂等）
            view.loadUrl(CARD_PANEL_URL)
        } else if (activation.mermaidSource != null) {
            val (themeName, themeVariables) = themeColors
            val doc = wrapMermaidDocument(
                source = activation.mermaidSource,
                themeName = themeName,
                themeVariables = themeVariables,
                sharpGeometry = themeSharpGeometry,
                borderWidthDp = themeBorderWidthDp,
            )
            view.loadDataWithBaseURL(SHELL_ORIGIN, doc, "text/html", "utf-8", null)
        }
        activationSession.markLoadStarted(activation.gen) // 装载已发：此后本次代次 pageFinished 才配 arm 就绪链
        // 兜底修复先行（400ms 少露破相帧），几何探针随后复核；修复 = 功能不随闸，B 系列读数随全局 ProbeGate
        cancelRepairJob()
        repairJob = scope.launch {
            try {
                delay(400)
                if (view !== webView) return@launch
                val repair = evalWebViewJs(view, REPAIR_VH_JS)
                if (ProbeGate.uiPerfOn) {
                    MineLog.w(TAG, "B修复: $repair")
                    delay(1_100)
                    if (view !== webView) return@launch
                    val js = "JSON.stringify({iw:innerWidth,ih:innerHeight,sx:scrollX,sy:scrollY," +
                        "dh:document.documentElement.scrollHeight,bh:document.body.scrollHeight," +
                        "bhr:Math.round(document.body.getBoundingClientRect().height)," +
                        "hhr:Math.round(document.documentElement.getBoundingClientRect().height)," +
                        "ch:document.documentElement.clientHeight,vv:visualViewport&&visualViewport.height," +
                        "vs:visualViewport&&visualViewport.scale,sh:screen.height,dpr:devicePixelRatio," +
                        "cbh:getComputedStyle(document.body).height})"
                    val geom = evalWebViewJs(view, js)
                    if (view !== webView) return@launch
                    MineLog.w(TAG, "B几何: $geom")
                    MineLog.w(TAG, "B隔离: ${evalWebViewJs(view, VIEWPORT_CHANNEL_BATTERY_JS)}")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "富内容视口修复探针失败", e)
            }
        }
    }

    fun openInExternalBrowser() {
        openHtmlInExternalBrowser(appContext, scope, EXTERNAL_DIR, _activation.value?.html ?: return)
    }

    private fun createWebView(): WebView = wiring.create(
        onPageFinished = { url ->
            // 卡片页/激活卡片页/壳页 commit ⇒ 激活罩就绪链（代次验身住会话；onPageFinished ≠ 首帧就绪，撤罩认 VisualState）
            if (url == CARD_PANEL_URL || url == SHELL_ORIGIN) {
                activationSession.notePageCommitted(currentWebView(), url)
            }
        },
        onPageError = { reason -> activationSession.noteLoadFailed(reason) },
        onProcessGone = ::handleRenderProcessGone,
    )

    // 渲染进程崩：销毁旧实例 + 在飞任务即刻转失败 + 激活层收层 + 下次任务惰性新实例。
    private fun handleRenderProcessGone(view: WebView): Boolean {
        if (view === webView) {
            MineLog.w(TAG, "WebView 渲染进程崩溃：销毁重建（在飞任务转失败，D5）")
            cancelRepairJob()
            _activation.value = null
            activationSession.endActivation()
            view.destroy()
            webView = null
        }
        return true
    }

    private fun currentWebView(): WebView = webView ?: createWebView().also { webView = it }

    private companion object {
        const val TAG = "RichContentHost"
        const val EXTERNAL_DIR = "richcontent_external"
        const val SHELL_ORIGIN = RichContentAssetMap.SHELL_ORIGIN
        const val CARD_PANEL_URL = RichContentAssetMap.CARD_PANEL_URL
        const val TRIM_RUNNING_CRITICAL = 15
    }
}

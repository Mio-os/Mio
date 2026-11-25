package com.mine.mio.feature.chat.message.parts.richtext.richcontent

import android.content.Context
import android.webkit.WebView
import androidx.compose.material3.ColorScheme
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.model.log.ProbeGate
import com.mine.mio.core.websandbox.REPAIR_VH_JS
import com.mine.mio.core.websandbox.SandboxBridgeDispatcher
import com.mine.mio.core.websandbox.SandboxBridgeMount
import com.mine.mio.core.websandbox.VIEWPORT_CHANNEL_BATTERY_JS
import com.mine.mio.core.websandbox.assertNotWrapContentHeight
import com.mine.mio.core.websandbox.calibrateVhChannel
import com.mine.mio.core.websandbox.ensureViewportMeta
import com.mine.mio.core.websandbox.evalWebViewJs
import com.mine.mio.core.websandbox.pinBodyHeightAtSource
import com.mine.mio.core.websandbox.releaseSandboxWebView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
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
    rendererVersion: String = MERMAID_RENDERER_VERSION,
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    // 域 + 源 + client 装配。
    private val wiring = RichContentWebViewWiring(appContext)

    // 主题快照（chat 根组合每次换肤钉进来；主题变更经 spec.themeStamp 成新代次重渲）。
    private var themeColors: Pair<String, Map<String, String>> = "default" to emptyMap()

    private var webView: WebView? = null
    private val mermaidEngine = MermaidShellEngine({ currentWebView() }, { themeColors })
    val store = RichContentSnapshotStore(File(appContext.cacheDir, CACHE_DIR), rendererVersion) // 预恢复反查用（RichContentPreheat）

    private val cachedEngine = CachedRichRenderEngine(store, mermaidEngine)

    val coordinator = RichContentCoordinator(scope, cachedEngine, store = store)

    // 激活会话控制器。
    private val activationSession = RichActivationSession(
        scope = scope,
        view = ::currentWebView,
        resetView = ::destroySharedWebView,
        hasView = { webView != null },
        store = store,
        coordinator = coordinator,
        load = ::loadActivationContent,
    )

    private val bridgeMount: SandboxBridgeMount = SandboxBridgeMount(
        scope = scope,
        dispatcher = SandboxBridgeDispatcher(), // 命令集空置：新命令面注册进分发器即可
        allowedOriginRules = setOf(SHELL_ORIGIN, RichContentAssetMap.CARD_ORIGIN), // 真源门（A 壳 + 卡片域；安全边界 = 命令白名单）
        logTag = "RichBridgeMount",
    )

    private var vhBroken: Boolean? = null // 进程级校准：本机 WebView 的 vh 通道坏否（见 RichViewportContract）
    private val _activation = MutableStateFlow<RichActivation?>(null)
    val activation: StateFlow<RichActivation?> = _activation
    private var activationReading: (() -> Unit)? = null

    init {
        scope.launch { store.sweep() } // 宿主 init 一次（方案 §3.7：文件数帽 + 字节帽 + 孤儿）
        RichContentMemoryGate.host = this // T13 内存压力门自注册（app 壳 onTrimMemory 转发进来）
    }

    // 内存压力阶梯（主线程）：RUNNING_CRITICAL = 可见期释放空闲实例；UI_HIDDEN = 后台化释放 + 仓 sweep；
    // COMPLETE = 可重建资产全清。MODERATE/LOW/BACKGROUND 不动（仓有帽自管）。
    fun onTrimMemory(level: Int) {
        when {
            level >= TRIM_COMPLETE -> {
                scope.launch { store.clear() }
                releaseIdleWebView(level)
            }
            level >= TRIM_RUNNING_CRITICAL -> releaseIdleWebView(level)
            level >= TRIM_UI_HIDDEN -> {
                scope.launch { store.sweep() }
                releaseIdleWebView(level)
            }
            // MODERATE/LOW/BACKGROUND：无可停预热、仓有帽自管——不动
        }
    }

    // 释放空闲实例（只动真闲：激活在席/协调器非闲即跳过；销毁 = 真释放）。
    private fun releaseIdleWebView(level: Int) {
        if (webView == null || _activation.value != null || !coordinator.isIdle()) return
        mermaidEngine.invalidate() // 壳态归零保险（ensureBound 身份比对双保险）
        destroySharedWebView() // 主线程（trim 契约）；摘父后 destroy
        MineLog.w(TAG, "内存压力释放空闲 WebView（level=$level）")
    }

    fun updateTheme(dark: Boolean, colorScheme: ColorScheme) {
        themeColors = MermaidThemeVariables.themeName(dark) to MermaidThemeVariables.from(colorScheme, dark)
    }

    // SVG 来自 Mermaid 快照。HTML 全屏直接使用代码块提交的全文。
    fun requestActivation(request: RichActivationRequest, onReadingEnd: (() -> Unit)? = null) {
        releaseActivationReading()
        activationReading = onReadingEnd
        mermaidEngine.invalidate()
        _activation.value = when (request) {
            is RichActivationRequest.Mermaid ->
                RichActivation(request.spec.language, request.svg, null, activationSession.begin(request.spec))
            is RichActivationRequest.Html -> RichActivation("html", null, request.source, activationSession.begin())
        }
    }

    fun dismiss() {
        releaseActivationReading()
        _activation.value = null
        activationSession.endActivation() // 代次作废：迟到撤罩/超时回调全弃（边界 3）
        wiring.panelSource = null // 激活卡片源同口径下回空供
        bridgeMount.detach()
        activationSession.clear() // Mermaid 刷新后的快照结算
        // 激活后实例污染（attach→detach 后渲染器视口滞留）⇒ 收层即销毁。
        mermaidEngine.invalidate()
        scope.launch { destroySharedWebView() } // 下一轮主线程 = compose 先收层
    }

    // 替换/关闭/视图树销毁共用释放口；旧激活层迟到的销毁不能释放新层的读位。
    fun releaseActivationReading(expected: RichActivation? = null) {
        if (expected != null && _activation.value !== expected) return
        val release = activationReading ?: return
        activationReading = null
        release()
    }

    private fun destroySharedWebView() {
        webView?.let(::releaseSandboxWebView)
        webView = null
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
        val view = currentWebView()
        // 装载前复校：Compose 组合期可能覆写子 View 的 LP ⇒ 创建期断言之外的第二现场。
        assertNotWrapContentHeight(view, owner = "loadActivationContent")
        if (activation.html != null) {
            // 视口契约补齐：AI 页常缺 viewport meta，本层自供源故投递前统一补 meta（页面自带则尊重）。
            // vh 通道坏（布局级问题）时兜底钉 body 高；判据 = 直探 vh 通道（见 RichViewportContract）。
            val broken = vhBroken ?: calibrateVhChannel(view).also { vhBroken = it }
            var source = ensureViewportMeta(activation.html)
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
        } else { // A 类：快照 SVG 包壳直载（SHELL_ORIGIN 真源）
            view.loadDataWithBaseURL(SHELL_ORIGIN, wrapSvgDocument(activation.svg.orEmpty()), "text/html", "utf-8", null)
        }
        activationSession.markLoadStarted(activation.gen) // 装载已发：此后本次代次 pageFinished 才配 arm 就绪链
        // 兜底修复先行（400ms 少露破相帧），几何探针随后复核；修复 = 功能不随闸，B 系列读数随全局 ProbeGate
        scope.launch {
            delay(400)
            val repair = evalWebViewJs(view, REPAIR_VH_JS)
            if (ProbeGate.ON) {
                MineLog.w(TAG, "B修复: $repair")
                delay(1_100)
                val js = "JSON.stringify({iw:innerWidth,ih:innerHeight,sx:scrollX,sy:scrollY," +
                    "dh:document.documentElement.scrollHeight,bh:document.body.scrollHeight," +
                    "bhr:Math.round(document.body.getBoundingClientRect().height)," +
                    "hhr:Math.round(document.documentElement.getBoundingClientRect().height)," +
                    "ch:document.documentElement.clientHeight,vv:visualViewport&&visualViewport.height," +
                    "vs:visualViewport&&visualViewport.scale,sh:screen.height,dpr:devicePixelRatio," +
                    "cbh:getComputedStyle(document.body).height})"
                MineLog.w(TAG, "B几何: ${evalWebViewJs(view, js)}")
                MineLog.w(TAG, "B隔离: ${evalWebViewJs(view, VIEWPORT_CHANNEL_BATTERY_JS)}")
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
            releaseActivationReading()
            _activation.value = null // 激活中崩溃 → 收层（重建零语义损失）
            activationSession.endActivation() // 代次作废（崩溃实例的一切迟到回调全弃）
            mermaidEngine.invalidate() // A 在飞即刻 Failed ⇒ 降级源码卡
            view.destroy()
            webView = null // 下次任务惰性新实例
        }
        return true // 实例已自处理（非正常返回路径）
    }

    private fun currentWebView(): WebView = webView ?: createWebView().also { webView = it }

    private companion object {
        const val TAG = "RichContentHost"
        const val CACHE_DIR = "richcontent_cache"
        const val EXTERNAL_DIR = "richcontent_external"
        const val SHELL_ORIGIN = RichContentAssetMap.SHELL_ORIGIN
        const val CARD_PANEL_URL = RichContentAssetMap.CARD_PANEL_URL
        // 资产版本钉死（缓存键五元组分量，换资产必同步）；并入本地资产版本——换 CDN 资产必须换代。
        const val MERMAID_RENDERER_VERSION = "mermaid-11.16.0+vis4+" + RichContentAssetMap.VENDOR_VERSION

        // ComponentCallbacks2 同值字面（API 35 起官方弃用常量本体，数值契约不变）
        const val TRIM_UI_HIDDEN = 20
        const val TRIM_RUNNING_CRITICAL = 15
        const val TRIM_COMPLETE = 80
    }
}

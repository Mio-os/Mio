package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import android.content.Context
import android.content.Intent
import android.view.ViewGroup
import android.webkit.WebView
import androidx.compose.material3.ColorScheme
import androidx.webkit.WebViewAssetLoader
import com.mine.minechat.core.domain.repository.MessageVariableRepository
import com.mine.minechat.core.model.log.MineLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.File

/**
 * 富内容**进程宿主**（方案 §3.4，D4/D5/D11/D17；Koin single，ChatGenerationHost 同款）：
 * 持有全局**唯一** WebView 实例（惰性首任务建 = 预热天然发生）+ 协调器 + 快照仓 + 激活态。
 * M2（T11）起 html 判净走 ② 原生（[RichHtmlNativeEngine]，**零 WebView**——净块永不触发本类
 * 惰性建实例；WebView 只服务 A 类与 B 类脏档）。
 *
 * - **A/B 两用配置**：A 壳走 WebViewAssetLoader（appassets 壳域）；激活层 A 类 = 快照 SVG 直载
 *   （壳产物已 strict 消毒）；B 类（html）= **卡片域虚拟路径**内存直供（2026-10-12 P0：原 appassets
 *   面板路径与 about:blank 空域双双退役——前者与壳域共存储、后者是 opaque origin 致 `localStorage`
 *   抛 SecurityError 断初始化链；卡片域 = 有效 https 源 + 与壳域存储隔离）+ **网络关**（非本地域的
 *   http/https 一律空响应，**已知 CDN 经 [RichContentAssetMap] 映射到 APK 内资产**——D10）；B 激活期
 *   另挂 **公用桥**（T12 → [RichBridgeMount]，上下文钉面板消息）。WebSettings 基线：js 开、
 *   file/content 四关、`LOAD_NO_CACHE`、DomStorage 开（2026-10-11 修订：AI 交互页存状态需要，
 *   见 createWebView 注释）、缩放开；`shouldOverrideUrlLoading` =
 *   本地域同源/about/data 页内导航放行，外链 http/https → 系统浏览器，其余拦死；下载一律拒；
 * - **崩溃重建**（D5）：onRenderProcessGone ⇒ 销毁旧实例 + 在飞任务即刻转失败 + 激活层收层
 *   + 下次任务惰性新实例（协调器/队列不感知）；
 * - **退出归还**（2026-10-11 修订）：收层即销毁实例（attach 污染根修）、下次惰性重建；acquire
 *   只换父 + **首帧隔离遮罩**（目标快照同帧前置盖驻留残留窗，撤罩认 VisualState，见 [RichActivationLiveState]）；
 * - **线程纪律**：全入口仅主线程（协调器 scope = Main.immediate + 单 worker；compose 回调皆主线程）。
 */
internal class RichContentHost(
    context: Context,
    rendererVersion: String = MERMAID_RENDERER_VERSION,
    variableRepo: MessageVariableRepository? = null,
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    /** 域 + 源 + client 装配（2026-10-12 P0 拆出守 300 硬门，见 [RichContentWebViewWiring]）。 */
    private val wiring = RichContentWebViewWiring(appContext)

    /** 主题快照（chat 根组合每次换肤钉进来；引擎渲染时读——主题变更另经 spec.themeStamp 成新代次重渲）。 */
    private var themeColors: Pair<String, Map<String, String>> = "default" to emptyMap()

    private var webView: WebView? = null
    private val mermaidEngine = MermaidShellEngine({ currentWebView() }, { themeColors })
    private val htmlEngine = RichHtmlDirectEngine(
        webViewProvider = { currentWebView() },
        onDirectLoad = { mermaidEngine.invalidate() }, // B 直载顶壳宣告：A 在飞即刻转失败 + 下次重载壳
        // 卡片源供给（2026-10-12 P0）：装载前钉源，client 经 CARD_URL 内存直供 ⇒ 有效 origin
        supplyCardSource = { source -> wiring.cardSource = source },
        // 门 v3 中间发射接线：L1 可显示帧经协调器同权代次校验后上卡（只上卡不落盘）。
        // 间接层断初始化环：coordinator 声明在后，直捕会循环类型推断（编译期 recursive problem）
        onIntermediate = { spec, payload -> intermediateSink?.invoke(spec, payload) },
    )
    val store = RichContentSnapshotStore(File(appContext.cacheDir, CACHE_DIR), rendererVersion) // 预恢复反查用（RichContentPreheat）

    private val webViewEngine = object : RichRenderEngine {
        /** ③ 面（A 壳 + B 直载）按语言分派；缓存装饰在引擎外侧照常先查。 */
        override suspend fun render(spec: RichRenderSpec) =
            if (spec.language == "mermaid") mermaidEngine.render(spec) else htmlEngine.render(spec)
    }
    private val cachedEngine = CachedRichRenderEngine(store, webViewEngine) // ③ 面 + 缓存装饰（净档从不进来，T11）

    /**
     * ③ 引擎面之上的 ② 原生分派（T11）：html 判净 → 块级树（**零 WebView**，M2 验收线）；
     * 脏 → 缓存装饰 ③ 链。mermaid 不经分派（A 类永远 ③）。
     */
    private val nativeEngine = RichHtmlNativeEngine(cachedEngine)
    private val dispatchEngine = object : RichRenderEngine {
        override suspend fun render(spec: RichRenderSpec) =
            if (spec.language == "mermaid") cachedEngine.render(spec) else nativeEngine.render(spec)
    }
    val coordinator = RichContentCoordinator(scope, dispatchEngine, store = store)

    /** 激活会话控制器（2026-10-11 拆出守 300 硬门，见 [RichActivationSession]）。 */
    private val activationSession = RichActivationSession(
        scope = scope,
        view = ::currentWebView,
        resetView = ::destroySharedWebView,
        hasView = { webView != null },
        store = store,
        coordinator = coordinator,
        load = ::loadActivationContent,
    )

    /** T12 桥上下文（B 激活期非空；写目标钉面板所属消息）。公用桥挂载面（无仓库注入 = 不建，null 贯穿）。 */
    @Volatile
    private var bridgeContext: RichBridgeContext? = null
    private val bridgeMount: RichBridgeMount? = variableRepo?.let { repo ->
        RichBridgeMount(
            scope,
            RichBridgeDispatcher().also { MvuBridgeCommands(repo) { bridgeContext }.registerInto(it) },
            setOf(SHELL_ORIGIN, RichContentAssetMap.CARD_ORIGIN), // 真源门（A 壳 + **卡片域**——2026-10-12 P0：
            // 卡片改住独立域后若不同步放行，MVU 变量面板（读写变量）当场失效；安全边界 = 命令白名单 +
            // 无通用原生桥，不在域（见 RichContentAssetMap KDoc）
        )
    }

    private var vhBroken: Boolean? = null // 进程级校准：本机 WebView 的 vh 通道坏否（见 RichViewportContract）
    /** 门 v3 中间发射间接层（init 装配 coordinator 后回填；断 htmlEngine↔coordinator 初始化环）。 */
    private var intermediateSink: ((RichRenderSpec, RichSnapshotPayload) -> Unit)? = null

    private val _activation = MutableStateFlow<RichActivation?>(null)
    val activation: StateFlow<RichActivation?> = _activation

    init {
        intermediateSink = { spec, payload -> coordinator.emitIntermediate(spec, payload) } // 门 v3 接线回填
        scope.launch { store.sweep() } // 宿主 init 一次（方案 §3.7：文件数帽 + 字节帽 + 孤儿）
        RichContentMemoryGate.host = this // T13 内存压力门自注册（app 壳 onTrimMemory 转发进来）
    }

    /**
     * **内存压力阶梯**（台账 T13；主线程）：首阶「停预热」免（惰性首任务建）；MODERATE/LOW/
     * BACKGROUND 不动（仓有帽自管）。RUNNING_CRITICAL（15）= 可见期释放空闲实例；
     * UI_HIDDEN（20）= 后台化释放 + 仓 sweep；COMPLETE（80）= 可重建资产全清（D15 再生）。
     */
    fun onTrimMemory(level: Int) {
        when {
            level >= TRIM_COMPLETE -> {
                scope.launch { store.clear() }
                releaseIdleWebView(level)
            }
            level >= TRIM_RUNNING_CRITICAL -> releaseIdleWebView(level)
            level >= TRIM_UI_HIDDEN -> {
                scope.launch { store.sweep() }
                RichBitmapCache.trim() // T17：后台化释放位图缓存（可再生；只清引用不 recycle，理由见其 KDoc）
                releaseIdleWebView(level)
            }
            // MODERATE/LOW/BACKGROUND：无可停预热、仓有帽自管——不动
        }
    }

    /** 释放空闲实例（只动真闲：激活在席/协调器非闲即跳过；销毁 = 真释放，壳脏标记保下次重载）。 */
    private fun releaseIdleWebView(level: Int) {
        if (webView == null || _activation.value != null || !coordinator.isIdle()) return
        mermaidEngine.invalidate() // 壳态归零保险（ensureBound 身份比对双保险）
        destroySharedWebView() // 主线程（trim 契约）；摘父后 destroy
        MineLog.w(TAG, "内存压力释放空闲 WebView（level=$level）")
    }

    fun updateTheme(dark: Boolean, colorScheme: ColorScheme) {
        themeColors = MermaidThemeVariables.themeName(dark) to MermaidThemeVariables.from(colorScheme, dark)
    }

    /** 激活请求（双入口汇聚：长按 + 展开钮；主线程）。A 类 = Ready 快照 SVG；B 类 = 原文直载。 */
    fun requestActivation(request: RichActivationRequest) {
        val payload = request.payload
        when {
            payload.svg != null -> {
                mermaidEngine.invalidate() // 直载顶壳：在飞后台任务即刻转失败（争用语义）
                _activation.value = RichActivation(request.spec.language, payload.svg, html = null, gen = activationSession.begin(request.spec))
            }
            payload.raster != null && request.spec.language == "html" -> {
                mermaidEngine.invalidate() // 同上
                bridgeContext = RichBridgeContext(request.spec.id.messageId) // T12：钉面板消息（attach 归 acquire——本函数不建实例）
                _activation.value = RichActivation(request.spec.language, svg = null, html = request.spec.source, gen = activationSession.begin(request.spec))
            }
            payload.nativeBlocks != null ->
                MineLog.w(TAG, "② 净档（Native）无激活面：拒（T11——零实例验收线防御位）")
            else -> MineLog.w(TAG, "激活请求无可用产物（${request.spec.language}）：拒")
        }
    }

    fun dismiss() {
        _activation.value = null
        activationSession.endActivation() // 代次作废：迟到撤罩/超时回调全弃（边界 3）
        bridgeContext = null // T12：上下文随激活层收层清空（此后读桥 = 明确「未挂载」错）
        wiring.cardSource = null // 卡片源下回空供（防离层卡片再被拉起）
        wiring.panelSource = null // 激活卡片源同口径下回空供
        bridgeMount?.detach()
        activationSession.clear() // 清 spec + 待重截结算（删旧帧 + 强制重渲染，见 RichActivationSession）
        // **激活后实例污染**（真机 B文档 实证：attach→detach 后渲染器视口滞留、光栅死）⇒ 收层即销毁。
        mermaidEngine.invalidate()
        htmlEngine.invalidate()
        scope.launch { destroySharedWebView() } // 下一轮主线程 = compose 先收层
    }

    private fun destroySharedWebView() {
        webView?.let { (it.parent as? ViewGroup)?.removeView(it); runCatching { it.destroy() } }
        webView = null
    }

    internal fun isWebViewCreated(): Boolean = webView != null

    fun acquireActivationWebView(): WebView = activationSession.acquire()

    suspend fun awaitActivationLayoutAndLoad(activation: RichActivation) = activationSession.awaitLayoutAndLoad(activation)

    fun refreshActivation() = activationSession.refresh()

    fun activationBack() = activationSession.back()

    val activationLiveState: StateFlow<RichActivationLiveState> = activationSession.liveState
    fun retryActivation() = activationSession.retryLive(::currentWebView) // 失败面重试：reload 重走就绪链

    /** 装载本体：供源契约补齐（meta + 坏设备钉高）→ 装载 → 探针/兜底。 */
    private suspend fun loadActivationContent(activation: RichActivation) {
        val view = currentWebView()
        // 装载前复校（2026-10-15）：Compose 组合期可能覆写子 View 的 LP ⇒ 创建期断言之外的第二现场。
        assertNotWrapContentHeight(view, owner = "loadActivationContent")
        if (activation.html != null) {
            // 视口契约补齐（2026-10-11 真机实证）：AI 页常缺 viewport meta——裸 WebView 下布局视口
            // 高度契约失效（100vh 算成 0 ⇒ flex 垂直居中钉顶、上半截出窗被裁；真浏览器自补契约无此病）。
            // 本层经虚拟路径自供源 ⇒ 投递前统一补 meta；页面自带则原样尊重。
            // **2026-10-15 根因改判**：vh=0 不是「设备级」而是**布局级**（LP=wrap_content ⇒ Chromium
            // 强制零排版视口高），已在工厂侧显式 MATCH_PARENT 根治 ⇒ 本兜底正常**不触发**；保留给
            // 「真有别的布局路径踩到」的情形，判据 = 直探 vh 通道（见 RichViewportContract）。
            val broken = vhBroken ?: calibrateVhChannel(view).also { vhBroken = it }
            var source = ensureViewportMeta(activation.html)
            if (broken) {
                MineLog.w(TAG, "vh 通道实测为坏（pinBodyHeightAtSource 兜底生效）：请查该路径的 WebView LayoutParams")
                val density = view.resources.displayMetrics.density.coerceAtLeast(1f)
                source = pinBodyHeightAtSource(source, (view.height / density).toInt())
            }
            // **2026-10-12 P0**：激活层改走**卡片域**（原 panel.html 在 appassets 壳域）。三收益：
            // ① 卡片与壳页存储隔离；② 卡片 localStorage 在自身域可用；③ 桥白名单含卡片域 ⇒ MVU 照常。
            // ⚠ 用 CARD_PANEL_URL（非 CARD_URL）：快照与激活共用一个实例，路径必须可辨（见 AssetMap KDoc）
            wiring.panelSource = source
            bridgeMount?.attach(view) // 先于 load ⇒ 页面脚本起来时注入对象已在（幂等）
            view.loadUrl(CARD_PANEL_URL)
        } else { // A 类：快照 SVG 包壳直载（SHELL_ORIGIN 真源）
            view.loadDataWithBaseURL(SHELL_ORIGIN, wrapSvgDocument(activation.svg.orEmpty()), "text/html", "utf-8", null)
        }
        activationSession.markLoadStarted(activation.gen) // 装载已发：此后本次代次 pageFinished 才配 arm 就绪链
        // TODO(debug) 兜底修复先行（400ms，少露破相帧），几何探针随后复核。结案后移除
        scope.launch {
            delay(400)
            val repair = evalWebViewJs(view, REPAIR_VH_JS)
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

    fun openInExternalBrowser() {
        openHtmlInExternalBrowser(appContext, scope, EXTERNAL_DIR, _activation.value?.html ?: return)
    }

    private fun createWebView(): WebView = wiring.create(
        onPageFinished = { url ->
            htmlEngine.onPageFinished(url)
            // 卡片页/激活卡片页/壳页 commit ⇒ 激活罩就绪链（代次验身住会话；onPageFinished ≠ 首帧就绪，撤罩认 VisualState）
            if (url == CARD_PANEL_URL || url == SHELL_ORIGIN) {
                activationSession.notePageCommitted(currentWebView(), url)
            }
        },
        onPageError = { reason -> activationSession.noteLoadFailed(reason) },
        onProcessGone = ::handleRenderProcessGone,
    )

    /** 渲染进程崩（D5）：销毁旧实例 + 在飞任务即刻转失败 + 激活层收层 + 下次任务惰性新实例。 */
    private fun handleRenderProcessGone(view: WebView): Boolean {
        if (view === webView) {
            MineLog.w(TAG, "WebView 渲染进程崩溃：销毁重建（在飞任务转失败，D5）")
            _activation.value = null // 激活中崩溃 → 收层（重建零语义损失）
            activationSession.endActivation() // 代次作废（崩溃实例的一切迟到回调全弃）
            bridgeContext = null // T12：实例亡 = 页面亡，桥上下文随之清（监听随实例死，无须 detach）
            mermaidEngine.invalidate() // A 在飞即刻 Failed ⇒ 降级源码卡
            htmlEngine.invalidate() // B 在飞同口径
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
        const val CARD_URL = RichContentAssetMap.CARD_URL
        const val CARD_PANEL_URL = RichContentAssetMap.CARD_PANEL_URL
        // 资产版本钉死（缓存键五元组分量，换资产必同步）。+vis4（2026-10-11 第六轮）：vis3 期 drain
        // 重渲染三连发纯色毒帧（旧文档/空文档病，B门 L1=-1 实证），键换代孤儿毒化条目。
        // **2026-10-12 P0**：并入本地资产版本（[RichContentAssetMap.VENDOR_VERSION]）——换 Tailwind/
        // js-yaml/FA 资产必须换代，否则旧资产产物命中（卡片改走本地供米后，渲染结果与资产版本强相关）。
        const val MERMAID_RENDERER_VERSION = "mermaid-11.16.0+vis4+" + RichContentAssetMap.VENDOR_VERSION

        // ComponentCallbacks2 同值字面（API 35 起官方弃用常量本体，数值契约不变——按其文档口径钉死）
        const val TRIM_UI_HIDDEN = 20
        const val TRIM_RUNNING_CRITICAL = 15
        const val TRIM_COMPLETE = 80
    }
}

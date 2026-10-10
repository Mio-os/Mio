package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.ViewGroup
import android.webkit.DownloadListener
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.compose.material3.ColorScheme
import androidx.core.content.FileProvider
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewClientCompat
import com.mine.minechat.core.domain.repository.MessageVariableRepository
import com.mine.minechat.core.model.log.MineLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.File

/**
 * 富内容**进程宿主**（方案 §3.4，D4/D5/D11/D17；Koin single，ChatGenerationHost 同款）：
 * 持有全局**唯一** WebView 实例（惰性首任务建 = 预热天然发生）+ 协调器 + 快照仓 + 激活态。
 * M2（T11）起 html 判净走 ② 原生（[RichHtmlNativeEngine]，**零 WebView**——净块永不触发本类
 * 惰性建实例；WebView 只服务 A 类与 B 类脏档）。
 *
 * - **A/B 两用配置**：A 壳走 WebViewAssetLoader（appassets 域）；激活层 A 类 = 快照 SVG 直载
 *   （壳产物已 strict 消毒）；B 类（html）= appassets 虚拟路径内存直供（T12 修订，真源 ⇒ 桥
 *   投递可达）+ **网络关**（非 appassets 的 http/https 一律空响应——D10）；B 激活期另挂
 *   **公用桥**（T12 → [RichBridgeMount]，上下文钉面板消息）。WebSettings 基线：js 开、
 *   file/content 四关、`LOAD_NO_CACHE`、DomStorage 关、缩放开；`shouldOverrideUrlLoading` =
 *   http/https → 系统浏览器，其余拦死；下载一律拒；
 * - **崩溃重建**（D5）：onRenderProcessGone ⇒ 销毁旧实例 + 在飞任务即刻转失败 + 激活层收层
 *   + 下次任务惰性新实例（协调器/队列不感知）；
 * - **退出归还**：激活层不销毁实例（acquire 只换父 + 载入激活内容）；归还后壳页已被顶 ⇒
 *   `requestActivation` 先 [MermaidShellEngine.invalidate]（下次后台渲染重载壳）；
 * - **线程纪律**：全入口仅主线程（协调器 scope = Main.immediate + 单 worker；compose 回调皆主线程）。
 */
internal class RichContentHost(
    context: Context,
    rendererVersion: String = MERMAID_RENDERER_VERSION,
    variableRepo: MessageVariableRepository? = null,
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val assetLoader = WebViewAssetLoader.Builder()
        .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(appContext))
        .build()

    /** 主题快照（chat 根组合每次换肤钉进来；引擎渲染时读——主题变更另经 spec.themeStamp 成新代次重渲）。 */
    private var themeColors: Pair<String, Map<String, String>> = "default" to emptyMap()

    private var webView: WebView? = null
    private val mermaidEngine = MermaidShellEngine({ currentWebView() }, { themeColors })
    private val htmlEngine = RichHtmlDirectEngine(
        webViewProvider = { currentWebView() },
        onDirectLoad = { mermaidEngine.invalidate() }, // B 直载顶壳宣告：A 在飞即刻转失败 + 下次重载壳
    )
    private val store = RichContentSnapshotStore(File(appContext.cacheDir, CACHE_DIR), rendererVersion)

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
    val coordinator = RichContentCoordinator(scope, dispatchEngine)

    /** T12 桥上下文（B 激活期非空；写目标钉面板所属消息）。公用桥挂载面（无仓库注入 = 不建，null 贯穿）。 */
    @Volatile
    private var bridgeContext: RichBridgeContext? = null
    private val bridgeMount: RichBridgeMount? = variableRepo?.let { repo ->
        RichBridgeMount(
            scope,
            RichBridgeDispatcher().also { MvuBridgeCommands(repo) { bridgeContext }.registerInto(it) },
            setOf(SHELL_ORIGIN), // 真源门（A 壳同款先例；about:blank 空源注入可达但投递不达——真机实证，见 §6 T12 修订）
        )
    }

    /** B 激活面板源（appassets 虚拟路径直供；@Volatile——shouldInterceptRequest 在非主线程回调）。 */
    @Volatile
    private var panelSource: String? = null

    private val _activation = MutableStateFlow<RichActivation?>(null)
    val activation: StateFlow<RichActivation?> = _activation

    init {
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
                releaseIdleWebView(level)
            }
            // MODERATE/LOW/BACKGROUND：无可停预热、仓有帽自管——不动
        }
    }

    /**
     * 释放空闲实例（**只动真闲**）：激活层在用或协调器 Pending/Rendering ⇒ 跳过；销毁 = 真释放
     * （D5 重建零语义损失，壳脏标记保下次重载壳）。
     */
    private fun releaseIdleWebView(level: Int) {
        val view = webView ?: return
        if (_activation.value != null) return
        if (!coordinator.isIdle()) return
        webView = null
        mermaidEngine.invalidate() // 壳态归零保险（ensureBound 身份比对双保险）
        runCatching { view.destroy() } // 主线程（trim 契约）；destroy 要求无父——激活空态保证
        MineLog.w(TAG, "内存压力释放空闲 WebView（level=$level）")
    }

    /** chat 根组合换肤时钉主题（主线程）。 */
    fun updateTheme(dark: Boolean, colorScheme: ColorScheme) {
        themeColors = MermaidThemeVariables.themeName(dark) to MermaidThemeVariables.from(colorScheme, dark)
    }

    /** 激活请求（双入口汇聚：长按 + 展开钮；主线程）。A 类 = Ready 快照 SVG；B 类 = 原文直载。 */
    fun requestActivation(request: RichActivationRequest) {
        val payload = request.payload
        when {
            payload.svg != null -> {
                mermaidEngine.invalidate() // 直载顶壳：在飞后台任务即刻转失败（争用语义）
                _activation.value = RichActivation(request.spec.language, payload.svg, html = null)
            }
            payload.raster != null && request.spec.language == "html" -> {
                mermaidEngine.invalidate() // 同上
                bridgeContext = RichBridgeContext(request.spec.id.messageId) // T12：钉面板消息（attach 归 acquire——本函数不建实例）
                _activation.value = RichActivation(request.spec.language, svg = null, html = request.spec.source)
            }
            payload.nativeBlocks != null ->
                MineLog.w(TAG, "② 净档（Native）无激活面：拒（T11——零实例验收线防御位）")
            else -> MineLog.w(TAG, "激活请求无可用产物（${request.spec.language}）：拒")
        }
    }

    fun dismiss() {
        _activation.value = null
        bridgeContext = null // T12：上下文随激活层收层清空（此后读桥 = 明确「未挂载」错）
        panelSource = null // 面板虚拟路径下回空供（防离层面板再被拉起）
        bridgeMount?.detach()
    }

    /** 测试观察口：WebView 实例是否已建（M2 验收线 = 净档渲染全程 false——androidTest 断言用）。 */
    internal fun isWebViewCreated(): Boolean = webView != null

    /** 激活层 AndroidView 工厂（主线程）：脱离旧父 → 取当前实例 → 载入激活内容（A=SVG 直载 / B=原文直载）。 */
    fun acquireActivationWebView(activation: RichActivation): WebView {
        val view = currentWebView()
        (view.parent as? ViewGroup)?.removeView(view)
        if (activation.html != null) {
            panelSource = activation.html // T12 修订：B 激活页走 appassets 虚拟路径（真源 ⇒ 桥投递可达；D10 不出网不落盘）
            bridgeMount?.attach(view) // 先于 load ⇒ 页面脚本起来时注入对象已在（幂等）
            view.loadUrl(PANEL_URL)
        } else { // A 类：快照 SVG 包壳直载（SHELL_ORIGIN 真源）
            view.loadDataWithBaseURL(SHELL_ORIGIN, wrapSvgDocument(activation.svg.orEmpty()), "text/html", "utf-8", null)
        }
        return view
    }

    /** B 类激活层顶栏「外部浏览器打开」：源码落 cache 临时文件 → FileProvider content:// → 系统浏览器。失败不炸（日志）。 */
    fun openInExternalBrowser() {
        val source = _activation.value?.html ?: return
        scope.launch {
            val file = withContext(Dispatchers.IO) {
                val dir = File(appContext.cacheDir, EXTERNAL_DIR).apply { mkdirs() }
                dir.listFiles()?.forEach { it.delete() } // 只留最新一枚（可再生派生，≤512KB）
                File(dir, "rich-external.html").apply { writeText(source) }
            }
            val uri = FileProvider.getUriForFile(appContext, "${appContext.packageName}.fileprovider", file)
            runCatching {
                appContext.startActivity(Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, "text/html")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) // 非活动语境起栈要求
                })
            }.onFailure { MineLog.w(TAG, "外部浏览器打开失败：${it.message}") }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createWebView(): WebView {
        val view = WebView(appContext)
        view.settings.apply {
            javaScriptEnabled = true // A 壳基线（JS 开；D10 基线：能力面四关 + 无缓存）
            allowFileAccess = false
            allowContentAccess = false
            @Suppress("DEPRECATION") // 老开关档口径照关（部分 WebView 版本仍读）
            allowFileAccessFromFileURLs = false
            @Suppress("DEPRECATION")
            allowUniversalAccessFromFileURLs = false
            cacheMode = WebSettings.LOAD_NO_CACHE
            domStorageEnabled = false
            setSupportZoom(true) // 激活层双指缩放（A 类）
            builtInZoomControls = true
            displayZoomControls = false
        }
        view.webViewClient = object : WebViewClientCompat() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                val url = request.url
                // B 激活面板虚拟路径：内存源直供（T12 修订——about:blank 空源桥投递不达，改真源；D10：不出网不落盘）
                if (url.toString() == PANEL_URL) {
                    return WebResourceResponse("text/html", "utf-8", ByteArrayInputStream((panelSource ?: "").toByteArray()))
                }
                // appassets 域 → 本地资产（A 壳/激活页产物）；http(s) 一律空响应拦死（D10「网络关」：
                // 外链字体/脚本/图片 ⇒ 回落系统形态，不报错不空白）；data:/about: 子资源不在此路。
                if (url.scheme == "https" && url.host == ASSET_HOST) return assetLoader.shouldInterceptRequest(url)
                if (url.scheme == "http" || url.scheme == "https") {
                    return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                }
                return null
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val url = request.url
                if (url.scheme == "http" || url.scheme == "https") {
                    runCatching { appContext.startActivity(Intent(Intent.ACTION_VIEW, url)) }
                }
                return true // 其余一律拦死（B 类外链契约：永不在 App 内导航）
            }

            override fun onPageFinished(view: WebView, url: String) {
                htmlEngine.onPageFinished(url) // B 类首帧链的第一环（引擎单飞挂起时才消费）
            }

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                if (view === webView) {
                    MineLog.w(TAG, "WebView 渲染进程崩溃：销毁重建（在飞任务转失败，D5）")
                    _activation.value = null // 激活中崩溃 → 收层（重建零语义损失）
                    bridgeContext = null // T12：实例亡 = 页面亡，桥上下文随之清（监听随实例死，无须 detach）
                    mermaidEngine.invalidate() // A 在飞即刻 Failed ⇒ 降级源码卡
                    htmlEngine.invalidate() // B 在飞同口径
                    view.destroy()
                    webView = null // 下次任务惰性新实例
                }
                return true // 实例已自处理（非正常返回路径）
            }
        }
        view.setDownloadListener(DownloadListener { _, _, _, _, _ -> }) // 下载一律拒（无 listener 默认行为不可控）
        return view
    }

    private fun currentWebView(): WebView = webView ?: createWebView().also { webView = it }

    private fun wrapSvgDocument(svg: String): String = buildString {
        append("<!DOCTYPE html><html><head><meta charset=\"utf-8\">")
        append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">")
        append("<style>html,body{margin:0;padding:0;background:transparent;}svg{display:block;}</style>")
        append("</head><body>").append(svg).append("</body></html>")
    }

    private companion object {
        const val TAG = "RichContentHost"
        const val CACHE_DIR = "richcontent_cache"
        const val EXTERNAL_DIR = "richcontent_external"
        const val ASSET_HOST = "appassets.androidplatform.net"
        const val SHELL_ORIGIN = "https://appassets.androidplatform.net"
        const val PANEL_URL = "https://$ASSET_HOST/panel.html" // B 激活面板虚拟路径（T12 修订：真源桥可达）
        const val MERMAID_RENDERER_VERSION = "mermaid-11.16.0" // 资产版本钉死（缓存键五元组分量，换资产必同步）

        // ComponentCallbacks2 同值字面（API 35 起官方弃用常量本体，数值契约不变——按其文档口径钉死）
        const val TRIM_UI_HIDDEN = 20
        const val TRIM_RUNNING_CRITICAL = 15
        const val TRIM_COMPLETE = 80
    }
}

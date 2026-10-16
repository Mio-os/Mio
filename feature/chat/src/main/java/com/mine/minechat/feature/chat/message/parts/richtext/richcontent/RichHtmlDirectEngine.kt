package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import android.os.SystemClock
import android.view.Choreographer
import android.view.View
import android.webkit.WebView
import com.mine.minechat.core.model.log.MineLog
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs

/**
 * B 类**直载引擎**（html；[RichRenderEngine] 的 WebView 实现——**不预清洗**，渲染即原样文档语义，
 * 坑点 #11）：
 *
 * ## 流程（方案 §3.4「B 类快照管线」）
 * 1. **资源帽**（[RichHtmlGuard]，D10）：超帽 ⇒ 明确错误 ⇒ 协调器 Failed ⇒ 降级源码卡；
 * 2. `onDirectLoad`（宿主接 = mermaid 引擎 invalidate——**直载顶壳宣告**：A 壳在飞任务即刻转失败，
 *    下次 A 渲染重载壳）；
 * 3. **卡片域虚拟路径直载**（2026-10-12 P0，原 `loadDataWithBaseURL(about:blank)`——**无桥**：
 *    minechat 注入对象按 origin 只绑壳域+卡片域，而快照期无桥上下文，B 页照样拿不到；file/content
 *    四关 + 网络拦截归宿主 client）；改域理由 = opaque origin 致 `localStorage` 抛 SecurityError；
 * 4. **Tailwind 编译就绪门**（2026-10-12 P0，GPT 边界 B）：运行时 JIT 编译异步于加载 ⇒ 必须显式等
 *    编译产物收敛，超时 = 明确失败（见 [TailwindReadyGate]）；
 * 4. **首帧稳定**（D12）：onPageFinished → `document.readyState` 查全 complete → 双动画帧
 *    （宿主侧 postOnAnimation×2 = rAF 双帧的桥外等价）；
 * 5. **截帧**（D11/D12）：主线程 JNI 派发（measure/layout + 软件画布 draw；CSS 像素 ×density =
 *    设备像素采样）；**PNG 编码后台线程**；截高 = **min(内容高, 一屏高)**（一屏规则 D1——快照
 *    一屏化与手动定格，不足按内容收、超一屏封顶）+ 单边 4096 硬上限保底（坑点 #12）；
 *
 * ## 生命周期与线程
 * - 协调器单 worker 主线程驱动（同 [MermaidShellEngine] 契约）；onPageFinished 由宿主 client 路由进来；
 * - 取消 = 协作式：摘除挂起回调 ⇒ 迟到回执自然丢弃（作废语义）；已派发的 load 不可中止；
 * - [invalidate] = 实例死亡/壳被顶：在飞任务即刻转失败（不等 15s 截止线）。
 */
internal class RichHtmlDirectEngine(
    private val webViewProvider: () -> WebView,
    private val onDirectLoad: () -> Unit,
    /**
     * 卡片源供给（**2026-10-12 P0**）：装载前把卡片 HTML 交宿主经 [RichContentAssetMap.CARD_URL]
     * 内存直供（原 `loadDataWithBaseURL(about:blank)` 是 opaque origin ⇒ `localStorage` 抛
     * SecurityError、卡片初始化链断；改真源后 storage 可用 + 与壳域隔离）。
     */
    private val supplyCardSource: (String) -> Unit,
    /** 门 v3 中间发射（L1 可显示帧）：宿主接线转协调器同权代次校验后上卡；null = 不发射（单测）。 */
    private val onIntermediate: ((RichRenderSpec, RichSnapshotPayload) -> Unit)? = null,
) : RichRenderEngine {

    /** 挂起中的页完成回调（单飞——协调器串行保证一次只有一个 B 渲染在途）。 */
    private var pageFinished: CancellableContinuation<Unit>? = null

    /** 宿主 client 的 onPageFinished 路由入口（主线程）。 */
    fun onPageFinished(url: String) {
        // 2026-10-12 P0：卡片改住 cardassets 虚拟路径（原 about:blank）；两种形态都认（回滚安全）
        if (url == CARD_URL || url == BLANK_BASE) pageFinished?.let { if (it.isActive) it.resume(Unit) }
    }

    /** 实例死亡/壳被顶：在飞转失败（同 [MermaidShellEngine.invalidate] 语义）。 */
    fun invalidate() {
        pageFinished?.let { if (it.isActive) it.resumeWithException(IllegalStateException("B 直载实例失效")) }
        pageFinished = null
    }

    override suspend fun render(spec: RichRenderSpec, document: String?): RichSnapshotPayload = withContext(Dispatchers.Main) {
        // ⚠ withContext(Dispatchers.Main)（非 immediate）：管线每步挂起恢复都经 looper 队列出栈再入
        // ——宿主 scope 是 Main.immediate，恢复=内联合进 chromium 回调栈（onPageFinished/帧回调里
        // 再 measure/layout = 重入，光栅空产出，真机实证 2026-10-10）。一步 dispatch 隔离即治。
        if (spec.language != "html") error("本引擎只管 html（B 类直载）；mermaid 走 A 壳")
        // 定格通道（快照一屏化 D2）：实载文档 = 剥净 script 的当前 DOM；spec.source 只作缓存键。
        val doc = document ?: spec.source
        RichHtmlGuard.rejectReason(doc)?.let { error("B 类超帽：$it") }
        onDirectLoad() // 顶壳宣告（宿主接线：A 壳在飞即刻转失败 + 下次 A 渲染重载）
        val webView = webViewProvider()
        webView.stopLoading() // 杀在飞导航（激活刷新 reload 等）：防旧文档顶掉本次数据装载（2026-10-11 真机实证 jsHeight=面板钉高）
        // **2026-10-12 P0**：改走卡片域虚拟路径（内存直供）——有效 https origin ⇒ localStorage 可用；
        // 原 about:blank 为 opaque origin，卡片 setItem 抛 SecurityError 致后续渲染全不执行。
        // ⚠ 快照用 CARD_URL、激活用 CARD_PANEL_URL（同源异径）：共用一个实例时 onPageFinished 按 URL
        // 路由，同 URL 会让两路互相唤醒（见 RichContentAssetMap.CARD_URL KDoc）。
        supplyCardSource(ensureViewportMeta(doc))
        webView.loadUrl(RichContentAssetMap.CARD_URL)
        awaitPageFinished()
        awaitDomComplete(webView)
        // **2026-10-12 P0 就绪信号**（GPT 边界 B）：Tailwind Play CDN 是运行时 JIT，编译异步于页面加载，
        // readyState/双帧/像素稳定均不能证明编译完成；超时 = 明确失败（不落缓存、降级源码卡），绝不假装成功。
        // 判据随**实载文档**（定格 DOM 剥净 script ⇒ 无 Tailwind 标签 ⇒ NotNeeded，编译产物已烙 style 带来）。
        when (val tailwind = TailwindReadyGate.await(doc, { evaluate(webView, it) })) {
            TailwindReadyGate.Outcome.Ready ->
                MineLog.w(TAG, "Tailwind 编译就绪（已等编译产物收敛）")
            TailwindReadyGate.Outcome.NotNeeded -> Unit
            TailwindReadyGate.Outcome.TimedOut ->
                error("Tailwind 编译未在 ${TailwindReadyGate.DEFAULT_TIMEOUT_MS}ms 内就绪：宁缺勿假，拒收本次快照")
        }
        awaitTwoFrames()
        // TODO(debug) 文档身份证别线（空文档 vs 旧面板文档 vs 装载正常；结案后移除）
        MineLog.w(TAG, "B文档: ${evaluate(webView, DOC_ID_JS)} docLen=${doc.length}")
        val heightPx = layoutDocument(webView, spec.widthPx) // 两遍排版：浏览器样视口量文档高 → 实高重排
        awaitRerasterSettle(webView) // 重排后等新帧（detached 视图光栅停在旧帧——真机实证，见类 KDoc）
        MineLog.w(TAG, "B文档2: ${evaluate(webView, DOC_ID_JS)}") // TODO(debug) 重排后复核；结案后移除
        val blank = awaitRichVisualGate(
            spec = spec,
            widthPx = spec.widthPx,
            heightPx = heightPx,
            eval = { evaluate(webView, it) },
            twoFrames = { awaitTwoFrames() },
            probe = { w, h, pw, ph -> captureProbe(webView, w, h, pw, ph) },
            captureEncode = { w, h -> encodePng(capture(webView, w, h), w) },
            onIntermediate = onIntermediate,
        ) // 视觉稳定门 v3：分级渐进交付（门体住 RichVisualGate.kt）
        if (blank) error("B 类空帧拒收：门内零非纯色探针（旧文档/空文档/光栅死）——宁缺勿假不落盘")
        val finalHeightPx = remeasureAfterGate(webView, spec.widthPx, heightPx) // 方案 A 验证版：门出口复量
        val (bytes, aspect) = encodePng(capture(webView, spec.widthPx, finalHeightPx), spec.widthPx)
        MineLog.w(TAG, "B截帧: w=${spec.widthPx} h=$finalHeightPx${if (finalHeightPx != heightPx) " pre=$heightPx" else ""} aspect=$aspect bytes=${bytes.size}") // TODO(debug) 复现诊断，结案后移除
        RichSnapshotPayload(kind = RichSnapshotPayload.Kind.Raster, aspectRatio = aspect, raster = bytes)
    }

    /** onPageFinished 挂起等待（取消协作式：摘回调 ⇒ 迟到事件丢弃）。 */
    private suspend fun awaitPageFinished() = suspendCancellableCoroutine { continuation ->
        pageFinished = continuation
        continuation.invokeOnCancellation { if (pageFinished === continuation) pageFinished = null }
    }

    /** DOM ready 轮询（onPageFinished 后仍可能 interactive；brief 轮询至 complete，截止线归协调器）。 */
    private suspend fun awaitDomComplete(webView: WebView) {
        repeat(READY_POLL_LIMIT) {
            val state = evaluate(webView, "document.readyState")?.trim('"')
            if (state == "complete") return
            delay(READY_POLL_INTERVAL_MS)
        }
        error("B 类 DOM 未达 complete（onPageFinished 后 ${READY_POLL_LIMIT * READY_POLL_INTERVAL_MS}ms）")
    }

    /** 首帧稳定：双 Choreographer 帧回调（rAF 双帧的桥外等价——Choreographer 是 looper 级设施，未挂靠视图照跑；View.postOnAnimation 对 detached 视图 queued-until-attach 会饿死）。 */
    private suspend fun awaitTwoFrames() = suspendCancellableCoroutine { continuation ->
        Choreographer.getInstance().postFrameCallback {
            Choreographer.getInstance().postFrameCallback { frameTimeNanos ->
                if (continuation.isActive) continuation.resume(Unit)
            }
        }
    }

    /**
     * **重排后再光栅等待**（真机实证 2026-10-10，8ea2cba8）：detached WebView 重排后 Chromium 光栅
     * 停在旧帧，立即 draw = 空白；双帧 + evaluate 往返（激发渲染器出帧）+ 短延时后内容才在软件
     * 画布上。不做此步 = 快照全白（真机探针矩阵结论，记 方案 §6）。
     */
    private suspend fun awaitRerasterSettle(webView: WebView) {
        awaitTwoFrames()
        evaluate(webView, "1+1") // 渲染器往返：促其对新排版出帧
        delay(RERASTER_SETTLE_MS)
    }

    /** evaluateJavascript 挂起封装（主线程派发 + 挂起等回执，D11 两段式）。 */
    private suspend fun evaluate(webView: WebView, script: String): String? =
        suspendCancellableCoroutine { continuation ->
            webView.evaluateJavascript(script) { value ->
                if (continuation.isActive) continuation.resume(value)
            }
        }

    /**
     * 两遍排版（主线程）：第一遍按**一屏视口**（宽 × 当前方向屏比，快照一屏化 D1）排版触发回流，
     * 文档高从 **DOM 读**（[measureDocumentHeightJs]），第二遍按**截高**铺满 = [captureHeightPx]
     * （min(内容高, 一屏高)——不足按内容收、超一屏封顶；硬上限 [MAX_SNAPSHOT_SIDE_PX]）。
     * 排版后必经 [awaitRerasterSettle] 才可画。
     *
     * ⚠ 首遍视口不能矮（2026-10-11 两轮真机实证，症状「长 HTML 压成一条杠」）：矮视口把视口相对
     * 布局（`html,body{height:100%}`、`100vh`、百分比链）**整体量塌**。一屏视口恒为「正常浏览器样」
     * 视口（纵屏比 4:3 更高、横屏更矮但非退化），且与激活层视口高**同比例** ⇒ vh 类页面快照/激活
     * 两路排版一致（vh=0 案的直接教训）。流式文档溢出视口（内容自然高）、vh 文档铺满视口——都真。
     */
    private suspend fun layoutDocument(webView: WebView, widthPx: Int): Int {
        val density = webView.resources.displayMetrics.density.coerceAtLeast(1f)
        val viewportHeightPx = oneScreenHeightPx(webView, widthPx)
        webView.measure(spec(widthPx), spec(viewportHeightPx))
        webView.layout(0, 0, widthPx, viewportHeightPx)
        // vh 契约兜底（坏页钉像素高，正常页零触碰）：必须在第一遍排版**后**——此前视图未量、
        // innerHeight=0 判定不成立；此后视口 = 一屏测量值，判定与钉高都可信。
        evaluate(webView, REPAIR_VH_JS)
        val documentCss = measureDocumentHeightJs(webView)
        val documentHeight = (documentCss * density).toInt().coerceAtLeast(1)
        val heightPx = captureHeightPx(documentHeight, widthPx, screenAspectOf(webView))
        MineLog.w(TAG, "B布局: width=$widthPx jsHeight=$documentCss docH=$documentHeight hPx=$heightPx(oneScreen=${viewportHeightPx})") // TODO(debug) 复现诊断，结案后移除
        webView.measure(spec(widthPx), spec(heightPx))
        webView.layout(0, 0, widthPx, heightPx)
        return heightPx
    }

    /**
     * **方案 A 验证版 = 门出口复量文档高**（2026-10-11 GPT 裁决阶段 2 施工）：治「门前量高撞
     * 动画峰值冻结 ⇒ 白尾进帧进缓存」（复杂动效页 1195 vs 稳定 912 实证）。门前冻结语义不动；
     * 仅非 blank 出口走本路。**静态页零代价**（单读数在阈内即回，≈一次 evaluate）；可疑才付
     * 双读数间隔。判稳不凭单次读数：r1 越阈 = 嫌疑，r1==r2（隔 [REMEASURE_READ_GAP_MS]）才重排；
     * 重排后 [awaitRerasterSettle] + 两探针 <τ 确认（[REMEASURE_CONFIRM_ROUNDS] 轮上限）；
     * **每渲染至多重排 [REMEASURE_MAX_ROUNDS] 次**（去重防循环）；读数漂移（r1≠r2）= 布局仍在
     * 动 ⇒ 保持当前高不赌（宁留旧高不裁内容）。阈值 = max([REMEASURE_DELTA_CSS]×density,
     * pre×[REMEASURE_DELTA_PCT]%)，**初值候选以 B复量 日志标定、不写死实测差**。
     */
    private suspend fun remeasureAfterGate(webView: WebView, widthPx: Int, preHeightPx: Int): Int {
        val density = webView.resources.displayMetrics.density.coerceAtLeast(1f)
        // TODO(debug) 白尾凶手取证（结案后移除）：不可见占位节点数 + 越界深节点标签/类/rect/opacity
        MineLog.w(TAG, "B深探: ${evaluate(webView, DEEP_PROBE_JS)}")
        val threshold = maxOf((REMEASURE_DELTA_CSS * density).toInt(), preHeightPx * REMEASURE_DELTA_PCT / 100)
        var current = preHeightPx
        var relaid = 0
        while (relaid < REMEASURE_MAX_ROUNDS) {
            val r1 = readHeightPx(webView, density)
            if (abs(r1 - current) <= threshold) {
                MineLog.w(TAG, "B复量: pre=$preHeightPx r1=$r1 thr=$threshold act=keep") // TODO(debug) 标定后移除
                break
            }
            delay(REMEASURE_READ_GAP_MS)
            val r2 = readHeightPx(webView, density)
            if (r1 != r2) {
                MineLog.w(TAG, "B复量: pre=$preHeightPx r1=$r1 r2=$r2 act=reading-drift-keep") // TODO(debug)
                break
            }
            relaid++
            current = captureHeightPx(r2, widthPx, screenAspectOf(webView)) // 一屏封顶同步施于复量路（D1）
            webView.measure(spec(widthPx), spec(current))
            webView.layout(0, 0, widthPx, current)
            awaitRerasterSettle(webView)
            MineLog.w(TAG, "B复量: pre=$preHeightPx cur=$current delta=${abs(current - preHeightPx)} act=remeasure#$relaid") // TODO(debug)
        }
        if (relaid == 0) return preHeightPx
        val probeW = maxOf(1, widthPx / VISUAL_PROBE_SCALE)
        val probeH = maxOf(1, current / VISUAL_PROBE_SCALE)
        var p = captureProbe(webView, widthPx, current, probeW, probeH)
        var stable = false
        repeat(REMEASURE_CONFIRM_ROUNDS) {
            if (stable) return@repeat
            delay(VISUAL_PROBE_INTERVAL_MS)
            awaitTwoFrames()
            evaluate(webView, "1+1")
            val q = captureProbe(webView, widthPx, current, probeW, probeH)
            stable = probeDiff(p, q).first < TAU_STABLE
            p = q
        }
        MineLog.w(TAG, "B复量: cur=$current confirm=${if (stable) "stable" else "unstable-cap"}") // TODO(debug)
        return current
    }

    /** 文档高读数以设备像素计（两通道取大，同 [measureDocumentHeightJs]）。 */
    private suspend fun readHeightPx(webView: WebView, density: Float): Int =
        (measureDocumentHeightJs(webView) * density).toInt().coerceIn(1, MAX_SNAPSHOT_SIDE_PX)

    /**
     * DOM 文档高（CSS px）= **元素盒并集底边**（2026-10-11 真机改锚：scrollHeight 含「幻影尾」——
     * 尾 margin / 非 body 伪元素 spacer 等不进任何元素 rect 的溢出，世界环境长页实证 sh1195 vs
     * 盒并集 cb912 vs 卡面墨迹边界 911 三方对账；浏览器滚到底同见空白，快照不为幻影留画布）。
     * cb<24（空塌页/JS 缺页）回落旧公式（scrollHeight 两取大 ∪ contentHeight）兜底。
     */
    private suspend fun measureDocumentHeightJs(webView: WebView): Int {
        val cb = evaluate(webView, CONTENT_BOTTOM_JS)?.trim('"')?.toDoubleOrNull()?.toInt() ?: 0
        if (cb >= 24) return cb
        val js = evaluate(
            webView,
            "Math.max(document.documentElement.scrollHeight, document.body ? document.body.scrollHeight : 0)",
        )?.trim('"')?.toDoubleOrNull()?.toInt()
        return maxOf(js ?: 0, webView.contentHeight.toInt())
    }

    private fun spec(size: Int) = View.MeasureSpec.makeMeasureSpec(size, View.MeasureSpec.EXACTLY)

    /** 当前方向屏比（高/宽；displayMetrics 量不到时 4:3 兜底）。 */
    private fun screenAspectOf(webView: WebView): Float =
        webView.resources.displayMetrics.let { if (it.widthPixels > 0) it.heightPixels.toFloat() / it.widthPixels else 4f / 3f }

    /** 一屏高（一屏规则 D1）：渲染宽 × 屏比，夹 [MAX_SNAPSHOT_SIDE_PX] 保底。 */
    private fun oneScreenHeightPx(webView: WebView, widthPx: Int): Int =
        (widthPx * screenAspectOf(webView)).toInt().coerceIn(1, MAX_SNAPSHOT_SIDE_PX)

    private companion object {
        const val BLANK_BASE = "about:blank" // 历史空域（2026-10-12 P0 起卡片改走 CARD_URL；保留作回滚认路）
        val CARD_URL = RichContentAssetMap.CARD_URL // 卡片域虚拟路径（P0：有效 origin ⇒ storage 可用）
        const val READY_POLL_LIMIT = 100
        const val READY_POLL_INTERVAL_MS = 50L
        const val RERASTER_SETTLE_MS = 100L // 重排后光栅稳定垫（真机实证值，见 awaitRerasterSettle）
        const val REMEASURE_READ_GAP_MS = 250L // 门出口复量双读数间隔（判稳不凭单次读数）
        const val REMEASURE_DELTA_CSS = 24 // 复量触发阈 CSS 下限（初值候选，B复量 日志标定）
        const val REMEASURE_DELTA_PCT = 2 // 复量触发阈百分比分量（相对 pre 高）
        const val REMEASURE_MAX_ROUNDS = 2 // 每渲染重排上限（去重防循环）
        const val REMEASURE_CONFIRM_ROUNDS = 2 // 重排后探针确认轮上限
        // TODO(debug) 文档身份证别探针（结案后移除）：href/ready/子元素数/文档长/视口——判别空文档 vs 旧面板文档
        const val DOC_ID_JS = "location.href.slice(0,40)+'|'+document.readyState+'|b'+(document.body?document.body.childElementCount:-1)+'|len'+document.documentElement.outerHTML.length+'|vp'+innerWidth+'x'+innerHeight"
        // TODO(debug) 白尾凶手取证 v2（结案后移除）：够到文档底的节点样本（**无高度过滤**——v1 的
        // height>40 漏掉了矮小贴底节点）+ body margin-bottom / html padding-bottom / body 伪元素高
        const val DEEP_PROBE_JS = "(function(){var es=document.querySelectorAll('*'),deep=[],cb=0;for(var i=0;i<es.length;i++){var b=es[i].getBoundingClientRect();if(b.height>=24&&b.bottom>cb)cb=b.bottom;if(b.bottom>innerHeight-4&&deep.length<6)deep.push(es[i].tagName+'.'+String(es[i].className).slice(0,20)+'@'+Math.round(b.top)+'-'+Math.round(b.bottom)+'h'+Math.round(b.height));}var bs=getComputedStyle(document.body),hs=getComputedStyle(document.documentElement);return 'sh'+document.documentElement.scrollHeight+' cb'+Math.round(cb)+' bm'+bs.marginBottom+' hp'+hs.paddingBottom+' ba'+getComputedStyle(document.body,'::after').height+'/aa'+getComputedStyle(document.body,'::before').height+' deep['+deep.join(' | ')+']';})()"
        // 文档真内容高 = 元素盒并集底边（display:none 无盒不计；transform 盒含变换后位置；伪元素/
        // margin 幻影溢出不计——见 measureDocumentHeightJs KDoc 真机对账）
        const val CONTENT_BOTTOM_JS = "(function(){var es=document.querySelectorAll('*'),m=0;for(var i=0;i<es.length;i++){var b=es[i].getBoundingClientRect();if(b.bottom>m)m=b.bottom;}return Math.round(m);})()"
        // 门 v3 常数（τ/floor/ε/探针间隔/cap/空帧拒收）住 RichVisualGate.kt（拆文件守 300 硬门）
        const val TAG = "RichRepro" // TODO(debug) 复现诊断，结案后移除
    }
}

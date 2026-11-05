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

// B 类直载引擎（html；RichRenderEngine 的 WebView 实现，不预清洗，渲染即原样文档语义）。
// 流程：资源帽 → 顶壳宣告 → 卡片域虚拟路径直载 → Tailwind 编译就绪门 → 首帧稳定 → 截帧（min(内容高, 一屏高)）。
internal class RichHtmlDirectEngine(
    private val webViewProvider: () -> WebView,
    private val onDirectLoad: () -> Unit,
    // 卡片源供给：装载前把卡片 HTML 交宿主经 CARD_URL 内存直供（有效 origin ⇒ storage 可用）。
    private val supplyCardSource: (String) -> Unit,
    // 门 v3 中间发射（L1 可显示帧）：宿主接线转协调器同权代次校验后上卡；null = 不发射（单测）。
    private val onIntermediate: ((RichRenderSpec, RichSnapshotPayload) -> Unit)? = null,
) : RichRenderEngine {

    // 挂起中的页完成回调（单飞——协调器串行保证一次只有一个 B 渲染在途）。
    private var pageFinished: CancellableContinuation<Unit>? = null

    // 宿主 client 的 onPageFinished 路由入口（主线程）。
    fun onPageFinished(url: String) {
        // P0：卡片改住 cardassets 虚拟路径（原 about:blank）；两种形态都认（回滚安全）
        if (url == CARD_URL || url == BLANK_BASE) pageFinished?.let { if (it.isActive) it.resume(Unit) }
    }

    // 实例死亡/壳被顶：在飞转失败。
    fun invalidate() {
        pageFinished?.let { if (it.isActive) it.resumeWithException(IllegalStateException("B 直载实例失效")) }
        pageFinished = null
    }

    override suspend fun render(spec: RichRenderSpec, document: String?): RichSnapshotPayload = withContext(Dispatchers.Main) {
        // ⚠ 用 withContext(Dispatchers.Main)（非 immediate）：恢复须经 looper 队列出栈，避免在 chromium 回调栈里重入 measure/layout。
        if (spec.language != "html") error("本引擎只管 html（B 类直载）；mermaid 走 A 壳")
        // 定格通道（快照一屏化 D2）：实载文档 = 剥净 script 的当前 DOM；spec.source 只作缓存键。
        val doc = document ?: spec.source
        RichHtmlGuard.rejectReason(doc)?.let { error("B 类超帽：$it") }
        onDirectLoad() // 顶壳宣告（宿主接线：A 壳在飞即刻转失败 + 下次 A 渲染重载）
        val webView = webViewProvider()
        webView.stopLoading() // 杀在飞导航（激活刷新 reload 等）：防旧文档顶掉本次数据装载（2026-10-11 真机实证 jsHeight=面板钉高）
        // P0：改走卡片域虚拟路径（内存直供）——有效 https origin ⇒ localStorage 可用（原 about:blank 为 opaque origin）。
        // ⚠ 快照用 CARD_URL、激活用 CARD_PANEL_URL（同源异径），避免共用一个实例时两路互相唤醒。
        supplyCardSource(ensureViewportMeta(doc))
        webView.loadUrl(RichContentAssetMap.CARD_URL)
        awaitPageFinished()
        awaitDomComplete(webView)
        // Tailwind Play CDN 是运行时 JIT，编译异步于页面加载，须显式等编译产物收敛；超时 = 明确失败不落缓存。
        // 判据随实载文档（定格 DOM 剥净 script ⇒ NotNeeded）。
        when (val tailwind = TailwindReadyGate.await(doc, { evaluate(webView, it) })) {
            TailwindReadyGate.Outcome.Ready ->
                MineLog.w(TAG, "Tailwind 编译就绪（已等编译产物收敛）")
            TailwindReadyGate.Outcome.NotNeeded -> Unit
            TailwindReadyGate.Outcome.TimedOut ->
                error("Tailwind 编译未在 ${TailwindReadyGate.DEFAULT_TIMEOUT_MS}ms 内就绪：宁缺勿假，拒收本次快照")
        }
        awaitTwoFrames()
        MineLog.w(TAG, "B文档: ${evaluate(webView, DOC_ID_JS)} docLen=${doc.length}")
        val heightPx = layoutDocument(webView, spec.widthPx) // 两遍排版：浏览器样视口量文档高 → 实高重排
        awaitRerasterSettle(webView) // 重排后等新帧（detached 视图光栅停在旧帧——真机实证，见类 KDoc）
        MineLog.w(TAG, "B文档2: ${evaluate(webView, DOC_ID_JS)}")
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
        MineLog.w(TAG, "B截帧: w=${spec.widthPx} h=$finalHeightPx${if (finalHeightPx != heightPx) " pre=$heightPx" else ""} aspect=$aspect bytes=${bytes.size}")
        RichSnapshotPayload(kind = RichSnapshotPayload.Kind.Raster, aspectRatio = aspect, raster = bytes)
    }

    // onPageFinished 挂起等待（取消协作式：摘回调 ⇒ 迟到事件丢弃）。
    private suspend fun awaitPageFinished() = suspendCancellableCoroutine { continuation ->
        pageFinished = continuation
        continuation.invokeOnCancellation { if (pageFinished === continuation) pageFinished = null }
    }

    // DOM ready 轮询（onPageFinished 后仍可能 interactive；轮询至 complete，截止线归协调器）。
    private suspend fun awaitDomComplete(webView: WebView) {
        repeat(READY_POLL_LIMIT) {
            val state = evaluate(webView, "document.readyState")?.trim('"')
            if (state == "complete") return
            delay(READY_POLL_INTERVAL_MS)
        }
        error("B 类 DOM 未达 complete（onPageFinished 后 ${READY_POLL_LIMIT * READY_POLL_INTERVAL_MS}ms）")
    }

    // 首帧稳定：双 Choreographer 帧回调（rAF 双帧的桥外等价；View.postOnAnimation 对 detached 视图会饿死）。
    private suspend fun awaitTwoFrames() = suspendCancellableCoroutine { continuation ->
        Choreographer.getInstance().postFrameCallback {
            Choreographer.getInstance().postFrameCallback { frameTimeNanos ->
                if (continuation.isActive) continuation.resume(Unit)
            }
        }
    }

    // 重排后再光栅等待：detached WebView 重排后光栅停在旧帧，双帧 + evaluate 往返 + 短延时后内容才在软件画布上。
    private suspend fun awaitRerasterSettle(webView: WebView) {
        awaitTwoFrames()
        evaluate(webView, "1+1") // 渲染器往返：促其对新排版出帧
        delay(RERASTER_SETTLE_MS)
    }

    // evaluateJavascript 挂起封装（主线程派发 + 挂起等回执）。
    private suspend fun evaluate(webView: WebView, script: String): String? =
        suspendCancellableCoroutine { continuation ->
            webView.evaluateJavascript(script) { value ->
                if (continuation.isActive) continuation.resume(value)
            }
        }

    // 两遍排版（主线程）：第一遍按一屏视口排版触发回流、文档高从 DOM 读；第二遍按截高铺满（captureHeightPx）。
    // ⚠ 首遍视口不能矮：矮视口会把 vh 类视口相对布局整体量塌；一屏视口与激活层视口同比例 ⇒ 快照/激活排版一致。
    private suspend fun layoutDocument(webView: WebView, widthPx: Int): Int {
        val density = webView.resources.displayMetrics.density.coerceAtLeast(1f)
        val viewportHeightPx = oneScreenHeightPx(webView, widthPx)
        webView.measure(spec(widthPx), spec(viewportHeightPx))
        webView.layout(0, 0, widthPx, viewportHeightPx)
        // vh 契约兜底（坏页钉像素高，正常页零触碰）：须在第一遍排版后——视口 = 一屏测量值，判定与钉高才可信。
        evaluate(webView, REPAIR_VH_JS)
        val documentCss = measureDocumentHeightJs(webView)
        val documentHeight = (documentCss * density).toInt().coerceAtLeast(1)
        val heightPx = captureHeightPx(documentHeight, widthPx, screenAspectOf(webView))
        MineLog.w(TAG, "B布局: width=$widthPx jsHeight=$documentCss docH=$documentHeight hPx=$heightPx(oneScreen=${viewportHeightPx})")
        webView.measure(spec(widthPx), spec(heightPx))
        webView.layout(0, 0, widthPx, heightPx)
        return heightPx
    }

    // 门出口复量文档高（方案 A 验证版）：治「门前量高撞动画峰值冻结 ⇒ 白尾进帧进缓存」；静态页零代价。
    // 判稳不凭单次读数（r1==r2 才重排，重排后探针确认）；每渲染至多重排 2 次；读数漂移 = 布局仍在动，保持当前高不赌。
    private suspend fun remeasureAfterGate(webView: WebView, widthPx: Int, preHeightPx: Int): Int {
        val density = webView.resources.displayMetrics.density.coerceAtLeast(1f)
        MineLog.w(TAG, "B深探: ${evaluate(webView, DEEP_PROBE_JS)}")
        val threshold = maxOf((REMEASURE_DELTA_CSS * density).toInt(), preHeightPx * REMEASURE_DELTA_PCT / 100)
        var current = preHeightPx
        var relaid = 0
        while (relaid < REMEASURE_MAX_ROUNDS) {
            val r1 = readHeightPx(webView, density)
            if (abs(r1 - current) <= threshold) {
                MineLog.w(TAG, "B复量: pre=$preHeightPx r1=$r1 thr=$threshold act=keep")
                break
            }
            delay(REMEASURE_READ_GAP_MS)
            val r2 = readHeightPx(webView, density)
            if (r1 != r2) {
                MineLog.w(TAG, "B复量: pre=$preHeightPx r1=$r1 r2=$r2 act=reading-drift-keep")
                break
            }
            relaid++
            current = captureHeightPx(r2, widthPx, screenAspectOf(webView)) // 一屏封顶同步施于复量路（D1）
            webView.measure(spec(widthPx), spec(current))
            webView.layout(0, 0, widthPx, current)
            awaitRerasterSettle(webView)
            MineLog.w(TAG, "B复量: pre=$preHeightPx cur=$current delta=${abs(current - preHeightPx)} act=remeasure#$relaid")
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
        MineLog.w(TAG, "B复量: cur=$current confirm=${if (stable) "stable" else "unstable-cap"}")
        return current
    }

    // 文档高读数以设备像素计（两通道取大）。
    private suspend fun readHeightPx(webView: WebView, density: Float): Int =
        (measureDocumentHeightJs(webView) * density).toInt().coerceIn(1, MAX_SNAPSHOT_SIDE_PX)

    // DOM 文档高（CSS px）= 元素盒并集底边（scrollHeight 含尾 margin/伪元素等幻影溢出，快照不为幻影留画布）；
    // cb<24（空塌页/JS 缺页）回落旧公式兜底。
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

    // 当前方向屏比（高/宽；displayMetrics 量不到时 4:3 兜底）。
    private fun screenAspectOf(webView: WebView): Float =
        webView.resources.displayMetrics.let { if (it.widthPixels > 0) it.heightPixels.toFloat() / it.widthPixels else 4f / 3f }

    // 一屏高：渲染宽 × 屏比，夹 MAX_SNAPSHOT_SIDE_PX 保底。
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
        const val DOC_ID_JS = "location.href.slice(0,40)+'|'+document.readyState+'|b'+(document.body?document.body.childElementCount:-1)+'|len'+document.documentElement.outerHTML.length+'|vp'+innerWidth+'x'+innerHeight"
        const val DEEP_PROBE_JS = "(function(){var es=document.querySelectorAll('*'),deep=[],cb=0;for(var i=0;i<es.length;i++){var b=es[i].getBoundingClientRect();if(b.height>=24&&b.bottom>cb)cb=b.bottom;if(b.bottom>innerHeight-4&&deep.length<6)deep.push(es[i].tagName+'.'+String(es[i].className).slice(0,20)+'@'+Math.round(b.top)+'-'+Math.round(b.bottom)+'h'+Math.round(b.height));}var bs=getComputedStyle(document.body),hs=getComputedStyle(document.documentElement);return 'sh'+document.documentElement.scrollHeight+' cb'+Math.round(cb)+' bm'+bs.marginBottom+' hp'+hs.paddingBottom+' ba'+getComputedStyle(document.body,'::after').height+'/aa'+getComputedStyle(document.body,'::before').height+' deep['+deep.join(' | ')+']';})()"
        // 文档真内容高 = 元素盒并集底边（display:none 无盒不计；伪元素/margin 幻影溢出不计）
        const val CONTENT_BOTTOM_JS = "(function(){var es=document.querySelectorAll('*'),m=0;for(var i=0;i<es.length;i++){var b=es[i].getBoundingClientRect();if(b.bottom>m)m=b.bottom;}return Math.round(m);})()"
        // 门 v3 常数（τ/floor/ε/探针间隔/cap/空帧拒收）住 RichVisualGate.kt
        const val TAG = "RichRepro"
    }
}

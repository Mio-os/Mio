package com.mine.minechat.core.tools.local.webgrab

import android.content.Context
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** 抓取结果：成功给正文文本，失败给可读原因（工具层铁律：绝不向 dispatcher 抛异常）。 */
internal sealed interface GrabOutcome {
    data class Ok(val text: String, val finalUrl: String, val truncated: Boolean) : GrabOutcome
    data class Fail(val message: String) : GrabOutcome
}

/**
 * **无界面 WebView 抓取引擎**：进 URL → 等页面自己的 JS 渲染完 → 注入脚本取结果 → 分块读回。
 *
 * 三条硬约束（改代码前先读，全是真机踩出来的）：
 *  1. **全程主线程**：WebView 的 JNI 调用必须在带 Looper 的主线程；本类用 [Handler] 串行推进状态机，
 *     不依赖 `Dispatchers.Main`（core:tools 不带 coroutines-android，故不能引它）。
 *  2. **不挂窗口也能渲染**：视图 detached 但显式给 `MATCH_PARENT` 布局参数 + 手动 `measure/layout`
 *     造出真实排版视口。仓库内 `RichHtmlDirectEngine` 已用同一手法真机跑通「detached + 网络 + JS」。
 *     ⚠ 必须写 LP：裸 View 的测量约束不等于 `LayoutParams`，缺了它视口高会被填成 0。
 *  3. **单实例串行**：全局一个 [Mutex]，一次只抓一个 URL；用完立刻 `destroy()`，
 *     绝不建池、绝不常驻（渲染内存留给聊天页富内容，见方案 §5）。
 *
 * 超时分层：加载超时 [LOAD_TIMEOUT_MS]（页面本身没回来）+ 渲染稳定等待
 * （回来了但 JS 迟迟不产内容，轮询正文长度，稳定即走，上限 [MAX_POLL_ROUNDS] 轮）。
 * 单次抓取的完整流程住 [WebGrabSession]。
 */
internal class WebGrabEngine(
    private val appContext: Context,
    /** Turndown 源码（26KB，assets 只读一次）；为空时 Markdown 档由工具层报可读错误，不在此处炸。 */
    private val turndownJs: String,
) {

    private val main = Handler(Looper.getMainLooper())

    /** 串行闸：WebView 重资源 + 渲染进程共享，并发抓取只会互抢内存。 */
    private val gate = Mutex()

    suspend fun grab(url: String, format: GrabFormat): GrabOutcome = gate.withLock {
        suspendCancellableCoroutine { cont ->
            val session = WebGrabSession(
                appContext = appContext,
                main = main,
                turndownJs = turndownJs,
                url = url,
                format = format,
                cont = cont,
            )
            cont.invokeOnCancellation { main.post { session.abort() } }
            main.post { session.start() }
        }
    }

    internal companion object {
        /** 伪装成手机 Chrome（无 WebView 标识）：既避开部分爬虫检测，又让站点按手机自适应渲染。 */
        const val BROWSER_UA =
            "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"

        const val LOAD_TIMEOUT_MS = 20_000L
        const val POLL_INTERVAL_MS = 250L

        /** 判稳轮上限（≈ 250ms × 16 = 4s 额外等待；再久是站点自身慢，由上层放弃）。 */
        const val MAX_POLL_ROUNDS = 16

        const val CHUNK_CHARS = 100_000

        /** 单次抓取上限：超大页面既不进内存也不进模型上下文（超出由工具层提示分段）。 */
        const val MAX_OUTPUT_CHARS = 2_000_000

        const val DEFAULT_VIEWPORT_W = 1080
        const val DEFAULT_VIEWPORT_H = 2400

        /** 视口高 = 宽的 3 倍（约 3 屏），够触发常见懒加载。 */
        const val VIEWPORT_ASPECT = 3.0

        /** 只问「有多少字」的探针：不产生大字符串，用 textContent 避免依赖布局。 */
        const val LEN_JS =
            "(function(){try{return (document.body?(document.body.textContent||''):'').length;}catch(e){return -1;}})()"
    }
}

package com.mine.mio.core.tools.local.webgrab

import android.content.Context
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

// 无界面 WebView 抓取引擎（Android 适配层）：进 URL → 等 JS 渲染稳定 → 注入脚本取结果 → 分块读回。
// 硬约束：全程主线程（Handler 推进）；detached 视图须显式 MATCH_PARENT + 手动 measure/layout；
// 单实例串行（全局 Mutex），用完立即 destroy。单次抓取流程在 WebGrabSession。
internal class WebGrabEngine(
    private val appContext: Context,
    // Turndown 源码（classpath 资源只读一次）；为空时 Markdown 档由工具层报可读错误。
    private val turndownJs: String,
) : WebPageFetcher {

    private val main = Handler(Looper.getMainLooper())

    // 串行闸：WebView 重资源，并发抓取只会互抢内存。
    // SHARED_GATE 为模块级共享——谷歌工具组（结构化抽取与 Lens 上传）与 url_content 同一把闸，
    // 两装配实例也互斥，渲染进程内存安全跨组成立。
    private val gate = SHARED_GATE

    override suspend fun fetch(url: String, format: GrabFormat): GrabOutcome = grab(url, format)

    suspend fun grab(url: String, format: GrabFormat): GrabOutcome {
        val blocked = withContext(Dispatchers.IO) { WebGrabSsrfGuard.checkUrl(url) }
        if (blocked != null) return GrabOutcome.Fail(blocked)
        return gate.withLock {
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
    }

    internal companion object {
        // 模块级唯一串行闸（webgrab 与 google 两组共用）。
        val SHARED_GATE = Mutex()

        const val LOAD_TIMEOUT_MS = 20_000L
        const val POLL_INTERVAL_MS = 250L

        // 判稳轮上限（≈250ms × 16 = 4s 额外等待）。
        const val MAX_POLL_ROUNDS = 16

        const val CHUNK_CHARS = 100_000

        // 单次抓取上限：超大页面既不进内存也不进模型上下文。
        const val MAX_OUTPUT_CHARS = 2_000_000

        const val DEFAULT_VIEWPORT_W = 1080
        const val DEFAULT_VIEWPORT_H = 2400

        // 视口高 = 宽的 3 倍（约 3 屏），够触发常见懒加载。
        const val VIEWPORT_ASPECT = 3.0

        // 只问「有多少字」的探针：不产生大字符串，用 textContent 避免依赖布局。
        const val LEN_JS =
            "(function(){try{return (document.body?(document.body.textContent||''):'').length;}catch(e){return -1;}})()"
    }
}

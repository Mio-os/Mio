package com.mine.mio.core.tools.local.webgrab

// 抓取结果：成功给正文文本，失败给可读原因。
sealed interface GrabOutcome {
    data class Ok(val text: String, val finalUrl: String, val truncated: Boolean) : GrabOutcome
    data class Fail(val message: String) : GrabOutcome
}

// 网页抓取端口：Android 端由 WebGrabEngine（无界面 WebView）实现。
interface WebPageFetcher {
    suspend fun fetch(url: String, format: GrabFormat): GrabOutcome
}

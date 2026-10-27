package com.mine.minechat.core.tools.local.webgrab

/**
 * **反爬重试决策**（纯 Kotlin 状态，零 Android ⇒ JVM 可测）。
 *
 * 真机实证触发：自带浏览器能开、只有本工具 429。站点在**首页**下发反爬 cookie
 * （cf_clearance 一类），浏览器早就存着它；工具每次冷启动都是空 cookie 罐直取深层页 ⇒
 * 被判异常流量。对策 = 首次被拒时先访一次站点根，拿到 cookie 再取目标页。
 *
 * 三条边界（都有测试钉着）：
 *  - **只重试一次**：第二次仍被拒就如实报拒绝，绝不拿站点当靶子刷；
 *  - **只对拒绝态重试**：429/403/503 有意义，404/500 重试无意义；
 *  - **状态可复位**：预热页自己的 HTTP 状态不能污染目标页的判断。
 */
internal class WebGrabRetryPolicy(private val url: String) {

    /** 主文档最近的 HTTP 状态；0 = 没有错误回调（正常）。 */
    var mainFrameStatus: Int = 0
        private set

    /** 预热页正在加载中：它的 onPageFinished 不能当目标页处理。 */
    var warmingUp: Boolean = false
        private set

    /** 是否已用掉那一次预热重试。 */
    var warmUpRetried: Boolean = false
        private set

    /** 记下主文档状态（WebView 回调用）。 */
    fun onMainFrameStatus(status: Int) {
        mainFrameStatus = status
    }

    /** 决定下一步：返回 [Action.Fail] 或 [Action.WarmUpRetry]。 */
    fun decide(): Action = when {
        mainFrameStatus == 0 || !WebGrabHeaders.isRejected(mainFrameStatus) -> Action.Proceed
        warmUpRetried || !WebGrabHeaders.shouldWarmUpRetry(mainFrameStatus) ->
            Action.Fail(WebGrabHeaders.rejectionHint(mainFrameStatus))
        else -> {
            val origin = WebGrabHeaders.originOf(url)
            if (origin == null) {
                Action.Fail(WebGrabHeaders.rejectionHint(mainFrameStatus))
            } else {
                warmUpRetried = true
                warmingUp = true
                mainFrameStatus = 0
                Action.WarmUpRetry(origin)
            }
        }
    }

    /** 预热页加载完：可以重新取目标页了。 */
    fun onWarmUpFinished() {
        warmingUp = false
        mainFrameStatus = 0
    }

    sealed interface Action {
        /** 正常页面，继续抓。 */
        data object Proceed : Action

        /** 先访站点根预热，再重取目标页。 */
        data class WarmUpRetry(val origin: String) : Action

        /** 拒绝态且无可重试余地：如实报错。 */
        data class Fail(val message: String) : Action
    }
}

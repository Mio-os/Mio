package com.mine.minechat.core.domain.debug

/**
 * 「记录 HTTP 响应体」调试开关的**同步快照**（设置页 → OkHttp 拦截器）。
 *
 * 为什么需要这一层：开关权威值在 Preferences DataStore 里，读取是 suspend + Flow；而
 * `NetworkDebugInterceptor` 跑在 OkHttp 线程的同步调用栈上，既不能挂起也不该每次请求都去读盘。
 * 故由 app 启动时订阅一次偏好流（冷启动即回填、此后每次拨动即时同步），拦截器只读这里的
 * `@Volatile` 布尔——零阻塞、零 IO、拨动即生效（下一条请求起）。
 *
 * 默认关：出厂不采集响应体（抓包页只在调试页手动开启后才多出「响应体」内容）。
 */
class HttpCaptureGate(enabled: Boolean = false) {

    @Volatile
    private var flag: Boolean = enabled

    /** 当前是否采集响应体（拦截器同步读，O(1)）。 */
    val enabled: Boolean
        get() = flag

    /** 写入最新开关值（app 侧偏好流收集器调用；可在任意线程）。 */
    fun set(enabled: Boolean) {
        flag = enabled
    }
}
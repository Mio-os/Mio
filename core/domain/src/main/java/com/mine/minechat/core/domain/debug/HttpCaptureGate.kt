package com.mine.minechat.core.domain.debug

// 「记录 HTTP 响应体」调试开关的同步快照，供 OkHttp 拦截器零 IO 读取；默认关。
class HttpCaptureGate(enabled: Boolean = false) {

    @Volatile
    private var flag: Boolean = enabled

    // 当前是否采集响应体（拦截器同步读）
    val enabled: Boolean
        get() = flag

    // 写入最新开关值（app 侧偏好流收集器调用）
    fun set(enabled: Boolean) {
        flag = enabled
    }
}
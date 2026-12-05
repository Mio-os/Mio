package com.mine.mio.core.model.log

import java.util.concurrent.CopyOnWriteArrayList

// 调试探针运行时分项开关（纯内存态，重启应用自动归零，服务端默认全关）：
// - uiPerfOn：正文渲染耗时（RichPerf / BodyBuild）与 Android 硬件 FrameMetrics 帧率统计
// - scrollTraceOn：聊天列表滚动逐帧坐标、卡帧心跳与 Markdown 缓存命中追踪（ChatScroll）
// - agentDebugOn：后台 Agent 换模、上下文超限恢复、流式分片与工具循环压缩日志
// - BACK_GESTURE_PROBE_ON：侧滑返回拦截取证（会改变返回手势行为，恒为编译期关闭，不暴露给运行期开关）
object ProbeGate {

    const val BACK_GESTURE_PROBE_ON: Boolean = false

    @Volatile
    var uiPerfOn: Boolean = false
        private set

    @Volatile
    var scrollTraceOn: Boolean = false
        private set

    @Volatile
    var agentDebugOn: Boolean = false
        private set

    // 兼容旧总闸读点：任一分项打开即为 true；全关时仅做内存布尔读，零开销。
    val ON: Boolean
        get() = uiPerfOn || scrollTraceOn || agentDebugOn

    val anyUiOn: Boolean
        get() = uiPerfOn || scrollTraceOn

    fun interface Listener {
        fun onChanged()
    }

    private val listeners = CopyOnWriteArrayList<Listener>()

    fun addListener(listener: Listener): () -> Unit {
        listeners.add(listener)
        return { listeners.remove(listener) }
    }

    fun setUiPerf(enabled: Boolean) {
        if (uiPerfOn == enabled) return
        uiPerfOn = enabled
        notifyListeners()
    }

    fun setScrollTrace(enabled: Boolean) {
        if (scrollTraceOn == enabled) return
        scrollTraceOn = enabled
        notifyListeners()
    }

    fun setAgentDebug(enabled: Boolean) {
        if (agentDebugOn == enabled) return
        agentDebugOn = enabled
        notifyListeners()
    }

    fun resetAll() {
        if (!uiPerfOn && !scrollTraceOn && !agentDebugOn) return
        uiPerfOn = false
        scrollTraceOn = false
        agentDebugOn = false
        notifyListeners()
    }

    private fun notifyListeners() {
        for (listener in listeners) {
            listener.onChanged()
        }
    }
}

package com.mine.mio.core.agent.orchestrate

import com.mine.mio.core.agent.AgentLoopListener
import com.mine.mio.core.domain.lifecycle.TurnActivity

// 将可插拔钩子的活动切换翻译为成对的 AgentLoopListener.onActivityStarted / onActivityEnded，
// 保证异常或取消退出时不会在 KernelLive 留下悬挂活动态。
fun AgentLoopListener.activityReporter(): (TurnActivity?) -> Unit {
    val lock = Any()
    var active: TurnActivity? = null
    return { next ->
        synchronized(lock) {
            if (active != next) {
                active?.let { prev -> onActivityEnded(prev.hookId, prev.stage) }
                active = next
                next?.let { cur -> onActivityStarted(cur.hookId, cur.stage, cur.label) }
            }
        }
    }
}

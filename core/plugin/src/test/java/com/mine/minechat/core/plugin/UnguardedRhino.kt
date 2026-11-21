package com.mine.minechat.core.plugin

import org.mozilla.javascript.Context
import org.mozilla.javascript.Undefined

// 无守卫对照（攻防测试专用）：证明不设防时 JVM 类路径对 JS 全暴露——生产路径禁用，仅测试引用。
internal class UnguardedRhino {
    fun execute(script: String, scriptName: String = "unguarded.js"): Any? {
        val cx = Context.enter()
        try {
            cx.optimizationLevel = -1
            val scope = cx.initStandardObjects()
            val result = cx.evaluateString(scope, script, scriptName, 1, null)
            return if (result === Undefined.instance) null else result
        } finally {
            Context.exit()
        }
    }
}

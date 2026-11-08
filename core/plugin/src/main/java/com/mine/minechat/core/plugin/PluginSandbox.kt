package com.mine.minechat.core.plugin

import org.mozilla.javascript.BaseFunction
import org.mozilla.javascript.ClassShutter
import org.mozilla.javascript.Context
import org.mozilla.javascript.ContextFactory
import org.mozilla.javascript.Scriptable
import org.mozilla.javascript.ScriptableObject
import org.mozilla.javascript.Undefined
import org.mozilla.javascript.Wrapper

// 插件沙箱异常：可读中文失败态（预算/超时/脚本错误/桥失败的统一出口）。
class PluginSandboxException(message: String, cause: Throwable? = null) : IllegalStateException(message, cause)

// 白名单桥：宿主能力的唯一暴露面——JS 只看得见注册过的函数，函数体在 Kotlin 侧执行，返回值只收 JS 原语。
fun interface PluginBridge {
    fun call(arguments: List<String>): String?
}

// M0 引擎封装：Rhino 沙箱 = 互操作关死（ClassShutter 全拒）+ 指令预算 + 墙钟超时 + 白名单桥（方案 D3/D8）。
// 守卫链：ClassShutter 拒一切 Java 类访问 → observeInstructionCount 掐死循环与超时 → 桥白名单收口宿主能力。
class PluginSandbox(
    private val instructionBudget: Int = DEFAULT_INSTRUCTION_BUDGET,
    private val timeoutMs: Long = DEFAULT_TIMEOUT_MS,
) {

    // 执行插件脚本：返回末表达式的 JS 原语（String/Double/Boolean/null），不泄 Java 对象。
    fun execute(script: String, scriptName: String = "plugin.js", bridges: Map<String, PluginBridge> = emptyMap()): Any? {
        val ctx = factory.enterContext()
        try {
            val scope = ctx.initStandardObjects()
            bridges.forEach { (name, bridge) -> ScriptableObject.putProperty(scope, name, BridgeFunction(bridge)) }
            val result = ctx.evaluateString(scope, script, scriptName, 1, null)
            return unwrap(result)
        } catch (e: SandboxInterrupt) {
            throw PluginSandboxException(e.message ?: "插件被中断")
        } catch (e: PluginSandboxException) {
            throw e
        } catch (e: Throwable) {
            throw PluginSandboxException("插件脚本执行失败：${e.message}", e)
        } finally {
            Context.exit()
        }
    }

    private fun unwrap(result: Any?): Any? = when {
        result === Undefined.instance -> null
        result is Wrapper -> result.unwrap()
        else -> result
    }

    private val factory = SandboxContextFactory(instructionBudget, timeoutMs)

    // 中断信号走 Error 通道：Rhino 解释器对 observeInstructionCount 抛 Error 不设防（官方沙箱教程先例）。
    private class SandboxInterrupt(message: String) : Error(message)

    private class SandboxContext(factory: ContextFactory) : Context(factory) {
        internal var startedAt = 0L
        internal var observeCalls = 0
    }

    private class SandboxContextFactory(
        private val budget: Int,
        private val timeoutMs: Long,
    ) : ContextFactory() {
        // ⚠ 子类 Context 必须显式传本工厂：Context() 无参构造自绑全局工厂，观察回调会全数漏进全局空实现（M0 实测踩坑）。
        override fun makeContext(): Context = SandboxContext(this).apply {
            optimizationLevel = -1
            instructionObserverThreshold = OBSERVE_STEP
            @Suppress("DEPRECATION")
            setClassShutter(DenyAllShutter)
            startedAt = System.currentTimeMillis()
        }

        override fun observeInstructionCount(cx: Context, instructionCount: Int) {
            val scx = cx as SandboxContext
            val now = System.currentTimeMillis()
            if (now - scx.startedAt > timeoutMs) throw SandboxInterrupt("插件执行超时（>${timeoutMs}ms），已中断")
            if ((scx.observeCalls + 1) * OBSERVE_STEP > budget) throw SandboxInterrupt("插件指令预算耗尽（>$budget），已中断——疑似死循环")
            scx.observeCalls++
        }
    }

    // 全拒 Java 类：插件碰宿主的唯一通道是注册过的桥函数（D3 硬前提）。
    private object DenyAllShutter : ClassShutter {
        override fun visibleToScripts(fullClassName: String): Boolean = false
    }

    private class BridgeFunction(private val bridge: PluginBridge) : BaseFunction() {
        override fun call(cx: Context, scope: Scriptable, thisObj: Scriptable, args: Array<Any?>): Any? {
            val strings = args.map { if (it === Undefined.instance) "" else it?.toString() ?: "" }
            return try {
                bridge.call(strings)
            } catch (e: Throwable) {
                throw PluginSandboxException("桥函数执行失败：${e.message}", e)
            }
        }
    }

    companion object {
        const val DEFAULT_INSTRUCTION_BUDGET = 50_000_000
        const val DEFAULT_TIMEOUT_MS = 10_000L
        private const val OBSERVE_STEP = 10_000
    }
}

// 无守卫对照（攻防测试专用）：证明不设防时 JVM 类路径对 JS 全暴露——生产路径禁用，仅测试引用。
class UnguardedRhino {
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

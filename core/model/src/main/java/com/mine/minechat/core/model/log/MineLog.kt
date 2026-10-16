package com.mine.minechat.core.model.log

/**
 * 进程级日志汇点（**预期内失败的唯一落点**）。
 *
 * 为什么放在 core:model：`core:model` 是纯 Kotlin java-library（零 Android / Room / 网络），
 * 而本类要同时被 core 与 feature 两侧调用 —— 它必须不依赖 `android.util.Log`。缺省 sink = **空实现**
 * ⇒ JVM 单测零副作用、零 `Stub!` 风险（全仓未开 `testOptions.unitTests.isReturnDefaultValues`，
 * 直接调 `android.util.Log` 在本地单测里会抛）；Android 侧由 app 壳在 `Application` 启动时
 * [install] 到 `android.util.Log`（见 `MineChatApp`）。
 *
 * 契约：**只记不该发生的失败与静默收容**。按契约吞异常返回 null/false 的路径（图片存相册、
 * workenv 用户侧文件操作、读侧未知字面量回读）如果一行都不留，排障就只能靠猜；
 * 热路径的成功分支**禁止**调用本类（每 delta 一次的路径不允许有日志开销）。
 *
 * 线程语义：sink 引用 [Volatile] 可见，调用方任意线程可写；sink 实现自身须线程安全
 * （app 侧 android.util.Log 满足）。
 */
object MineLog {

    /** 日志级别（只留两档：W = 可恢复的预期内失败；E = 需要人看的异常收容）。 */
    enum class Level { W, E }

    /** 汇点。线程安全由实现方负责；实现方**不得抛异常**（本类不做兜底 try/catch，避免热路径双层包装）。 */
    fun interface Sink {
        fun log(level: Level, tag: String, message: String, error: Throwable?)
    }

    /**
     * 静默标签集（[silence] 的落点）。并发集合：app 壳拼装期一次写入、之后全进程只读——
     * 读 = 一次哈希查，契约路径（预期内失败）本就低频，可忽略。
     */
    private val silenced: MutableSet<String> =
        java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap())

    @Volatile
    private var sink: Sink = Sink { _, _, _, _ -> }

    /** 装配汇点（app 壳启动时一次；重复装配以后者为准）。 */
    fun install(sink: Sink) {
        this.sink = sink
    }

    /**
     * 整体静默一个标签（**取证探针发射闸的收口机制**）：收口在汇点——调用点零改动、一处翻转
     * 全家安静；按标签不按级别（同 W 级的契约日志不受牵连）。驱动方 = 全局唯一开关 [ProbeGate]
     * （2026-10-16 用户令；此前为 app 壳手工翻闸口），标签清单与装配见 `MineChatApp`。
     * 用例 = 「结案观察窗」：探针埋点先闭嘴跑几天、无异样再连调用点一起拆。app 壳拼装期调用。
     */
    fun silence(tag: String) {
        silenced.add(tag)
    }

    /** 恢复缺省空实现（单测隔离用）。 */
    fun reset() {
        sink = Sink { _, _, _, _ -> }
    }

    /** 预期内失败（吞掉异常返 null/false 的那类）。 */
    fun w(tag: String, message: String, error: Throwable? = null) {
        if (tag in silenced) return
        sink.log(Level.W, tag, message, error)
    }

    /** 收容了异常但仍继续的路径。 */
    fun e(tag: String, message: String, error: Throwable? = null) {
        if (tag in silenced) return
        sink.log(Level.E, tag, message, error)
    }
}
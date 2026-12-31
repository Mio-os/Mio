package com.mine.mio.core.model.log

// 进程级日志汇点（预期内失败的唯一落点）：纯 Kotlin 零 Android 依赖，缺省 sink = 空实现（JVM 单测零副作用）
// 契约：只记不该发生的失败与静默收容，热路径成功分支禁止调用；Android 侧由 app 壳启动时 install
object MineLog {

    // 日志级别（W = 可恢复的预期内失败；E = 需要人看的异常收容）
    enum class Level { W, E }

    // 汇点。线程安全由实现方负责；实现方不得抛异常
    fun interface Sink {
        fun log(level: Level, tag: String, message: String, error: Throwable?)
    }

    // 静默标签集（silence 的落点）：app 壳拼装期一次写入、之后全进程只读
    private val silenced: MutableSet<String> =
        java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap())

    @Volatile
    private var sink: Sink = Sink { _, _, _, _ -> }

    // 装配汇点（app 壳启动时一次；重复装配以后者为准）
    fun install(sink: Sink) {
        this.sink = sink
    }

    // 整体静默一个标签（取证探针发射闸的收口机制）：按标签不按级别；支持运行时动态开关
    fun silence(tag: String) {
        silenced.add(tag)
    }

    // 解除标签静默（配合设置页运行时调试开关即时生效）
    fun unsilence(tag: String) {
        silenced.remove(tag)
    }

    fun setSilenced(tag: String, silent: Boolean) {
        if (silent) silenced.add(tag) else silenced.remove(tag)
    }

    // 恢复缺省空实现（单测隔离用）
    fun reset() {
        sink = Sink { _, _, _, _ -> }
    }

    // 预期内失败（吞掉异常返 null/false 的那类）
    fun w(tag: String, message: String, error: Throwable? = null) {
        if (tag in silenced) return
        sink.log(Level.W, tag, message, error)
    }

    // 收容了异常但仍继续的路径
    fun e(tag: String, message: String, error: Throwable? = null) {
        if (tag in silenced) return
        sink.log(Level.E, tag, message, error)
    }
}

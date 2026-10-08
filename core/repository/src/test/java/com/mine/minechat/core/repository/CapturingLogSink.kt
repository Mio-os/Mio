package com.mine.minechat.core.repository

import com.mine.minechat.core.model.log.MineLog

/**
 * 单测用日志汇点：把 [MineLog] 收到的每一行收成 `"级别/标签: 消息"` 文本，
 * 供「该记的记了、不该记的没记」这类断言使用。
 *
 * 用法：用例开头 [MineLog.install]，`finally` 里 [MineLog.reset] 还原。
 * [MineLog] 是进程级全局对象（缺省 sink = 空实现），不还原会污染同批次的其它用例。
 */
internal class CapturingLogSink : MineLog.Sink {

    val lines: MutableList<String> = mutableListOf()

    override fun log(level: MineLog.Level, tag: String, message: String, error: Throwable?) {
        lines += "${level.name}/$tag: $message"
    }
}
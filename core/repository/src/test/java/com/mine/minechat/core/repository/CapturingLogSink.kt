package com.mine.minechat.core.repository

import com.mine.minechat.core.model.log.MineLog

// 单测用日志汇点：把 MineLog 收到的每行收成文本，供日志断言使用；
// 用例开头 install、finally 里 reset（MineLog 是进程级全局，不还原会污染其它用例）
internal class CapturingLogSink : MineLog.Sink {

    val lines: MutableList<String> = mutableListOf()

    override fun log(level: MineLog.Level, tag: String, message: String, error: Throwable?) {
        lines += "${level.name}/$tag: $message"
    }
}
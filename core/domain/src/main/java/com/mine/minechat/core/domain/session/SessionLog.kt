package com.mine.minechat.core.domain.session

import com.mine.minechat.core.model.session.SessionEvent
import com.mine.minechat.core.model.session.SessionEventDraft

// 会话事件日志写口：业务侧唯一入口；实现须不抛、非阻塞、允许丢。
interface SessionLogSink {

    // 入队一条事件；实现必须吞掉一切异常。
    fun append(draft: SessionEventDraft)

    // 尽力把已入队事件刷到磁盘（退出/切会话/调试时显式调）。
    fun flush()
}

// 默认空实现：未装配日志的模块/测试零改动、零开销。
object NoopSessionLogSink : SessionLogSink {
    override fun append(draft: SessionEventDraft) = Unit
    override fun flush() = Unit
}

// 会话事件日志读口：供重放/审计/调试读取事件流与 prompt 快照。
interface SessionLogSource {

    // 读整个会话的事件流（按 seq 升序；坏行跳过）。
    fun read(sessionId: String): List<SessionEvent>

    // 读 prompt 快照原文；不存在/损坏返回 null。
    fun promptSnapshot(hash: String): String?
}
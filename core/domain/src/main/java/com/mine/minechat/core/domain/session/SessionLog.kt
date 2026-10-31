package com.mine.minechat.core.domain.session

import com.mine.minechat.core.model.session.SessionEvent
import com.mine.minechat.core.model.session.SessionEventDraft

/**
 * 会话事件日志的**写口**（唯一暴露给业务侧的入口）。
 *
 * 契约三条：
 * 1. **绝不抛**——日志是旁路，不得成为生成的故障源；
 * 2. **非阻塞**——[append] 只入队，写盘在单消费者协程里做（`seq` 由写者分配）；
 * 3. **允许丢**——队满/已关闭时静默丢弃，只记一行 W。
 */
interface SessionLogSink {

    /** 入队一条事件；实现必须吞掉一切异常。 */
    fun append(draft: SessionEventDraft)

    /** 尽力把已入队的事件刷到磁盘（退出/切会话/调试时显式调）。 */
    fun flush()
}

/** 默认空实现：未装配日志的模块/测试零改动、零开销。 */
object NoopSessionLogSink : SessionLogSink {
    override fun append(draft: SessionEventDraft) = Unit
    override fun flush() = Unit
}

/**
 * 会话事件日志的**读口**（重放/审计/调试用；M0 只有测试与工具消费）。
 *
 * 与写口分开的原因：读端要给 M2 的投影用，而写端只应被生成路径持有；
 * 一个接口同时给两边会让"谁能写"的边界糊掉。
 */
interface SessionLogSource {

    /** 读整个会话的事件流（按 seq 升序；坏行跳过）。 */
    fun read(sessionId: String): List<SessionEvent>

    /** 读 prompt 快照原文；不存在/损坏返回 null。 */
    fun promptSnapshot(hash: String): String?
}
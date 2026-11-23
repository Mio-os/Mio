package com.mine.mio.core.domain.session

import com.mine.mio.core.model.session.SessionEvent
import com.mine.mio.core.model.session.SessionEventDraft

// 会话事件日志写口：业务侧唯一入口；实现须不抛、非阻塞、允许丢。
interface SessionLogSink {

    // 入队一条事件；实现必须吞掉一切异常。
    fun append(draft: SessionEventDraft)

    // 尽力把已入队事件刷到磁盘（退出/切会话/调试时显式调）。
    fun flush()

    // 硬连接清理：删除指定会话的全部事件日志文件（含轮转段）。
    fun deleteSession(sessionId: String) {}
}

// 会话事件日志读口：供重放/审计/调试读取事件流与 prompt 快照。
interface SessionLogSource {

    // 读整个会话的事件流（按 seq 升序；坏行跳过）。
    fun read(sessionId: String): List<SessionEvent>

    fun observe(sessionId: String): kotlinx.coroutines.flow.Flow<List<IndexedSessionEvent>>

    fun pageBefore(sessionId: String, before: IndexedSessionEvent?, limit: Int): List<IndexedSessionEvent>
    fun detail(sessionId: String, entry: IndexedSessionEvent): SessionEvent?

    // 读 prompt 快照原文；不存在/损坏返回 null。
    fun promptSnapshot(hash: String): String?
}
/** 摘要用于列表与归并；原始载荷按文件位置读取。 */
data class IndexedSessionEvent(val event: SessionEvent, val segment: Int, val offset: Long, val bytes: Int)

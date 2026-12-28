package com.mine.mio.core.model

import kotlinx.serialization.Serializable

// 派发来源记录在任务账本，子会话统一按父会话归属。
enum class SessionType { MAIN, SUBAGENT }

// 会话（属于某个助手）：核心展示字段 id + title；其余字段接 data 层承载持久化
@Serializable
data class ChatSession(
    val id: String,
    val title: String,
    val assistantId: String = "",
    val modelId: String? = null,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
    val pinned: Boolean = false,
    // 直接父会话 id：主会话通常 null，子会话非 null；种类由 sessionType 显式标记
    val parentSessionId: String? = null,
    // 出生锚：派发本子会话的那条助手消息 id；行随消息存亡（孤儿由 sweepOrphanChildren 扫除）
    val originMessageId: String? = null,
    // 会话配置快照：创建瞬间读助手当时值整包定型并冻结，组装只读本份；null = 新聊天未落库态（懒播种）
    val config: SessionConfig? = null,
    // 会话种类：主会话 = MAIN，子代理 = SUBAGENT；与 depth / parentSessionId 在创建工厂中一次定型
    val sessionType: SessionType = SessionType.MAIN,
    // 距根会话的层数：主会话 = 0，直接子代理 = 1……；是层级数据，不编码进 id
    val depth: Int = 0,
    val dispatchedByAutomation: Boolean = false,
)
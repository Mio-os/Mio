package com.mine.minechat.core.model

/**
 * 会话（属于某个助手）。核心展示字段 [id] + [title]；
 * [assistantId] / [modelId] / 时间戳接 data 层后承载持久化（建会话、切模型、按活跃排序）。
 */
data class ChatSession(
    val id: String,
    val title: String,
    val assistantId: String = "",
    val modelId: String? = null,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
    val pinned: Boolean = false,
    /** 父会话 id（真会话化 2026-10-22）：null = 正常会话；非 null = 子代理会话（不进侧边栏，进子代理面板）。 */
    val parentSessionId: String? = null,
    /**
     * 出生锚（归属修正 2026-10-22，主库 v36）：派发本子会话的那条助手消息 id。
     * 生命周期 = **行随消息存亡**——锚指向的消息被删（删消息/重生成清下游）即孤儿，由
     * `SessionRepository.sweepOrphanChildren` 扫除；进程死留下的无锚/悬锚行由启动扫除兜底。
     * null = 无锚（非生成上下文的直调面，仅测试可达）→ 不参与扫除（永生，同旧语义）。
     */
    val originMessageId: String? = null,
    /**
     * 会话配置快照（v38，#47：助手 = 类、会话 = 实例）：创建瞬间读助手当时值整包定型并冻结，
     * 助手此后改不回溯；组装只读本份（生成零引用链）。null = 新聊天未落库态（懒播种）。
     * `promptMode` 活继承字段同批收编为 `config.promptMode`（旧列退役）。
     */
    val config: SessionConfig? = null,
)
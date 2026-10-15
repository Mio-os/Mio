package com.mine.minechat.core.domain.repository

import com.mine.minechat.core.model.Assistant
import kotlinx.coroutines.flow.Flow

/**
 * 助手仓库（仅定义接口，实现在 data 模块）。
 * 助手是会话的归属根；[Assistant.modelId] 为新建会话时的默认模型。
 */
interface AssistantRepository {
    val assistants: Flow<List<Assistant>>

    /**
     * 同步快照（2026-10-15 夜十四）：[assistants] 热流当前值——chat 层收集器首帧 initial 用
     * （宏指纹的助手名分量冷启不闪空表，见 AssistantRepositoryImpl 实现注记）。
     */
    fun assistantsSnapshot(): List<Assistant>

    /**
     * **此刻库真值直查**（2026-10-15 首启根治）：suspend 单查，绕过 Flow——Flow 值经 Room
     * invalidation 异步重发射，**刚写完就要读**的路径（首启播种后的兜底选首个助手）读 Flow
     * 快照会拿到写前旧值 ⇒ 兜底静默跳过（真机定罪）。[assistantsSnapshot] 是「快」的口
     * （暖进程已发射值），本口是「准」的口（写后立读）；冷启兜底类逻辑一律用本口。
     */
    suspend fun assistantsNow(): List<Assistant>

    suspend fun getById(id: String): Assistant?

    /** 新增或更新（按 id 覆盖） */
    suspend fun upsert(assistant: Assistant)

    /** 删助手级联删其全部会话（Room FK CASCADE） */
    suspend fun delete(id: String)

    /** 复制助手：新 id + 名称加「（副本）」后缀落库；源不存在返回 null。 */
    suspend fun copy(id: String): Assistant?
}
package com.mine.minechat.core.domain.repository

import com.mine.minechat.core.model.Assistant
import kotlinx.coroutines.flow.Flow

// 助手仓库接口（实现在 data 模块）；助手是会话的归属根，[Assistant.modelId] 为新会话默认模型。
interface AssistantRepository {
    val assistants: Flow<List<Assistant>>

    // 热流当前值的同步快照，供冷启首帧 initial 使用。
    fun assistantsSnapshot(): List<Assistant>

    // 库真值直查（写后立读）；冷启兜底类逻辑一律用本口，勿读 Flow 快照。
    suspend fun assistantsNow(): List<Assistant>

    suspend fun getById(id: String): Assistant?

    // 新增或更新（按 id 覆盖）
    suspend fun upsert(assistant: Assistant)

    // 删助手级联删其全部会话（Room FK CASCADE）
    suspend fun delete(id: String)

    // 复制助手：新 id + 名称加「（副本）」后缀落库；源不存在返回 null。
    suspend fun copy(id: String): Assistant?
}
package com.mine.minechat.core.domain.repository

import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.SessionConfig
import kotlinx.coroutines.flow.Flow

// 助手仓库接口（实现在 data 模块）；助手是会话的归属根，[Assistant.modelId] 为新会话默认模型。
// 列表口（assistants/assistantsNow/assistantsSnapshot）一律不含系统代理（SYSTEM_ASSISTANT_ID）。
interface AssistantRepository {
    val assistants: Flow<List<Assistant>>

    // 热流当前值的同步快照，供冷启首帧 initial 使用。
    fun assistantsSnapshot(): List<Assistant>

    // 库真值直查（写后立读）；冷启兜底类逻辑一律用本口，勿读 Flow 快照。
    suspend fun assistantsNow(): List<Assistant>

    suspend fun getById(id: String): Assistant?

    // 新增或更新（按 id 覆盖）
    suspend fun upsert(assistant: Assistant)

    // 删助手级联删其全部会话（Room FK CASCADE）；系统代理不可删
    suspend fun delete(id: String)

    // 复制助手：新 id + 名称加「（副本）」后缀落库；源不存在返回 null。
    suspend fun copy(id: String): Assistant?

    // 助手级配置行（scope=ASSISTANT，缺行走出厂默认）；自动记忆三级继承的中间级读口
    suspend fun assistantConfig(id: String): SessionConfig

    // 助手级配置行读-改-写（不物化进助手列；upsert 不冲掉本写口的键）
    suspend fun updateAssistantConfig(id: String, transform: (SessionConfig) -> SessionConfig)
}
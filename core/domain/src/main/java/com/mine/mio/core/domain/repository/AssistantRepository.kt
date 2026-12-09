package com.mine.mio.core.domain.repository

import com.mine.mio.core.model.Assistant
import kotlinx.coroutines.flow.Flow

// 助手仓库：全局管理角色卡 CRUD 与复制（纯身份与提示词表达载体，不承载运行配置）。
interface AssistantRepository {
    val assistants: Flow<List<Assistant>>

    // 热流当前值的同步快照，供冷启首帧 initial 使用。
    fun assistantsSnapshot(): List<Assistant>

    // 库真值直查（写后立读）；冷启兜底类逻辑一律用本口，勿读 Flow 快照。
    suspend fun assistantsNow(): List<Assistant>

    suspend fun getById(id: String): Assistant?

    // 新增或更新（按 id 覆盖）
    suspend fun upsert(assistant: Assistant)

    // 删助手；系统代理不可删
    suspend fun delete(id: String)

    // 复制助手：新 id + 名称加「（副本）」后缀落库；源不存在返回 null。
    suspend fun copy(id: String): Assistant?
}
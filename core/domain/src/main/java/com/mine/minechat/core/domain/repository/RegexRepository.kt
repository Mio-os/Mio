package com.mine.minechat.core.domain.repository

import com.mine.minechat.core.model.RegexScript
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf

// 正则脚本仓库接口（实现在 core/repository）：单表存全局 / 助手私有 / 预设内置三类正则
interface RegexRepository {
    // 全局正则库（响应式），管理 UI 用
    val globalScripts: Flow<List<RegexScript>>

    // 某助手私有正则（响应式），管理 UI 用
    fun observeByOwner(assistantId: String): Flow<List<RegexScript>>

    // 某预设的内置正则（响应式），预设管理 UI 用
    fun observeByPreset(presetId: String): Flow<List<RegexScript>>

    // 某全局正则组的脚本（响应式），组详情页用
    fun observeByGroup(groupId: String): Flow<List<RegexScript>>

    // 某预设的内置正则（一次性），组装 / 导出 / 复制用
    suspend fun getByPreset(presetId: String): List<RegexScript>

    // 取单个脚本，不存在返回 null
    suspend fun getById(id: String): RegexScript?

    // 按 id 批量取全局正则（保序、缺失跳过），助手引用解析用
    suspend fun getByIds(ids: List<String>): List<RegexScript>

    // 某助手全部私有正则（一次性），组装用
    suspend fun getPrivateForAssistant(assistantId: String): List<RegexScript>

    fun observeByGroups(groupIds: List<String>, assistantId: String?): Flow<List<RegexScript>> =
        if (groupIds.isEmpty()) flowOf(emptyList()) else combine(groupIds.distinct().map(::observeByGroup)) { groups ->
            groups.flatMap { group -> group.filter { it.ownerAssistantId == null || it.ownerAssistantId == assistantId } }
        }

    suspend fun getByGroups(groupIds: List<String>, assistantId: String?): List<RegexScript> =
        observeByGroups(groupIds, assistantId).first()

    // 新增或更新（按 id 覆盖）
    suspend fun upsert(script: RegexScript)

    // 删脚本（FK 级联删助手引用连接行）
    suspend fun delete(id: String)
}

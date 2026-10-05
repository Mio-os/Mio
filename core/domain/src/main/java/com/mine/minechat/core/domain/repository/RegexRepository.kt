package com.mine.minechat.core.domain.repository

import com.mine.minechat.core.model.RegexScript
import kotlinx.coroutines.flow.Flow

/**
 * 正则脚本仓库（仅定义接口，实现在 core/repository）。
 *
 * 单表 `regex_scripts`，三来源用列区分（见 design/功能/ST组装管线/方案.md §3.5）：
 *  - 全局库：owner_assistant_id 为 null 且 preset_id 为 null（助手经连接表引用）；
 *  - 助手私有：owner_assistant_id = assistantId（随助手生灭）；
 *  - 预设内置：preset_id = presetId（随预设生灭）。
 * 正则无明细子表，流即完整对象。
 */
interface RegexRepository {
    /** 全局正则库（无 owner、无 preset；响应式）。管理 UI 用。 */
    val globalScripts: Flow<List<RegexScript>>

    /** 某助手私有正则（响应式）。管理 UI 用。 */
    fun observeByOwner(assistantId: String): Flow<List<RegexScript>>

    /** 某预设的内置正则（响应式）。预设详情「配置」页签计数与预设级管理 UI 用。 */
    fun observeByPreset(presetId: String): Flow<List<RegexScript>>

    /** 某全局正则组的脚本（响应式）。组详情页用（组概念仅全局级，见 [RegexGroupRepository]）。 */
    fun observeByGroup(groupId: String): Flow<List<RegexScript>>

    /** 某预设的内置正则（一次性）。组装 / 导出 / 复制用。 */
    suspend fun getByPreset(presetId: String): List<RegexScript>

    /** 取单个脚本；不存在返回 null。 */
    suspend fun getById(id: String): RegexScript?

    /** 按 id 批量取全局正则：保持入参顺序、缺失 id 跳过。助手引用的全局正则解析用。 */
    suspend fun getByIds(ids: List<String>): List<RegexScript>

    /** 某助手全部私有正则（一次性，owner=assistantId）。组装用。 */
    suspend fun getPrivateForAssistant(assistantId: String): List<RegexScript>

    /** 新增或更新（按 id 覆盖）。 */
    suspend fun upsert(script: RegexScript)

    /** 删脚本（FK 级联删指向它的助手引用连接行）。 */
    suspend fun delete(id: String)
}

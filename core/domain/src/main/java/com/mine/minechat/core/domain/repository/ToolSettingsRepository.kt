package com.mine.minechat.core.domain.repository

import kotlinx.coroutines.flow.Flow

/**
 * 工具级配置仓库（第 14 个仓库接口）：本地工具组自身的持久化设置。
 * 与 [ToolDescriptionRepository]（工具名 → 描述覆盖表）职责互补：那边管「给模型的描述」，
 * 这边管「工具运行要用的配置数据」（首期仅 Hanime 组 Cookie，后续工具组配置在此扩展）。
 */
interface ToolSettingsRepository {
    /** Hanime1 工具组 Cookie（浏览器整串粘贴，含 cf_clearance 等；空串 = 未配置）。 */
    val hanimeCookie: Flow<String>

    /** 写入 Hanime1 Cookie（空串 = 清除）。 */
    suspend fun setHanimeCookie(cookie: String)

    /**
     * 开了「长时任务运行」的 MCP 服务器 id 集合（空集 = 全部走默认超时）。
     * 语义：只放宽 `tools/call` 的单次超时上限（默认 120 秒 → 300 秒），
     * 不放宽 `initialize`/`tools/list`（那两条的职责就是发现半死链路）。
     */
    val mcpLongTaskServerIds: Flow<Set<String>>

    /** 开/关某个 MCP 服务器的「长时任务运行」。 */
    suspend fun setMcpLongTask(serverId: String, enabled: Boolean)
}

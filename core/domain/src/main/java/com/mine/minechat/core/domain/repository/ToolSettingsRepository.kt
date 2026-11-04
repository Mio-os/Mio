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

    /**
     * 本地工具组「入池」集合（#67 准入轴，工具按需暴露）：
     * **null = 缺省全组入池**（用户从未动过开关）；非 null = 只入池这些组（可为空集 = 全关）。
     * 入池 = 可被 `search_tools` 搜到、可被 dispatcher 执行；不入池 = fail-closed 拒绝。
     */
    val pooledLocalGroups: Flow<Set<String>?>

    /** 整包写入入池组集合（UI 单组开关的落盘口；一旦写入即脱离缺省）。 */
    suspend fun setPooledLocalGroups(groups: Set<String>)

    /**
     * 「常驻」工具名集合（#67 常驻轴，工具按需暴露）：
     * **null = 缺省名录**（见 [com.mine.minechat.core.domain.tool.DEFAULT_RESIDENT_TOOL_NAMES]）；
     * 非 null = 常驻这些工具（可为空集 = 纯聊天、请求不带 tools）。
     * 常驻 = 直接进请求体 `tools` 数组；池内非常驻工具靠 `search_tools` 揭示。
     */
    val residentToolNames: Flow<Set<String>?>

    /** 整包写入常驻工具名集合（UI 单工具开关的落盘口；一旦写入即脱离缺省）。 */
    suspend fun setResidentToolNames(names: Set<String>)
}

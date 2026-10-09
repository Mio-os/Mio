package com.mine.minechat.core.model

/**
 * MVU 变量快照（领域模型；落库表 `message_variable`，与一条消息严格 1:1）。
 *
 * [statData] 是 **MVU 语义的原样 JSON 文本**（每个值 = `[值, 更新条件]` 二元组）：**不拆行、不拆列**
 * —— 变量是自由嵌套文档，拆开只会丢保真度和与 MVU 的逐字节可比性。
 * [rawUpdate] 是解析来源（正文里 `<UpdateVariable>` 的原文），**逐楼重演的唯一依据**。
 *
 * ⚠ 时间戳（`updated_at`）属存储侧、不在本模型（见 `Mappers.kt` 顶部约定）。
 * 设计权威 → `design/功能/MVU变量/方案.md` §3.2 / §3.3。
 */
data class MessageVariable(
    val messageId: String,
    /** 原样 JSON；`""` = 被清理掏空（此时只剩锚点身份）。 */
    val statData: String = "",
    val displayData: String? = null,
    val rawUpdate: String? = null,
    val initializedLorebooks: String = "",
    val status: VariableUpdateStatus = VariableUpdateStatus.NoCommands,
    val isSnapshot: Boolean = false,
    val engineVersion: Int = 1,
) {
    /** 能否**用作继承底**：与 SQL 侧 `stat_data <> ''` 同一判据（掏空的锚点行不算数据）。 */
    val hasData: Boolean get() = statData.isNotEmpty()
}
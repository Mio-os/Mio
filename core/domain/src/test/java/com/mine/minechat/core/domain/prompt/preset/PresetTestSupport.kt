package com.mine.minechat.core.domain.prompt.preset

import com.mine.minechat.core.model.PresetEntry
import kotlinx.serialization.json.Json

/**
 * 预设行为测试的共用夹具（非测试类，顶层 internal）：[stJson] 解析内联的 ST 导出 JSON、
 * [pe] 造预设条目。消费方 = [PresetMapperBehaviorTest]、[PresetExpanderBehaviorTest]。
 */

/** 解析用例里以 `trimIndent()` 书写的内联 ST 导出 JSON。 */
internal fun stJson(text: String) = Json.parseToJsonElement(text.trimIndent())

/** 造一条预设条目；缺省 = 挂载 / 启用 / `system` 角色 / 非 marker 槽位。 */
internal fun pe(
    idx: Int, identifier: String, content: String = "", marker: Boolean = false,
    enabled: Boolean = true, role: String = "system",
) = PresetEntry(
    entryIndex = idx, identifier = identifier,
    content = content, marker = marker, enabled = enabled, role = role)
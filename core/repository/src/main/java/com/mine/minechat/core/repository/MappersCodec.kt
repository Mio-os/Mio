package com.mine.minechat.core.repository

import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.ThinkingConfig
import com.mine.minechat.core.model.defaultThinking
import com.mine.minechat.core.model.log.MineLog
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive

/**
 * 库列 JSON 编解码 codec（自 `Mappers.kt` 拆出，：该文件加 `image_model_id` 映射触线
 * 300 硬门，按「超出即拆文件」规矩分家）。
 *
 * 消费方：`Mappers.kt`（助手角色卡列表列 + 思考三协议列）与 `TavernMappers.kt`
 * （世界书/正则注入数组列）——同模块 internal，同包互见无需 import。
 */

/** 字符串列表 → JSON 数组字符串（角色卡/酒馆字段列表存列用；含特殊字符安全，区别于逗号拼接）。 */
internal fun List<String>.toJsonArrayString(): String =
    JsonArray(map { JsonPrimitive(it) }).toString()

/**
 * `mcp_server.args` 列 → List<String>（**宽容读**）：新格式 = JSON 数组（参数含逗号安全）；
 * 旧格式（逗号拼接）/ 解析失败回退逗号切分——老行不迁移，读侧兼容即可（同 [putColumn] 的
 * 「坏值回退、行不丢」口径）。空串 / `[]` → 空表。与 modalities/abilities 不同：那是枚举 name
 * 恒无逗号可以放心切分，这里参数是自由文本（`--filter=a,b` 一刀两断过），故必须 JSON。
 */
internal fun String.parseArgsColumn(): List<String> {
    if (isBlank()) return emptyList()
    runCatching {
        val element = Json.parseToJsonElement(this)
        if (element is JsonArray) {
            return element.mapNotNull { (it as? JsonPrimitive)?.content }
        }
    }
    return split(",").map { it.trim() }.filter { it.isNotEmpty() }
}

/**
 * 某协议的思考配置 → 存列 JSON 字符串。
 * **等于该协议默认就存空串**（跟随默认演进而非冻结旧默认；先例 = `Provider.baseUrl` 的「缺省空串」口径）。
 * ⚠ 基准是**该协议默认**（[ProviderType.defaultThinking]），不是 `ThinkingConfig()`——
 * 后者是 OpenAI 口径，拿它当基准会把 Gemini/Claude 的默认误判成「已自定义」而写库。
 */
internal fun Map<ProviderType, ThinkingConfig>.columnStringFor(type: ProviderType): String {
    val cfg = this[type] ?: return ""
    return if (cfg == type.defaultThinking()) "" else Json.encodeToString(ThinkingConfig.serializer(), cfg)
}

/** 存列 JSON 字符串 → 该协议的思考配置（空串 / 解析失败 = 不落键，读取侧回退该协议默认）。 */
internal fun MutableMap<ProviderType, ThinkingConfig>.putColumn(type: ProviderType, raw: String) {
    if (raw.isBlank()) return
    runCatching { Json.decodeFromString(ThinkingConfig.serializer(), raw) }.getOrNull()?.let { put(type, it) }
}

/** JSON 数组字符串 → 字符串列表（解析失败回退空表，老数据默认 '[]'）。 */
internal fun String.fromJsonArrayString(): List<String> =
    runCatching {
        val array = Json.parseToJsonElement(this) as? JsonArray
            ?: return emptyList()
        array.mapNotNull { el ->
            val p = el as? JsonPrimitive ?: return@mapNotNull null
            if (p.isString) p.content else null
        }
    }.getOrDefault(emptyList())

/**
 * 会话配置快照 → 存列 JSON（v38，#47）。整包一次性编码——快照语义 = 冻结值集合，
 * 不做「等于默认就存空」的稀疏省略（那会让「未设」与「显式设默认」不可分）。
 */
internal fun SessionConfig.toColumnString(): String =
    Json.encodeToString(SessionConfig.serializer(), this)

/**
 * 存列 JSON → 会话配置快照。**坏 JSON = 空快照 + 一行 W 哨兵**（行不丢；空快照由消费方按
 * 「新聊天未落库态」哨兵回退一次，见 `PromptRouteResolver.modeOf`——绝不静默换默认值）。
 */
internal fun String?.configFromColumn(sessionId: String): SessionConfig? {
    if (isNullOrBlank()) return null
    return runCatching { Json.decodeFromString(SessionConfig.serializer(), this) }
        .getOrElse {
            MineLog.w("SessionConfig", "会话 $sessionId 的 config 坏 JSON，按未落库态处理（哨兵回退一次）")
            null
        }
}

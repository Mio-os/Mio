package com.mine.minechat.feature.chat.message.parts

import androidx.a2ui.model.protocol.A2uiComponentPayload
import androidx.a2ui.model.protocol.A2uiCreateSurfaceMessage
import androidx.a2ui.model.protocol.A2uiDeleteSurfaceMessage
import androidx.a2ui.model.protocol.A2uiServerToClientMessage
import androidx.a2ui.model.protocol.A2uiUpdateComponentsMessage
import androidx.a2ui.model.protocol.A2uiUpdateDataModelMessage
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonObject

// A2UI 信封（规范 JSON 串）→ 协议消息对象：渲染前最后一跳。
// androidx.a2ui 的 A2uiJsonMessageParser 需要自供 A2uiJsonReader 实现（alpha02 无默认件），
// 愈合器产物已是规范 JSON——直接 kotlinx 解析映射更薄；解析失败 = 该信封被拒（卡片降级）。
internal object A2uiEnvelopeMapper {

    /** 信封串 → 协议消息；非法/空信封 → null（调用方按拒收处理） */
    fun parse(envelope: String): A2uiServerToClientMessage? {
        val root = runCatching { Json.parseToJsonElement(envelope).jsonObject }.getOrNull() ?: return null
        return when {
            root.containsKey("createSurface") -> createSurface(root["createSurface"] ?: return null)
            root.containsKey("updateComponents") -> updateComponents(root["updateComponents"] ?: return null)
            root.containsKey("updateDataModel") -> updateDataModel(root["updateDataModel"] ?: return null)
            root.containsKey("deleteSurface") -> deleteSurface(root["deleteSurface"] ?: return null)
            else -> null
        }
    }

    private fun createSurface(element: JsonElement): A2uiCreateSurfaceMessage? {
        val o = element as? JsonObject ?: return null
        val surfaceId = o.string("surfaceId") ?: return null
        val catalogId = o.string("catalogId") ?: return null
        val theme = (o["theme"] as? JsonObject)?.let { plainMap(it) } ?: emptyMap()
        val sendDataModel = (o["sendDataModel"] as? JsonPrimitive)?.booleanOrNull ?: false
        return A2uiCreateSurfaceMessage(surfaceId, catalogId, theme, sendDataModel)
    }

    private fun updateComponents(element: JsonElement): A2uiUpdateComponentsMessage? {
        val o = element as? JsonObject ?: return null
        val surfaceId = o.string("surfaceId") ?: return null
        val components = (o["components"] as? JsonArray ?: return null).mapNotNull { c ->
            val co = c as? JsonObject ?: return@mapNotNull null
            val id = co.string("id") ?: return@mapNotNull null
            val rawType = co.string("component") ?: return@mapNotNull null
            // 纵向 List → Column 改写（M2.3 崩溃根治，零限高方案）：官方 List(vertical) 实现是
            // LazyColumn（MaterialA2uiBasicCatalogV1List 源码实证），聊天 LazyColumn 给气泡的是
            // 无限最大高，滚动件撞无限高即 FATAL。Column 与 List 的 children/align 同构——改写后
            // 全量平铺、写多高渲染多高、不崩；direction 属性随改写剥除（Column 不认）；
            // 横向 List 不改（宽度有界天然安全）。
            val isVerticalList = rawType == "List" &&
                (co["direction"] as? JsonPrimitive)?.content != "horizontal"
            val properties = plainMapOfComponent(co, strip = if (isVerticalList) setOf("direction") else emptySet())
                .toMutableMap()
            healChoicePicker(if (isVerticalList) "Column" else rawType, properties)
            A2uiComponentPayload(
                id = id,
                type = if (isVerticalList) "Column" else rawType,
                properties = properties,
            )
        }
        return A2uiUpdateComponentsMessage(surfaceId, components)
    }

    // ChoicePicker 字面形状愈合（M2.4，真机「风格槽错误」定罪后的兜底刀）：官方 schema 实证——
    // options 每项必须是 {label, value}（两键必填）、value 必须是字符串数组；模型常吐纯字符串数组/
    // 单字符串值（照旧版提示词规格），渲染器 safeCast 直接拒 → ErrorFallback 错误占位。
    // 提示词面已改精确形状（根治）；此刀兜字面量（path 绑定不动——解析在渲染端，形状未知不猜）。
    private fun healChoicePicker(type: String, props: MutableMap<String, Any?>) {
        if (type != "ChoicePicker") return
        (props["options"] as? List<*>)?.let { options ->
            props["options"] = options.map { item ->
                if (item is String) linkedMapOf("label" to item, "value" to item) else item
            }
        }
        val value = props["value"]
        if (value is String) props["value"] = listOf(value)
    }

    private fun plainMapOfComponent(co: JsonObject, strip: Set<String> = emptySet()): Map<String, Any?> =
        co.entries.filter { it.key != "id" && it.key != "component" && it.key !in strip }
            .associate { (k, v) -> k to plain(v) }

    private fun updateDataModel(element: JsonElement): A2uiUpdateDataModelMessage? {
        val o = element as? JsonObject ?: return null
        val surfaceId = o.string("surfaceId") ?: return null
        val path = o.string("path") ?: "/"
        return A2uiUpdateDataModelMessage(surfaceId, path, o["value"]?.let { plain(it) })
    }

    private fun deleteSurface(element: JsonElement): A2uiDeleteSurfaceMessage? {
        val o = element as? JsonObject ?: return null
        return A2uiDeleteSurfaceMessage(o.string("surfaceId") ?: return null)
    }

    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content?.takeIf { it.isNotEmpty() }

    private fun plainMap(o: JsonObject): Map<String, Any?> = o.entries.associate { (k, v) -> k to plain(v) }

    /** JsonElement → 协议数据模型原语（Map/List/String/Number/Boolean/null；v0.9 绑定 {"path":...} 原样保留为 Map） */
    private fun plain(element: JsonElement): Any? = when (element) {
        is JsonNull -> null
        is JsonPrimitive -> when {
            element.isString -> element.content
            element.booleanOrNull != null -> element.booleanOrNull
            else -> element.content.toDoubleOrNull() ?: element.content
        }
        is JsonArray -> element.map { plain(it) }
        is JsonObject -> plainMap(element)
    }
}

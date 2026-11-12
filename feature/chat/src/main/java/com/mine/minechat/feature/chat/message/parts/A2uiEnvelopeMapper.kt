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
            val type = co.string("component") ?: return@mapNotNull null
            A2uiComponentPayload(id, type, plainMapOfComponent(co))
        }
        return A2uiUpdateComponentsMessage(surfaceId, components)
    }

    private fun plainMapOfComponent(co: JsonObject): Map<String, Any?> =
        co.entries.filter { it.key != "id" && it.key != "component" }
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

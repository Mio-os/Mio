package com.mine.mio.core.datastore

import com.mine.mio.core.model.EffectSettings
import com.mine.mio.core.model.SidebarMode
import com.mine.mio.core.model.StyleTuningValue
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement

// 声明式微调表（style_tuning_v1）的单条容错编解码纯函数（DataStore 与 EffectMirror 共用，零具体风格 ID 耦合）
internal object StyleTuningCodec {
    private val decodeJson = Json {
        ignoreUnknownKeys = true
        allowSpecialFloatingPointValues = true
        isLenient = true
    }
    private val strictTuningValueJson = Json {
        ignoreUnknownKeys = true
        allowSpecialFloatingPointValues = true
        isLenient = false
    }
    private val strictJson = Json {
        ignoreUnknownKeys = true
    }

    fun isValidValue(value: StyleTuningValue): Boolean =
        value !is StyleTuningValue.FloatVal || value.value.isFinite()

    fun sanitizeTuningByStyleKit(
        source: Map<String, Map<String, StyleTuningValue>>,
    ): Map<String, Map<String, StyleTuningValue>> {
        if (source.isEmpty()) return emptyMap()
        val result = linkedMapOf<String, Map<String, StyleTuningValue>>()
        for ((rawKitId, entries) in source) {
            val kitId = rawKitId.trim()
            if (kitId.isEmpty()) continue
            val clean = linkedMapOf<String, StyleTuningValue>()
            for ((rawKey, value) in entries) {
                val key = rawKey.trim()
                if (key.isEmpty() || !isValidValue(value)) continue
                clean[key] = value
            }
            if (clean.isNotEmpty()) {
                result[kitId] = clean
            }
        }
        return result
    }

    fun encodeTuningByStyleKit(source: Map<String, Map<String, StyleTuningValue>>): String =
        strictJson.encodeToString(sanitizeTuningByStyleKit(source))

    /** 单条目容错解码 `style_tuning_v1` 并过滤 `NaN`/`Infinity` 与字符串伪类型。 */
    fun decodeTuningV1Values(rawTuning: String?): Map<String, Map<String, StyleTuningValue>> {
        if (rawTuning.isNullOrBlank()) return emptyMap()
        val root = runCatching { decodeJson.parseToJsonElement(rawTuning) }
            .getOrNull() as? JsonObject
            ?: return emptyMap()
        val values = linkedMapOf<String, Map<String, StyleTuningValue>>()
        for ((rawKitId, styleElement) in root) {
            val kitId = rawKitId.trim()
            if (kitId.isEmpty()) continue
            val styleObj = styleElement as? JsonObject ?: continue
            val entries = linkedMapOf<String, StyleTuningValue>()
            for ((rawKey, valueElement) in styleObj) {
                val key = rawKey.trim()
                if (key.isEmpty()) continue
                val valueObj = valueElement as? JsonObject ?: continue
                val typeTag = (valueObj["type"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                if (typeTag == "float" || typeTag == "bool") {
                    val primitiveVal = valueObj["value"] as? JsonPrimitive ?: continue
                    if (primitiveVal.isString) continue
                }
                val decoded = runCatching {
                    strictTuningValueJson.decodeFromJsonElement<StyleTuningValue>(valueObj)
                }.getOrNull() ?: continue
                if (!isValidValue(decoded)) continue
                entries[key] = decoded
            }
            if (entries.isNotEmpty()) {
                values[kitId] = entries
            }
        }
        return values
    }
}

// 特效与外观设置的同步镜像：DataStore 为唯一权威源，Android 端供首帧同步快照；带内存相等短路，未变更零写盘。
internal class EffectMirror(private val prefs: SyncMirrorPrefs) {

    private val lock = Any()

    @Volatile
    private var synced: EffectSettings? = null

    fun write(e: EffectSettings) {
        val normalized = e.copy(
            styleKitId = e.styleKitId.trim(),
            tuningByStyleKit = StyleTuningCodec.sanitizeTuningByStyleKit(e.tuningByStyleKit),
        )
        synchronized(lock) {
            val current = synced ?: readFromPrefs().also { synced = it }
            if (current == normalized) return
            prefs.edit(FILE_NAME) {
                putString(KEY_STYLE_KIT_ID, normalized.styleKitId)
                putString(KEY_STYLE_TUNING, StyleTuningCodec.encodeTuningByStyleKit(normalized.tuningByStyleKit))
                putString(KEY_SIDEBAR_MODE, normalized.sidebarMode.name)
            }
            synced = normalized
        }
    }

    fun snapshot(): EffectSettings = synced ?: synchronized(lock) {
        synced ?: readFromPrefs().also { synced = it }
    }

    private fun readFromPrefs(): EffectSettings {
        val rawTuning = prefs.getString(FILE_NAME, KEY_STYLE_TUNING, null)
        return EffectSettings(
            styleKitId = prefs.getString(FILE_NAME, KEY_STYLE_KIT_ID, null)?.trim().orEmpty(),
            sidebarMode = prefs.getString(FILE_NAME, KEY_SIDEBAR_MODE, null)
                ?.let { runCatching { SidebarMode.valueOf(it) }.getOrNull() }
                ?: SidebarMode.Overlay,
            tuningByStyleKit = StyleTuningCodec.decodeTuningV1Values(rawTuning),
        )
    }

    private companion object {
        const val FILE_NAME = UI_STARTUP_MIRROR_FILE
        const val KEY_STYLE_KIT_ID = "style_kit_id"
        const val KEY_STYLE_TUNING = "style_tuning_v1"
        const val KEY_SIDEBAR_MODE = "sidebar_mode"
    }
}

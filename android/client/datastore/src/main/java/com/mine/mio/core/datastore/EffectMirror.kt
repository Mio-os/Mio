package com.mine.mio.core.datastore

import com.mine.mio.core.model.EffectSettings
import com.mine.mio.core.model.SidebarMode
import com.mine.mio.core.model.StyleTuningValue
import com.mine.mio.core.model.SurfacePackRecipe
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.floatOrNull

// 声明式微调表与旧版 surface_by_style_v2 的单条容错编解码与迁移纯函数（DataStore 与 EffectMirror 共用，避免双份实现分叉）
internal object StyleTuningCodec {
    private val decodeJson = Json {
        ignoreUnknownKeys = true
        allowSpecialFloatingPointValues = true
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
            if (kitId.isEmpty() || kitId == EffectSettings.LEGACY_CLASSIC_STYLE_KIT_ID) continue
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

    /**
     * 解析各 UI 风格声明式微调表：
     * - 单条目容错读取新键 `style_tuning_v1` 并过滤 `NaN`/`Infinity` 与非法项；
     * - 若新键缺失或某风格尚未在新键登记且旧 `surface_by_style_v2` 存在，按单条 `JsonObject`
     *   容错迁移同基底浮点参数，跨基底与损坏条目静默跳过且不影响其余风格。
     */
    fun resolveTuningByStyleKit(
        rawTuning: String?,
        rawLegacySurface: String?,
    ): Map<String, Map<String, StyleTuningValue>> {
        val decodedV1 = decodeTuningV1(rawTuning)
        if (rawLegacySurface.isNullOrBlank()) return decodedV1.values
        val legacyRoot = runCatching { decodeJson.parseToJsonElement(rawLegacySurface) }
            .getOrNull() as? JsonObject
            ?: return decodedV1.values

        val merged = linkedMapOf<String, Map<String, StyleTuningValue>>().apply {
            putAll(decodedV1.values)
        }
        for ((rawKitId, entryElement) in legacyRoot) {
            val kitId = rawKitId.trim()
            if (kitId.isEmpty() || kitId == EffectSettings.LEGACY_CLASSIC_STYLE_KIT_ID) continue
            if (kitId in decodedV1.explicitStyleIds) continue
            val entryObj = entryElement as? JsonObject ?: continue
            val migrated = migrateSingleLegacyEntry(kitId, entryObj)
            if (migrated.isNotEmpty()) {
                merged[kitId] = migrated
            }
        }
        return merged
    }

    /** 按单条 `JsonObject` 容错读取旧 `surface_by_style_v2`（过渡期保留，单条损坏不拖垮其余风格）。 */
    fun decodeSurfaceByStyle(raw: String?): Map<String, SurfacePackRecipe> {
        if (raw.isNullOrBlank()) return emptyMap()
        val root = runCatching { decodeJson.parseToJsonElement(raw) }
            .getOrNull() as? JsonObject
            ?: return emptyMap()
        val result = linkedMapOf<String, SurfacePackRecipe>()
        for ((rawKitId, entryElement) in root) {
            val kitId = rawKitId.trim()
            if (kitId.isEmpty() || kitId == EffectSettings.LEGACY_CLASSIC_STYLE_KIT_ID) continue
            val recipe = runCatching { strictJson.decodeFromJsonElement<SurfacePackRecipe>(entryElement) }
                .getOrNull()
                ?: continue
            if (!recipe.opacity.isFinite() ||
                !recipe.blurPx.isFinite() ||
                !recipe.grainOpacity.isFinite() ||
                !recipe.borderOpacity.isFinite()
            ) {
                continue
            }
            result[kitId] = recipe.copy(id = "$kitId-surface", builtIn = false).normalized("$kitId-surface")
        }
        return result
    }

    /** 从旧 `surface_by_style_v2` 安全移除指定风格条目，防止重置微调后冷重启从旧键复活。 */
    fun removeLegacyStyleKey(rawLegacySurface: String?, kitId: String): String? {
        if (rawLegacySurface.isNullOrBlank()) return rawLegacySurface
        val root = runCatching { decodeJson.parseToJsonElement(rawLegacySurface) }
            .getOrNull() as? JsonObject
            ?: return rawLegacySurface
        val filtered = root.filterKeys { key ->
            val trimmed = key.trim()
            trimmed != kitId && trimmed != EffectSettings.LEGACY_CLASSIC_STYLE_KIT_ID
        }
        if (filtered.size == root.size) return rawLegacySurface
        return strictJson.encodeToString(JsonObject(filtered))
    }

    private data class DecodedTuningV1(
        val values: Map<String, Map<String, StyleTuningValue>>,
        val explicitStyleIds: Set<String>,
    )

    private fun decodeTuningV1(rawTuning: String?): DecodedTuningV1 {
        if (rawTuning.isNullOrBlank()) return DecodedTuningV1(emptyMap(), emptySet())
        val root = runCatching { decodeJson.parseToJsonElement(rawTuning) }
            .getOrNull() as? JsonObject
            ?: return DecodedTuningV1(emptyMap(), emptySet())
        val values = linkedMapOf<String, Map<String, StyleTuningValue>>()
        val explicitStyleIds = linkedSetOf<String>()
        for ((rawKitId, styleElement) in root) {
            val kitId = rawKitId.trim()
            if (kitId.isEmpty() || kitId == EffectSettings.LEGACY_CLASSIC_STYLE_KIT_ID) continue
            val styleObj = styleElement as? JsonObject ?: continue
            explicitStyleIds += kitId
            val entries = linkedMapOf<String, StyleTuningValue>()
            for ((rawKey, valueElement) in styleObj) {
                val key = rawKey.trim()
                if (key.isEmpty()) continue
                val decoded = runCatching { decodeJson.decodeFromJsonElement<StyleTuningValue>(valueElement) }
                    .getOrNull()
                    ?: continue
                if (!isValidValue(decoded)) continue
                entries[key] = decoded
            }
            if (entries.isNotEmpty()) {
                values[kitId] = entries
            }
        }
        return DecodedTuningV1(values = values, explicitStyleIds = explicitStyleIds)
    }

    private fun migrateSingleLegacyEntry(
        kitId: String,
        entry: JsonObject,
    ): Map<String, StyleTuningValue> {
        val baseKind = (entry["baseKind"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return emptyMap()
        val result = linkedMapOf<String, StyleTuningValue>()
        when (kitId) {
            EffectSettings.FLOATING_STYLE_KIT_ID -> {
                if (baseKind != "Glass") return emptyMap()
                readFiniteFloat(entry, "opacity")?.let { result["surface_opacity"] = StyleTuningValue.FloatVal(it) }
                readFiniteFloat(entry, "blurPx")?.let { result["surface_blur"] = StyleTuningValue.FloatVal(it) }
                readFiniteFloat(entry, "borderOpacity")?.let { result["border_strength"] = StyleTuningValue.FloatVal(it) }
            }
            EffectSettings.LIQUID_GLASS_STYLE_KIT_ID -> {
                if (baseKind != "LiquidGlass") return emptyMap()
                readFiniteFloat(entry, "opacity")?.let { result["glass_opacity"] = StyleTuningValue.FloatVal(it) }
                readFiniteFloat(entry, "blurPx")?.let { result["glass_blur"] = StyleTuningValue.FloatVal(it) }
                readFiniteFloat(entry, "borderOpacity")?.let { result["rim_strength"] = StyleTuningValue.FloatVal(it) }
            }
            EffectSettings.NEUMORPHISM_STYLE_KIT_ID -> {
                if (baseKind != "Monolith") return emptyMap()
                readFiniteFloat(entry, "borderOpacity")?.let { result["bevel_strength"] = StyleTuningValue.FloatVal(it) }
            }
            else -> return emptyMap()
        }
        return result
    }

    private fun readFiniteFloat(entry: JsonObject, field: String): Float? {
        val primitive = entry[field] as? JsonPrimitive ?: return null
        if (primitive.isString) return null
        val value = primitive.floatOrNull ?: return null
        return value.takeIf { it.isFinite() }
    }
}

// 特效与外观设置的同步镜像：DataStore 为唯一权威源，Android 端供首帧同步快照；带内存相等短路，未变更零写盘。
@Suppress("DEPRECATION")
internal class EffectMirror(private val prefs: SyncMirrorPrefs) {

    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Any()

    @Volatile
    private var synced: EffectSettings? = null

    fun write(e: EffectSettings) {
        val normalized = e.copy(
            styleKitId = EffectSettings.normalizeStyleKitId(e.styleKitId),
            surfaceByStyleKit = e.surfaceByStyleKit.filterKeys { it != EffectSettings.LEGACY_CLASSIC_STYLE_KIT_ID },
            tuningByStyleKit = StyleTuningCodec.sanitizeTuningByStyleKit(e.tuningByStyleKit),
        )
        synchronized(lock) {
            val current = synced ?: readFromPrefs().also { synced = it }
            if (current == normalized) return
            prefs.edit(FILE_NAME) {
                putBoolean(KEY_AVATAR_SURGE, normalized.avatarSurge)
                putBoolean(KEY_MESSAGE_ANIMATION, normalized.messageAnimation)
                putString(KEY_STYLE_KIT_ID, normalized.styleKitId)
                putString(KEY_STYLE_TUNING, StyleTuningCodec.encodeTuningByStyleKit(normalized.tuningByStyleKit))
                putString(KEY_SURFACE_BY_STYLE, json.encodeToString(normalized.surfaceByStyleKit))
                putString(KEY_SIDEBAR_MODE, normalized.sidebarMode.name)
                putBoolean(KEY_SCROLL_BOUNCE, normalized.scrollBounce)
            }
            synced = normalized
        }
    }

    fun snapshot(): EffectSettings = synced ?: synchronized(lock) {
        synced ?: readFromPrefs().also { synced = it }
    }

    private fun readFromPrefs(): EffectSettings {
        val rawTuning = prefs.getString(FILE_NAME, KEY_STYLE_TUNING, null)
        val rawLegacySurface = prefs.getString(FILE_NAME, KEY_SURFACE_BY_STYLE, null)
        return EffectSettings(
            avatarSurge = prefs.getBoolean(FILE_NAME, KEY_AVATAR_SURGE, true),
            messageAnimation = prefs.getBoolean(FILE_NAME, KEY_MESSAGE_ANIMATION, false),
            styleKitId = EffectSettings.normalizeStyleKitId(prefs.getString(FILE_NAME, KEY_STYLE_KIT_ID, null)),
            surfaceByStyleKit = StyleTuningCodec.decodeSurfaceByStyle(rawLegacySurface),
            sidebarMode = prefs.getString(FILE_NAME, KEY_SIDEBAR_MODE, null)
                ?.let { runCatching { SidebarMode.valueOf(it) }.getOrNull() }
                ?: SidebarMode.Overlay,
            scrollBounce = prefs.getBoolean(FILE_NAME, KEY_SCROLL_BOUNCE, false),
            tuningByStyleKit = StyleTuningCodec.resolveTuningByStyleKit(
                rawTuning = rawTuning,
                rawLegacySurface = rawLegacySurface,
            ),
        )
    }

    private companion object {
        const val FILE_NAME = UI_STARTUP_MIRROR_FILE
        const val KEY_AVATAR_SURGE = "avatar_surge"
        const val KEY_MESSAGE_ANIMATION = "message_animation"
        const val KEY_STYLE_KIT_ID = "style_kit_id"
        const val KEY_STYLE_TUNING = "style_tuning_v1"
        const val KEY_SURFACE_BY_STYLE = "surface_by_style_v2"
        const val KEY_SIDEBAR_MODE = "sidebar_mode"
        const val KEY_SCROLL_BOUNCE = "scroll_bounce"
    }
}

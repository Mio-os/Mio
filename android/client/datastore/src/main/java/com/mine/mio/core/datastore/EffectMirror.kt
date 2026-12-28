package com.mine.mio.core.datastore

import com.mine.mio.core.model.EffectSettings
import com.mine.mio.core.model.SidebarMode
import com.mine.mio.core.model.StyleTuningValue
import com.mine.mio.core.model.SurfacePackRecipe
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.longOrNull

// 声明式微调表与旧版 surface_by_style_v2 的单条容错编解码与迁移纯函数（DataStore 与 EffectMirror 共用，避免双份实现分叉）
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

    internal data class ResolvedTuning(
        val values: Map<String, Map<String, StyleTuningValue>>,
        val explicitStyleIds: Set<String>,
    )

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
     * 解析各 UI 风格声明式微调表（同时返回 `style_tuning_v1` 中已显式登记的风格集合，供写盘时清理旧键防止复活）：
     * - 单条目容错读取新键 `style_tuning_v1` 并过滤 `NaN`/`Infinity` 与非法项；
     * - 若新键缺失或某风格尚未在新键登记且旧 `surface_by_style_v2` 存在，按单条 `JsonObject`
     *   容错迁移同基底浮点参数（还原 `encodeDefaults = false` 省略的 `1f` 默认值），跨基底与损坏条目静默跳过且不影响其余风格。
     */
    fun resolveTuningWithExplicit(
        rawTuning: String?,
        rawLegacySurface: String?,
    ): ResolvedTuning {
        val decodedV1 = decodeTuningV1(rawTuning)
        if (rawLegacySurface.isNullOrBlank()) return decodedV1
        val legacyRoot = runCatching { decodeJson.parseToJsonElement(rawLegacySurface) }
            .getOrNull() as? JsonObject
            ?: return decodedV1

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
        return ResolvedTuning(values = merged, explicitStyleIds = decodedV1.explicitStyleIds)
    }

    fun resolveTuningByStyleKit(
        rawTuning: String?,
        rawLegacySurface: String?,
    ): Map<String, Map<String, StyleTuningValue>> =
        resolveTuningWithExplicit(rawTuning, rawLegacySurface).values

    /** 仅解码新键 `style_tuning_v1`（供权威标记已落盘的 `EffectMirror` 直接读取，不再触发旧键二次迁移）。 */
    fun decodeTuningV1Values(rawTuning: String?): Map<String, Map<String, StyleTuningValue>> =
        decodeTuningV1(rawTuning).values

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

    /**
     * 从旧 `surface_by_style_v2` 安全移除指定风格条目（含历史 `mio_classic`），并对保留兄弟条目清洗
     * `1e309` / 未加引号 `NaN` 等不可严格编码的非有限数字，确保以严格 RFC-8259 JSON 回写且绝不崩溃。
     */
    fun removeLegacyStyleKeys(rawLegacySurface: String?, kitIdsToRemove: Set<String>): String? {
        if (rawLegacySurface.isNullOrBlank() || kitIdsToRemove.isEmpty()) return rawLegacySurface
        val root = runCatching { decodeJson.parseToJsonElement(rawLegacySurface) }
            .getOrNull() as? JsonObject
            ?: return rawLegacySurface
        val filtered = linkedMapOf<String, JsonElement>()
        var changed = false
        for ((key, value) in root) {
            val trimmed = key.trim()
            if (trimmed in kitIdsToRemove || trimmed == EffectSettings.LEGACY_CLASSIC_STYLE_KIT_ID) {
                changed = true
                continue
            }
            val sanitized = sanitizeLegacyJsonElement(value)
            if (sanitized != value) changed = true
            filtered[key] = sanitized
        }
        if (!changed) return rawLegacySurface
        return runCatching { strictJson.encodeToString(JsonObject(filtered)) }.getOrElse { "{}" }
    }

    private fun sanitizeLegacyJsonElement(element: JsonElement): JsonElement = when (element) {
        is JsonNull -> element
        is JsonPrimitive -> when {
            element.isString || element.booleanOrNull != null || element.longOrNull != null -> element
            element.doubleOrNull?.isFinite() == true -> element
            // 保留键位并以 JSON null 占位，既确保严格 RFC-8259 可编码，又避免被误判为“键缺失回落 1f 默认”
            else -> JsonNull
        }
        is JsonArray -> JsonArray(element.map(::sanitizeLegacyJsonElement))
        is JsonObject -> JsonObject(element.mapValues { (_, v) -> sanitizeLegacyJsonElement(v) })
    }

    private fun decodeTuningV1(rawTuning: String?): ResolvedTuning {
        if (rawTuning.isNullOrBlank()) return ResolvedTuning(emptyMap(), emptySet())
        val root = runCatching { decodeJson.parseToJsonElement(rawTuning) }
            .getOrNull() as? JsonObject
            ?: return ResolvedTuning(emptyMap(), emptySet())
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
        return ResolvedTuning(values = values, explicitStyleIds = explicitStyleIds)
    }

    private fun migrateSingleLegacyEntry(
        kitId: String,
        entry: JsonObject,
    ): Map<String, StyleTuningValue> {
        val baseKind = (entry["baseKind"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return emptyMap()
        val result = linkedMapOf<String, StyleTuningValue>()
        // 旧版 encodeDefaults = false 落盘时，等于 SurfacePackRecipe Kotlin 默认值的 opacity=1f / borderOpacity=1f 会被省略；
        // 仅当键完全缺失时还原默认值 1f，键存在但损坏/非有限时严格跳过不迁移。
        when (kitId) {
            EffectSettings.FLOATING_STYLE_KIT_ID -> {
                if (baseKind != "Glass") return emptyMap()
                readLegacyFloat(entry, "opacity", defaultWhenMissing = 1f)
                    ?.let { result["surface_opacity"] = StyleTuningValue.FloatVal(it) }
                readLegacyFloat(entry, "blurPx", defaultWhenMissing = null)
                    ?.let { result["surface_blur"] = StyleTuningValue.FloatVal(it) }
                readLegacyFloat(entry, "borderOpacity", defaultWhenMissing = 1f)
                    ?.let { result["border_strength"] = StyleTuningValue.FloatVal(it) }
            }
            EffectSettings.LIQUID_GLASS_STYLE_KIT_ID -> {
                if (baseKind != "LiquidGlass") return emptyMap()
                readLegacyFloat(entry, "opacity", defaultWhenMissing = 1f)
                    ?.let { result["glass_opacity"] = StyleTuningValue.FloatVal(it) }
                readLegacyFloat(entry, "blurPx", defaultWhenMissing = null)
                    ?.let { result["glass_blur"] = StyleTuningValue.FloatVal(it) }
                readLegacyFloat(entry, "borderOpacity", defaultWhenMissing = 1f)
                    ?.let { result["rim_strength"] = StyleTuningValue.FloatVal(it) }
            }
            EffectSettings.NEUMORPHISM_STYLE_KIT_ID -> {
                if (baseKind != "Monolith") return emptyMap()
                readLegacyFloat(entry, "borderOpacity", defaultWhenMissing = 1f)
                    ?.let { result["bevel_strength"] = StyleTuningValue.FloatVal(it) }
            }
            else -> return emptyMap()
        }
        return result
    }

    private fun readLegacyFloat(entry: JsonObject, field: String, defaultWhenMissing: Float?): Float? {
        if (field !in entry) return defaultWhenMissing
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
        val cleanedLegacySurface = linkedMapOf<String, SurfacePackRecipe>()
        for ((rawKey, recipe) in e.surfaceByStyleKit) {
            val key = rawKey.trim()
            if (key.isNotEmpty() && key != EffectSettings.LEGACY_CLASSIC_STYLE_KIT_ID) {
                cleanedLegacySurface[key] = recipe
            }
        }
        val normalized = e.copy(
            styleKitId = EffectSettings.normalizeStyleKitId(e.styleKitId),
            surfaceByStyleKit = cleanedLegacySurface,
            tuningByStyleKit = StyleTuningCodec.sanitizeTuningByStyleKit(e.tuningByStyleKit),
        )
        synchronized(lock) {
            val current = synced ?: readFromPrefs().also { synced = it }
            if (current == normalized && prefs.getBoolean(FILE_NAME, KEY_STYLE_TUNING_AUTHORITATIVE, false)) return
            prefs.edit(FILE_NAME) {
                putBoolean(KEY_AVATAR_SURGE, normalized.avatarSurge)
                putBoolean(KEY_MESSAGE_ANIMATION, normalized.messageAnimation)
                putString(KEY_STYLE_KIT_ID, normalized.styleKitId)
                putString(KEY_STYLE_TUNING, StyleTuningCodec.encodeTuningByStyleKit(normalized.tuningByStyleKit))
                putBoolean(KEY_STYLE_TUNING_AUTHORITATIVE, true)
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
        val tuningAuthoritative = prefs.getBoolean(FILE_NAME, KEY_STYLE_TUNING_AUTHORITATIVE, false)
        val tuningByStyleKit = if (tuningAuthoritative) {
            StyleTuningCodec.decodeTuningV1Values(rawTuning)
        } else {
            StyleTuningCodec.resolveTuningByStyleKit(
                rawTuning = rawTuning,
                rawLegacySurface = rawLegacySurface,
            )
        }
        return EffectSettings(
            avatarSurge = prefs.getBoolean(FILE_NAME, KEY_AVATAR_SURGE, true),
            messageAnimation = prefs.getBoolean(FILE_NAME, KEY_MESSAGE_ANIMATION, false),
            styleKitId = EffectSettings.normalizeStyleKitId(prefs.getString(FILE_NAME, KEY_STYLE_KIT_ID, null)),
            surfaceByStyleKit = StyleTuningCodec.decodeSurfaceByStyle(rawLegacySurface),
            sidebarMode = prefs.getString(FILE_NAME, KEY_SIDEBAR_MODE, null)
                ?.let { runCatching { SidebarMode.valueOf(it) }.getOrNull() }
                ?: SidebarMode.Overlay,
            scrollBounce = prefs.getBoolean(FILE_NAME, KEY_SCROLL_BOUNCE, false),
            tuningByStyleKit = tuningByStyleKit,
        )
    }

    private companion object {
        const val FILE_NAME = UI_STARTUP_MIRROR_FILE
        const val KEY_AVATAR_SURGE = "avatar_surge"
        const val KEY_MESSAGE_ANIMATION = "message_animation"
        const val KEY_STYLE_KIT_ID = "style_kit_id"
        const val KEY_STYLE_TUNING = "style_tuning_v1"
        const val KEY_STYLE_TUNING_AUTHORITATIVE = "style_tuning_v1_authoritative"
        const val KEY_SURFACE_BY_STYLE = "surface_by_style_v2"
        const val KEY_SIDEBAR_MODE = "sidebar_mode"
        const val KEY_SCROLL_BOUNCE = "scroll_bounce"
    }
}

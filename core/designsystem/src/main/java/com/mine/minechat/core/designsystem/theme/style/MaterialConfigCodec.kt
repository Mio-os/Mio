package com.mine.minechat.core.designsystem.theme.style

import androidx.compose.ui.layout.ContentScale
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.float
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put

// 材质配置编解码（P5）：Spec 树 ↔ JSON 字符串，运行时 JsonObject API（零注解零插件）。
// 容错口径（R6）：任何不可解码部件 → 所在 SurfaceSpec 整体丢弃、回退内置包，绝不崩；
// 未知槽位键原样保留（未来槽位透传）；坏 JSON → 空配置。
object MaterialConfigCodec {

    fun encode(config: MaterialConfig): String = buildJsonObject {
        config.global?.let { put("global", specObj(it)) }
        if (config.slotOverrides.isNotEmpty()) {
            put("slots", JsonObject(config.slotOverrides.mapValues { specObj(it.value) }))
        }
    }.toString()

    fun decode(json: String): MaterialConfig = runCatching {
        decodeRoot(Json.parseToJsonElement(json).jsonObject)
    }.getOrDefault(MaterialConfig())

    private fun decodeRoot(root: JsonObject): MaterialConfig {
        val global = root["global"]?.jsonObject?.let(::specFrom)
        val slots = buildMap {
            root["slots"]?.jsonObject?.forEach { (name, element) ->
                specFrom(element.jsonObject)?.let { put(name, it) }
            }
        }
        return MaterialConfig(global, slots)
    }

    // ===== SurfaceSpec =====

    private fun specObj(spec: SurfaceSpec): JsonObject = buildJsonObject {
        put("fill", fillObj(spec.fill))
        if (spec.effects.isNotEmpty()) put("effects", JsonArray(spec.effects.map(::effectObj)))
        spec.stroke?.let { put("stroke", strokeObj(it)) }
        if (spec.elevationDp != 0f) put("elevation", spec.elevationDp)
    }

    private fun specFrom(obj: JsonObject): SurfaceSpec? {
        val fill = obj["fill"]?.jsonObject?.let(::fillFrom) ?: return null
        val effects = obj["effects"]?.jsonArray?.mapNotNull { effectFrom(it.jsonObject) } ?: emptyList()
        val stroke = obj["stroke"]?.jsonObject?.let(::strokeFrom)
        val elevation = obj["elevation"]?.jsonPrimitive?.float ?: 0f
        return SurfaceSpec(fill, effects, stroke, elevation)
    }

    // ===== FillSpec =====

    private fun fillObj(f: FillSpec): JsonObject = buildJsonObject {
        when (f) {
            FillSpec.None -> put("kind", "none")
            is FillSpec.Solid -> {
                put("kind", "solid")
                put("color", colorObj(f.color))
                if (f.alpha != 1f) put("alpha", f.alpha)
            }
            is FillSpec.Gradient -> {
                put("kind", "gradient")
                put("colors", JsonArray(f.colors.map(::colorObj)))
                put("stops", JsonArray(f.stops.map { JsonPrimitive(it) }))
                put("angle", f.angleDeg)
            }
            is FillSpec.Image -> {
                put("kind", "image")
                put("source", sourceObj(f.source))
                put("fit", contentScaleName(f.fit))
                if (f.overlayAlpha != 0f) put("overlayAlpha", f.overlayAlpha)
            }
        }
    }

    private fun fillFrom(obj: JsonObject): FillSpec? = when (obj["kind"]?.jsonPrimitive?.contentOrNull) {
        "none" -> FillSpec.None
        "solid" -> {
            val color = obj["color"]?.jsonObject?.let(::colorFrom) ?: return null
            FillSpec.Solid(color, obj["alpha"]?.jsonPrimitive?.float ?: 1f)
        }
        "gradient" -> {
            val colors = obj["colors"]?.jsonArray?.mapNotNull { it.jsonObject.let(::colorFrom) } ?: return null
            if (colors.size < 2) return null
            val stops = obj["stops"]?.jsonArray?.mapNotNull { runCatching { it.jsonPrimitive.float }.getOrNull() } ?: return null
            if (stops.size != colors.size) return null
            FillSpec.Gradient(colors, stops, obj["angle"]?.jsonPrimitive?.float ?: 0f)
        }
        "image" -> {
            val source = obj["source"]?.jsonObject?.let(::sourceFrom) ?: return null
            FillSpec.Image(source, contentScaleFor(obj["fit"]?.jsonPrimitive?.contentOrNull), obj["overlayAlpha"]?.jsonPrimitive?.float ?: 0f)
        }
        else -> null
    }

    // ===== ImageSource =====

    private fun sourceObj(s: ImageSource): JsonObject = buildJsonObject {
        when (s) {
            is ImageSource.Uri -> {
                put("kind", "uri")
                put("value", s.value)
            }
            is ImageSource.Resource -> {
                put("kind", "resource")
                put("resId", s.resId)
            }
        }
    }

    private fun sourceFrom(obj: JsonObject): ImageSource? = when (obj["kind"]?.jsonPrimitive?.contentOrNull) {
        "uri" -> obj["value"]?.jsonPrimitive?.contentOrNull?.let { ImageSource.Uri(it) }
        "resource" -> obj["resId"]?.jsonPrimitive?.int?.let { ImageSource.Resource(it) }
        else -> null
    }

    // ===== EffectSpec =====

    private fun effectObj(e: EffectSpec): JsonObject = buildJsonObject {
        when (e) {
            is EffectSpec.Glass -> {
                put("kind", "glass")
                put("blur", e.blurDp)
                put("tint", colorObj(e.tint))
            }
            is EffectSpec.Grain -> {
                put("kind", "grain")
                put("alpha", e.alpha)
                put("resId", e.texture.resId)
            }
        }
    }

    private fun effectFrom(obj: JsonObject): EffectSpec? = when (obj["kind"]?.jsonPrimitive?.contentOrNull) {
        "glass" -> {
            val tint = obj["tint"]?.jsonObject?.let(::colorFrom) ?: return null
            EffectSpec.Glass(obj["blur"]?.jsonPrimitive?.float ?: return null, tint)
        }
        "grain" -> {
            val resId = obj["resId"]?.jsonPrimitive?.int ?: return null
            EffectSpec.Grain(obj["alpha"]?.jsonPrimitive?.float ?: return null, GrainTexture(resId))
        }
        else -> null
    }

    // ===== StrokeSpec =====

    private fun strokeObj(s: StrokeSpec): JsonObject = buildJsonObject {
        put("width", s.widthDp)
        put("color", colorObj(s.color))
    }

    private fun strokeFrom(obj: JsonObject): StrokeSpec? {
        val color = obj["color"]?.jsonObject?.let(::colorFrom) ?: return null
        return StrokeSpec(obj["width"]?.jsonPrimitive?.float ?: return null, color)
    }

    // ===== ColorSpec =====

    private fun colorObj(c: ColorSpec): JsonObject = buildJsonObject {
        when (c) {
            is ColorSpec.Scheme -> {
                put("kind", "scheme")
                put("slot", c.slot.name)
            }
            is ColorSpec.Extend -> {
                put("kind", "extend")
                put("slot", c.slot.name)
            }
            ColorSpec.GlassBorder -> put("kind", "glassBorder")
            is ColorSpec.Blend -> {
                put("kind", "blend")
                put("base", colorObj(c.base))
                put("overlay", colorObj(c.overlay))
                put("fraction", c.fraction)
            }
            is ColorSpec.Absolute -> {
                put("kind", "absolute")
                put("argb", c.argb)
            }
        }
    }

    private fun colorFrom(obj: JsonObject): ColorSpec? = when (obj["kind"]?.jsonPrimitive?.contentOrNull) {
        "scheme" -> obj["slot"]?.jsonPrimitive?.contentOrNull
            ?.let { name -> SchemeColorSlot.entries.firstOrNull { it.name == name } }
            ?.let { ColorSpec.Scheme(it) }
        "extend" -> obj["slot"]?.jsonPrimitive?.contentOrNull
            ?.let { name -> ExtendColorSlot.entries.firstOrNull { it.name == name } }
            ?.let { ColorSpec.Extend(it) }
        "glassBorder" -> ColorSpec.GlassBorder
        "blend" -> {
            val base = obj["base"]?.jsonObject?.let(::colorFrom) ?: return null
            val overlay = obj["overlay"]?.jsonObject?.let(::colorFrom) ?: return null
            val fraction = obj["fraction"]?.jsonPrimitive?.float ?: return null
            ColorSpec.Blend(base, overlay, fraction)
        }
        "absolute" -> obj["argb"]?.jsonPrimitive?.long?.let { ColorSpec.Absolute(it) }
        else -> null
    }

    // ===== ContentScale 名表（闭集映射，未知回 Crop） =====

    private fun contentScaleName(cs: ContentScale): String = when (cs) {
        ContentScale.Crop -> "Crop"
        ContentScale.Fit -> "Fit"
        ContentScale.FillWidth -> "FillWidth"
        ContentScale.FillHeight -> "FillHeight"
        ContentScale.FillBounds -> "FillBounds"
        ContentScale.None -> "None"
        ContentScale.Inside -> "Inside"
        else -> "Crop"
    }

    private fun contentScaleFor(name: String?): ContentScale = when (name) {
        "Fit" -> ContentScale.Fit
        "FillWidth" -> ContentScale.FillWidth
        "FillHeight" -> ContentScale.FillHeight
        "FillBounds" -> ContentScale.FillBounds
        "None" -> ContentScale.None
        "Inside" -> ContentScale.Inside
        else -> ContentScale.Crop
    }
}

package com.mine.mio.core.comfyeditor

import com.mine.mio.core.comfy.ComfyNodes
import com.mine.mio.core.comfy.text
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull

internal enum class ComfyNodeCategory(val label: String) {
    ALL("全部"),
    LOADERS("加载器"),
    CONDITIONING("提示词"),
    SAMPLING("采样"),
    LATENT("潜空间"),
    MEDIA("图像/视频"),
    INSTANCE("实例节点"),
}

internal data class ComfyCatalogItem(
    val type: String,
    val title: String,
    val category: ComfyNodeCategory,
    val inputTypes: List<String>,
    val outputTypes: List<String>,
)

internal object ComfyCatalogMeta {
    val nodeTitles: Map<String, String> = mapOf(
        "CheckpointLoaderSimple" to "加载检查点",
        "UNETLoader" to "UNet加载器",
        "CLIPLoader" to "加载CLIP",
        "VAELoader" to "加载VAE",
        "CLIPVisionLoader" to "加载视觉编码器",
        "CLIPTextEncode" to "CLIP文本编码",
        "CLIPVisionEncode" to "视觉编码",
        "EmptyLatentImage" to "空Latent图像",
        "EmptyHunyuanLatentVideo" to "空视频Latent",
        "KSampler" to "K采样器",
        "ModelSamplingSD3" to "采样偏移",
        "VAEDecode" to "VAE解码",
        "VAEEncode" to "VAE编码",
        "LoadImage" to "加载图像",
        "SaveImage" to "保存图像",
        "PreviewImage" to "预览图像",
        "WanImageToVideo" to "首帧图生视频",
        "CreateVideo" to "合成视频",
        "SaveVideo" to "保存视频",
    )

    private val nodeCategories: Map<String, ComfyNodeCategory> = mapOf(
        "CheckpointLoaderSimple" to ComfyNodeCategory.LOADERS,
        "UNETLoader" to ComfyNodeCategory.LOADERS,
        "CLIPLoader" to ComfyNodeCategory.LOADERS,
        "VAELoader" to ComfyNodeCategory.LOADERS,
        "CLIPVisionLoader" to ComfyNodeCategory.LOADERS,
        "CLIPTextEncode" to ComfyNodeCategory.CONDITIONING,
        "CLIPVisionEncode" to ComfyNodeCategory.CONDITIONING,
        "KSampler" to ComfyNodeCategory.SAMPLING,
        "ModelSamplingSD3" to ComfyNodeCategory.SAMPLING,
        "EmptyLatentImage" to ComfyNodeCategory.LATENT,
        "EmptyHunyuanLatentVideo" to ComfyNodeCategory.LATENT,
        "VAEDecode" to ComfyNodeCategory.LATENT,
        "VAEEncode" to ComfyNodeCategory.LATENT,
        "LoadImage" to ComfyNodeCategory.MEDIA,
        "SaveImage" to ComfyNodeCategory.MEDIA,
        "PreviewImage" to ComfyNodeCategory.MEDIA,
        "WanImageToVideo" to ComfyNodeCategory.MEDIA,
        "CreateVideo" to ComfyNodeCategory.MEDIA,
        "SaveVideo" to ComfyNodeCategory.MEDIA,
    )

    private val portLabels: Map<String, String> = mapOf(
        "model" to "模型",
        "MODEL" to "模型",
        "clip" to "clip",
        "CLIP" to "CLIP",
        "vae" to "vae",
        "VAE" to "VAE",
        "positive" to "正面条件",
        "negative" to "负面条件",
        "CONDITIONING" to "条件",
        "latent_image" to "Latent图像",
        "samples" to "Latent",
        "latent" to "Latent",
        "LATENT" to "Latent",
        "images" to "图像",
        "image" to "图像",
        "pixels" to "图像",
        "IMAGE" to "图像",
        "MASK" to "遮罩",
        "video" to "视频",
        "VIDEO" to "视频",
        "audio" to "音频",
        "start_image" to "首帧图",
        "clip_vision" to "视觉模型",
        "clip_vision_output" to "视觉特征",
    )

    private val fieldLabels: Map<String, String> = mapOf(
        "seed" to "种子",
        "steps" to "步数",
        "cfg" to "CFG",
        "sampler_name" to "采样器",
        "scheduler" to "调度器",
        "denoise" to "降噪",
        "width" to "宽度",
        "height" to "高度",
        "batch_size" to "批量大小",
        "length" to "帧数",
        "text" to "提示词",
        "ckpt_name" to "模型",
        "unet_name" to "模型",
        "clip_name" to "模型",
        "vae_name" to "VAE",
        "weight_dtype" to "数据类型",
        "type" to "类型",
        "device" to "设备",
        "shift" to "偏移",
        "filename_prefix" to "文件前缀",
        "image" to "图片",
        "crop" to "裁剪",
        "fps" to "帧率",
        "format" to "格式",
        "format.codec" to "编码器",
    )

    fun nodeTitle(type: String, definition: JsonObject? = null): String =
        nodeTitles[type] ?: definition?.text("display_name")?.takeIf(String::isNotBlank) ?: type

    fun portDisplayName(name: String): String = portLabels[name] ?: name

    fun fieldDisplayName(name: String): String = fieldLabels[name] ?: name

    fun isMultilineField(name: String, value: JsonPrimitive, metadata: JsonArray?): Boolean {
        if (!value.isString) return false
        val opts = metadata?.getOrNull(1) as? JsonObject
        if (opts?.get("multiline")?.let { (it as? JsonPrimitive)?.booleanOrNull } == true) return true
        return name == "text" || name == "prompt" || '\n' in value.content || value.content.length > 48
    }

    fun fieldMetadata(definition: JsonObject?, name: String): JsonArray? {
        val inputs = definition?.get("input") as? JsonObject ?: return null
        val raw = (inputs["required"] as? JsonObject)?.get(name)
            ?: (inputs["optional"] as? JsonObject)?.get(name)
        return raw as? JsonArray
    }

    fun fieldChoices(metadata: JsonArray?): List<String> =
        ((metadata?.firstOrNull() as? JsonArray)
            ?: ((metadata?.getOrNull(1) as? JsonObject)?.get("options") as? JsonArray))
            .orEmpty()
            .filterIsInstance<JsonPrimitive>()
            .map { it.content }

    fun numericStep(name: String, isInt: Boolean, metadata: JsonArray?): Double {
        val opts = metadata?.getOrNull(1) as? JsonObject
        val defined = (opts?.get("step") as? JsonPrimitive)?.doubleOrNull
        if (defined != null && defined > 0.0) return defined
        return when {
            name == "width" || name == "height" -> 64.0
            name == "cfg" -> 0.5
            name == "denoise" -> 0.05
            name == "shift" -> 0.5
            isInt -> 1.0
            else -> 0.1
        }
    }

    fun defaultsFor(type: String, definitions: JsonObject): JsonObject {
        ComfyNodes.catalog[type]?.let { return it.defaults }
        val def = definitions[type] as? JsonObject ?: return JsonObject(emptyMap())
        val required = (def["input"] as? JsonObject)?.get("required") as? JsonObject ?: return JsonObject(emptyMap())
        return buildJsonObject {
            for ((name, raw) in required) {
                val parts = raw as? JsonArray ?: continue
                val first = parts.firstOrNull()
                val opts = parts.getOrNull(1) as? JsonObject
                if (opts?.text("forceInput") == "true") continue
                val defaultVal = opts?.get("default")
                when {
                    defaultVal is JsonPrimitive -> put(name, defaultVal)
                    first is JsonArray -> (first.firstOrNull() as? JsonPrimitive)?.let { put(name, it) }
                    first is JsonPrimitive -> defaultPrimitive(first.content)?.let { put(name, it) }
                }
            }
        }
    }

    private fun defaultPrimitive(kind: String): JsonPrimitive? = when (kind) {
        "INT" -> JsonPrimitive(0)
        "FLOAT" -> JsonPrimitive(0.0)
        "BOOLEAN" -> JsonPrimitive(false)
        "STRING" -> JsonPrimitive("")
        else -> null
    }

    fun catalogItems(definitions: JsonObject): List<ComfyCatalogItem> {
        val result = mutableListOf<ComfyCatalogItem>()
        for ((type, spec) in ComfyNodes.catalog) {
            result += ComfyCatalogItem(
                type = type,
                title = nodeTitle(type, definitions[type] as? JsonObject),
                category = nodeCategories[type] ?: ComfyNodeCategory.MEDIA,
                inputTypes = spec.sockets.values.toList(),
                outputTypes = spec.outputs,
            )
        }
        for ((type, raw) in definitions) {
            if (type in ComfyNodes.catalog) continue
            val def = raw as? JsonObject ?: continue
            val inputs = extractSocketTypes(def)
            val outputs = (def["output"] as? JsonArray).orEmpty()
                .filterIsInstance<JsonPrimitive>().map { it.content }
            result += ComfyCatalogItem(
                type = type,
                title = nodeTitle(type, def),
                category = ComfyNodeCategory.INSTANCE,
                inputTypes = inputs,
                outputTypes = outputs,
            )
        }
        return result
    }

    private fun extractSocketTypes(def: JsonObject): List<String> {
        val groups = def["input"] as? JsonObject ?: return emptyList()
        val types = mutableListOf<String>()
        for (group in listOf("required", "optional")) {
            for ((name, raw) in (groups[group] as? JsonObject).orEmpty()) {
                val parts = raw as? JsonArray ?: continue
                val kind = (parts.firstOrNull() as? JsonPrimitive)?.content ?: continue
                val force = (parts.getOrNull(1) as? JsonObject)?.text("forceInput") == "true"
                if (force || (kind !in widgetKinds && '.' !in name)) types += kind
            }
        }
        return types
    }

    fun formatValue(value: JsonPrimitive): String = when {
        value.isString -> value.content
        value.booleanOrNull != null -> if (value.booleanOrNull == true) "开启" else "关闭"
        value.longOrNull != null -> value.content
        else -> value.doubleOrNull?.let { d ->
            if (d == d.toLong().toDouble()) "${d.toLong()}.0" else value.content
        } ?: value.content
    }

    private val widgetKinds = setOf("INT", "FLOAT", "STRING", "BOOLEAN", "COMBO", "DYNAMICCOMBO", "DYNAMIC_COMBO")
}

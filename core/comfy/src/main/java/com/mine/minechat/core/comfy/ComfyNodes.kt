package com.mine.minechat.core.comfy

import kotlinx.serialization.json.*

data class NodeSpec(val id: String, val sockets: Map<String, String>, val outputs: List<String>,
    val defaults: JsonObject, val widgetOrder: List<String> = defaults.keys.toList())

private fun spec(id: String, ports: String, out: String, defaults: String = "{}", order: String = ""): NodeSpec {
    val fields = Json.parseToJsonElement(defaults).jsonObject
    return NodeSpec(id, ports.split(' ').filter(String::isNotBlank).associate {
        it.substringBefore(':') to it.substringAfter(':')
    }, out.split(' ').filter(String::isNotBlank), fields, order.takeIf(String::isNotBlank)?.split(' ') ?: fields.keys.toList())
}

object ComfyNodes {
    val catalog = listOf(
        spec("CheckpointLoaderSimple", "", "MODEL CLIP VAE", """{"ckpt_name":""}"""),
        spec("CLIPTextEncode", "clip:CLIP", "CONDITIONING", """{"text":""}"""),
        spec("EmptyLatentImage", "", "LATENT", """{"width":512,"height":512,"batch_size":1}"""),
        spec("KSampler", "model:MODEL positive:CONDITIONING negative:CONDITIONING latent_image:LATENT", "LATENT",
            """{"seed":1,"steps":20,"cfg":7,"sampler_name":"euler","scheduler":"normal","denoise":1.0}""",
            "seed - steps cfg sampler_name scheduler denoise"),
        spec("VAEDecode", "samples:LATENT vae:VAE", "IMAGE"),
        spec("SaveImage", "images:IMAGE", "", """{"filename_prefix":"MineChat"}"""),
        spec("LoadImage", "", "IMAGE MASK", """{"image":""}""", "image -"),
        spec("VAEEncode", "pixels:IMAGE vae:VAE", "LATENT"),
        spec("UNETLoader", "", "MODEL", """{"unet_name":"","weight_dtype":"default"}"""),
        spec("CLIPLoader", "", "CLIP", """{"clip_name":"","type":"wan","device":"default"}"""),
        spec("VAELoader", "", "VAE", """{"vae_name":""}"""),
        spec("ModelSamplingSD3", "model:MODEL", "MODEL", """{"shift":8.0}"""),
        spec("EmptyHunyuanLatentVideo", "", "LATENT", """{"width":512,"height":512,"length":33,"batch_size":1}"""),
        spec("CLIPVisionLoader", "", "CLIP_VISION", """{"clip_name":""}"""),
        spec("CLIPVisionEncode", "clip_vision:CLIP_VISION image:IMAGE", "CLIP_VISION_OUTPUT", """{"crop":"center"}"""),
        spec("WanImageToVideo", "positive:CONDITIONING negative:CONDITIONING vae:VAE clip_vision_output:CLIP_VISION_OUTPUT start_image:IMAGE",
            "CONDITIONING CONDITIONING LATENT", """{"width":832,"height":480,"length":33,"batch_size":1}"""),
        spec("CreateVideo", "images:IMAGE audio:AUDIO", "VIDEO", """{"fps":16}""", "fps bit_depth color_space chroma_subsampling codec"),
        spec("SaveVideo", "video:VIDEO", "VIDEO", """{"filename_prefix":"video/MineChat","format":"mp4","format.codec":"h264"}""",
            "filename_prefix format format.codec format.codec.encoding format.codec.encoding.crf")
    ).associateBy { it.id }
}

fun JsonObject.text(key: String): String? = (get(key) as? JsonPrimitive)?.contentOrNull
fun JsonObject.with(key: String, value: JsonElement): JsonObject = JsonObject(this + (key to value))
fun connection(id: String, slot: Int) = buildJsonArray { add(id); add(slot) }

package com.mine.minechat.feature.imagegen

import com.mine.minechat.core.model.generation.AdvancedImageProtocol
import com.mine.minechat.core.model.generation.AdvancedImageProtocol.*

internal enum class ImageProfileTemplate(
    val protocol: AdvancedImageProtocol,
    val title: String,
    val addressExample: String,
    val requestPath: String,
    val hint: String,
    val initialName: String = title,
) {
    OPENAI(OPENAI_IMAGES, "OpenAI Images", "https://api.openai.com/v1",
        "/v1/images/generations", "使用 Images 文生图接口，不是聊天接口", "OpenAI"),
    GOOGLE(GEMINI, "Google Gemini", "https://generativelanguage.googleapis.com/v1beta",
        "/v1beta/models/{model}:generateContent", "使用支持图片输出的 Gemini 原生模型"),
    ARK(ARK_SEEDREAM, "火山方舟 · Seedream", "https://ark.cn-beijing.volces.com/api/v3",
        "/api/v3/images/generations", "填写已开通的 Seedream 模型或推理接入点 ID"),
    QWEN(DASHSCOPE_QWEN_IMAGE, "阿里云百炼 · 千问图像", "https://{WorkspaceId}.cn-beijing.maas.aliyuncs.com/api/v1",
        "/api/v1/services/aigc/multimodal-generation/generation", "使用千问图像 2.0 系列原生同步接口，地址以账户所在地域为准"),
    COMFY(COMFYUI,"ComfyUI","","/prompt","工作流");

    companion object { fun forProtocol(protocol: AdvancedImageProtocol) = entries.single { it.protocol == protocol } }
}

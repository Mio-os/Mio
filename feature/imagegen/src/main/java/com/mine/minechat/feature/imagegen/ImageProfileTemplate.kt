package com.mine.minechat.feature.imagegen

import com.mine.minechat.core.model.generation.AdvancedImageProtocol
import com.mine.minechat.core.model.generation.AdvancedImageProtocol.*
import com.mine.minechat.core.model.generation.defaultPath

internal enum class ImageProfileTemplate(
    val protocol: AdvancedImageProtocol,
    val title: String,
    val iconName: String,
    val addressExample: String,
    val requestPath: String,
    val hint: String,
    val initialName: String = title,
) {
    OPENAI(OPENAI_IMAGES, "OpenAI Images", "openai", "https://api.openai.com/v1",
        OPENAI_IMAGES.defaultPath, "使用 Images 文生图接口，不是聊天接口", "OpenAI"),
    GOOGLE(GEMINI, "Google Gemini", "gemini", "https://generativelanguage.googleapis.com/v1beta",
        GEMINI.defaultPath, "使用支持图片输出的 Gemini 原生模型", "Gemini"),
    ARK(ARK_SEEDREAM, "火山方舟", "doubao", "https://ark.cn-beijing.volces.com/api/v3",
        ARK_SEEDREAM.defaultPath, "填写已开通的 Seedream 模型或推理接入点 ID"),
    QWEN(DASHSCOPE_QWEN_IMAGE, "阿里云", "alibabacloud", "https://dashscope.aliyuncs.com/api/v1",
        DASHSCOPE_QWEN_IMAGE.defaultPath, "支持阿里云百炼与千问 AI 接口地址"),
    COMFY(COMFYUI, "ComfyUI", "comfyui", "", COMFYUI.defaultPath, "工作流");

    companion object { fun forProtocol(protocol: AdvancedImageProtocol) = entries.single { it.protocol == protocol } }
}

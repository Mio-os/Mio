package com.mine.minechat.feature.videogen

import com.mine.minechat.core.model.generation.VideoProtocol
import com.mine.minechat.core.model.generation.VideoProtocol.*
import com.mine.minechat.core.model.generation.defaultPath

internal enum class VideoProfileTemplate(
    val protocol: VideoProtocol,
    val title: String,
    val iconName: String,
    val addressExample: String,
    val requestPath: String,
    val hint: String,
    val initialName: String = title,
) {
    ARK(SEEDANCE, "火山方舟", "doubao", "https://ark.cn-beijing.volces.com/api/v3",
        SEEDANCE.defaultPath, "填写已开通的 Seedance 模型或接入点 ID"),
    ALIYUN(HAPPYHORSE, "阿里云", "alibabacloud", "https://dashscope.aliyuncs.com/api/v1",
        HAPPYHORSE.defaultPath, "填写已开通的 HappyHorse 文生视频模型标识", "阿里云"),
    COMFY(COMFYUI, "ComfyUI", "comfyui", "", COMFYUI.defaultPath, "工作流", "ComfyUI");

    companion object { fun forProtocol(protocol: VideoProtocol) = entries.single { it.protocol == protocol } }
}

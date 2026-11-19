package com.mine.minechat.feature.videogen

import com.mine.minechat.core.model.generation.VideoProtocol
import com.mine.minechat.core.model.generation.VideoProtocol.*

internal enum class VideoProfileTemplate(
    val protocol: VideoProtocol,
    val title: String,
    val addressExample: String,
    val requestPath: String,
    val hint: String,
) {
    ARK(SEEDANCE, "火山方舟 · Seedance", "https://ark.cn-beijing.volces.com/api/v3",
        "/api/v3/contents/generations/tasks", "填写已开通的 Seedance 模型或接入点 ID");

    companion object { fun forProtocol(protocol: VideoProtocol) = entries.single { it.protocol == protocol } }
}

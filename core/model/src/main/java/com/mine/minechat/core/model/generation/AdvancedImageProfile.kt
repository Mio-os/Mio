package com.mine.minechat.core.model.generation

import kotlinx.serialization.Serializable

@Serializable
data class AdvancedImageProfile(
    val id: String,
    val name: String,
    val providerId: String,
    val wireId: String,
    val aspectRatio: String = "1:1",
    val protocol: AdvancedImageProtocol = AdvancedImageProtocol.GEMINI,
) {
    init {
        require(id.isNotBlank() && name.isNotBlank() && providerId.isNotBlank()) { "名称和连接不能为空" }
        require(modelName.matches(wireId)) { "请填写不带路径的模型标识" }
        require(aspectRatio in ratios) { "不支持此宽高比" }
    }

    companion object {
        private val modelName = Regex("[a-zA-Z0-9][a-zA-Z0-9._-]*")
        val ratios = listOf("1:1", "2:3", "3:2", "3:4", "4:3", "4:5", "5:4", "9:16", "16:9", "21:9")
    }
}

@Serializable
enum class AdvancedImageProtocol { GEMINI }

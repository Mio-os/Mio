package com.mine.minechat.core.model.generation

import kotlinx.serialization.Serializable
import java.net.URI

@Serializable
data class AdvancedImageProfile(
    val id: String,
    val name: String,
    val baseUrl: String = "",
    val wireId: String,
    val aspectRatio: String = "1:1",
    val protocol: AdvancedImageProtocol = AdvancedImageProtocol.GEMINI,
) {
    init {
        require(id.isNotBlank() && name.isNotBlank()) { "配置名称不能为空" }
        require(baseUrl.isEmpty() || validBaseUrl(baseUrl)) { "API 地址须为 HTTP(S) 基础地址，不含账号、查询或片段" }
        require(modelName.matches(wireId)) { "请填写不带路径的模型标识" }
        require(aspectRatio in ratios) { "不支持此宽高比" }
    }

    companion object {
        private val modelName = Regex("[a-zA-Z0-9][a-zA-Z0-9._-]*")
        private fun validBaseUrl(value: String) = runCatching { URI(value) }.getOrNull()?.run {
            scheme in listOf("https", "http") && !host.isNullOrEmpty() && rawUserInfo == null &&
                rawQuery == null && rawFragment == null && (port == -1 || port in 1..65535)
        } == true
        val ratios = listOf("1:1", "2:3", "3:2", "3:4", "4:3", "4:5", "5:4", "9:16", "16:9", "21:9")
    }
}

@Serializable
enum class AdvancedImageProtocol { GEMINI }

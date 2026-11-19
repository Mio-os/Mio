package com.mine.minechat.core.model.generation

import kotlinx.serialization.Serializable
import java.net.URI

@Serializable
data class VideoProfile(
    val id: String,
    val name: String,
    val baseUrl: String = "https://ark.cn-beijing.volces.com/api/v3",
    val wireId: String,
    val aspectRatio: String = "16:9",
    val protocol: VideoProtocol = VideoProtocol.SEEDANCE,
    val duration: Int? = null,
    val resolution: String? = null,
) {
    init {
        require(id.isNotBlank() && name.isNotBlank()) { "配置名称不能为空" }
        require(validBaseUrl(baseUrl)) { "API 地址须为 HTTP(S) 基础地址，不含账号、查询或片段" }
        require(modelName.matches(wireId)) { "请填写不带路径的模型标识" }
        require(duration == null || duration in durations) { "此配置不支持所选时长" }
        require(resolution == null || resolution in resolutions) { "此配置不支持所选分辨率" }
        require(aspectRatio in ratios) { "此视频协议不支持宽高比 $aspectRatio" }
    }

    companion object {
        private val modelName = Regex("[a-zA-Z0-9][a-zA-Z0-9._-]*")
        private fun validBaseUrl(value: String) = runCatching { URI(value) }.getOrNull()?.run {
            (scheme == "https" || (scheme == "http" && host in listOf("localhost", "127.0.0.1"))) && !host.isNullOrEmpty() && rawUserInfo == null &&
                !path.trimEnd('/').endsWith("/contents/generations/tasks") && rawQuery == null && rawFragment == null && (port == -1 || port in 1..65535)
        } == true
        val durations = listOf(5, 10)
        val resolutions = listOf("480p", "720p")
        val ratios = listOf("16:9", "9:16", "1:1")
    }
}

@Serializable
enum class VideoProtocol { SEEDANCE }

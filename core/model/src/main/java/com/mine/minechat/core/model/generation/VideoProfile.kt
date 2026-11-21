package com.mine.minechat.core.model.generation

import com.mine.minechat.core.comfy.ComfyWorkflow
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
    val workflow: ComfyWorkflow? = null,
    val path: String = "",
) {
    init {
        require(id.isNotBlank() && name.isNotBlank()) { "配置名称不能为空" }
        require(baseUrl.isEmpty() || validBaseUrl(baseUrl, protocol)) { "API 地址须为 HTTP(S) 基础地址，不含账号、查询或片段" }
        require(path.isEmpty() || AdvancedImageProfile.validRequestPath(path)) { "请求路径不含空白、查询或片段" }
        require(wireId.isEmpty() || modelName.matches(wireId)) { "请填写不带路径的模型标识" }
        require(duration == null || duration in protocol.durations) { "此配置不支持所选时长" }
        require(resolution == null || resolution in protocol.resolutions) { "此配置不支持所选分辨率" }
        require(aspectRatio in protocol.ratios) { "此视频协议不支持宽高比 $aspectRatio" }
    }

    companion object {
        private val modelName = Regex("[a-zA-Z0-9][a-zA-Z0-9._-]*")
        private fun validBaseUrl(value: String, protocol: VideoProtocol) = runCatching { URI(value) }.getOrNull()?.run {
            (scheme == "https" || (scheme == "http" && (protocol == VideoProtocol.COMFYUI || host in listOf("localhost", "127.0.0.1")))) && !host.isNullOrEmpty() && rawUserInfo == null &&
                !path.trimEnd('/').endsWith("/contents/generations/tasks") && !path.trimEnd('/').endsWith("/video-synthesis") && rawQuery == null && rawFragment == null && (port == -1 || port in 1..65535)
        } == true
    }
}

@Serializable
enum class VideoProtocol(val durations: List<Int>, val resolutions: List<String>, val ratios: List<String>) {
    COMFYUI(emptyList(), emptyList(), listOf("16:9")),
    SEEDANCE(listOf(5, 10), listOf("480p", "720p"), listOf("16:9", "9:16", "1:1")),
    HAPPYHORSE((3..15).toList(), listOf("480P", "720P", "1080P"),
        listOf("16:9", "9:16", "1:1", "4:3", "3:4", "4:5", "5:4", "9:21", "21:9")),
}

val VideoProtocol.defaultPath: String
    get() = when (this) {
        VideoProtocol.SEEDANCE -> "/contents/generations/tasks"
        VideoProtocol.HAPPYHORSE -> "/services/aigc/video-generation/video-synthesis"
        VideoProtocol.COMFYUI -> "/prompt"
    }

fun VideoProfile.effectivePath(): String {
    val route = path.ifBlank { protocol.defaultPath }.trimStart('/')
    return if (route.isEmpty()) "" else "/$route"
}

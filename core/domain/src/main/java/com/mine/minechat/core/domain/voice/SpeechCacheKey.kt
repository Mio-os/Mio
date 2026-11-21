package com.mine.minechat.core.domain.voice

// 朗读缓存键的纯函数计算：原文/提供商/模型/音色/风格指令/格式/分段上限全部进键，API Key 与时间戳不进。
internal object SpeechCacheKey {

    // 缓存布局或合成语义有变时 bump，让旧缓存整体失效
    private const val VERSION = "v1"

    // 计算缓存键：SHA-256 前 16 hex（定长、可作文件名、低碰撞）
    fun of(
        text: String,
        providerId: String,
        model: String,
        voice: String,
        format: String,
        maxCharsPerSegment: Int,
        instruction: String = "",
        endpoint: String = "",
    ): String {
        val material = listOf(
            VERSION,
            text,
            providerId,
            model,
            voice,
            instruction,
            format,
            maxCharsPerSegment.toString(),
            endpoint,
        ).joinToString(separator = "\u0000")
        return sha256Hex(material).take(16)
    }

    private fun sha256Hex(input: String): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        val bytes = digest.digest(input.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }
}

package com.mine.minechat.core.domain.voice

/**
 * 朗读缓存键的纯函数计算。
 *
 * ## 为什么要缓存
 *
 * 同一段回复被反复朗读（用户点第二次、或同一句话在列表里滚动重听）时，重新合成
 * 既花钱又慢。TTS 按字符计费，重复合成是**纯浪费**。
 *
 * ## 为什么要一个「纯函数算键」的独立件
 *
 * 缓存键的失效条件是本项目最容易静默出错的地方：少放一个因子，用户换了音色仍听到旧声音；
 * 多放一个因子（比如时间戳），缓存永远不命中，等于没缓存。把它做成纯函数才能穷举测。
 *
 * ## 键的组成（**全部**必须进键）
 *
 * | 因子 | 变了会怎样 |
 * |---|---|
 * | 原文 | 必须——否则改一个字还放旧音频 |
 * | 提供商 id | 换服务商音色完全不同 |
 * | 模型 | 换模型音色不同 |
 * | 音色 | 不解释 |
 * | 格式 | mp3 与 wav 是不同字节，混用会播放失败 |
 * | 分段上限 | 影响切分位置，同文本切法不同产物不同 |
 *
 * **不放的因子**：API Key（换 key 不影响音频内容；放进去会让「续费换 key」后全部缓存失效）、
 * 时间戳（放了就永远不命中）、baseUrl（同一提供商换地址通常仍是同一个服务）。
 * 最后这条是可接受的风险：若用户把同一个 providerId 指向了完全不同的服务，缓存会张冠李戴——
 * 但那种情况本就该新建一个提供商，而不是改地址。
 */
internal object SpeechCacheKey {

    /** 版本号：缓存布局或合成语义有变时 bump，让旧缓存整体失效。 */
    private const val VERSION = "v1"

    /**
     * 计算缓存键（定长十六进制串，可直接当文件名）。
     *
     * 用 SHA-256 前 16 hex 而不是把原文塞进文件名：原文可能很长或含非法文件名字符，
     * 且长度会超文件系统上限；16 hex（64 bit）对本机量级足够低碰撞。
     */
    fun of(
        text: String,
        providerId: String,
        model: String,
        voice: String,
        format: String,
        maxCharsPerSegment: Int,
    ): String {
        val material = listOf(VERSION, text, providerId, model, voice, format, maxCharsPerSegment.toString())
            .joinToString(separator = "\u0000")
        return sha256Hex(material).take(16)
    }

    private fun sha256Hex(input: String): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        val bytes = digest.digest(input.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }
}

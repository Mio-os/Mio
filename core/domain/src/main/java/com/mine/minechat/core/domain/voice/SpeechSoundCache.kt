package com.mine.minechat.core.domain.voice

import java.io.File

/**
 * 朗读音频缓存（接口，实现在 core:repository —— 那里才有文件目录权限）。
 *
 * ## 为什么是个接口而不是直接在 SpeechService 里写文件
 *
 * `core:domain` 是纯 JVM 模块（零 Android 依赖），拿不到 `filesDir`/`cacheDir`。
 * 缓存必须落文件（音频动辄几十 KB 到几 MB，进内存会在长会话里把堆吃掉），
 * 所以「存取」下沉到有文件权限的层，domain 只持接口。
 *
 * ## 为什么是 cacheDir 而不是 filesDir
 *
 * 按 docs-rules 存储五档判据：这是**派生数据**（可由原文 + 配置重新合成）。
 * 派生数据的义务是「任何消费方都必须先有缓存未命中的完整现算路径」——本服务的
 * [SpeechService] 确实在 miss 时无条件重新合成，故符合。
 * 落 cacheDir 的最大好处是**系统随时可清**，等于免费获得失效兜底，不需要自己写清理策略。
 *
 * ## 缓存未命中是常态，不是异常
 *
 * [read] 返回 null 必须是**正常路径**（文件不存在 / 被系统清掉 / 内容损坏都算 miss），
 * 严禁抛异常——抛了就会让「首次朗读」直接失败，而那是最高频路径。
 */
interface SpeechSoundCache {

    /** 读缓存；不存在或损坏返回 null（**不抛**）。 */
    suspend fun read(key: String): ByteArray?

    /** 写缓存；失败静默（缓存写不进去不该让朗读失败）。 */
    suspend fun write(key: String, audio: ByteArray)

    /**
     * 取已落盘的缓存文件（播放层直接喂 `MediaPlayer`，音频不进内存）。
     * 不存在 / 空文件返回 null——调用方刚 [write] 过才有值，语义同 [read]。
     */
    suspend fun fileFor(key: String): File?
}

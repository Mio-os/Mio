package com.mine.minechat.core.audio

import kotlinx.coroutines.CoroutineScope

/**
 * 录音能力的**接口**（便于编排层单测替换成假实现）。
 *
 * ## 为什么抽接口
 *
 * [VoiceInputController][com.mine.minechat.feature.chat.voice.VoiceInputController] 的
 * 状态机（按下开始 / 松手停止 / 太短丢弃 / 取消）才是要测的东西，而它依赖
 * 「开始录、停止返回字节」这两个动作。若直接依赖 [AudioRecorder]（构造 `AudioRecord`
 * 必须真机），整个状态机在 JVM 上无法测。
 *
 * ## 语义约定（实现必须遵守）
 *
 * - [start] 幂等：已在录时再调不产生第二条流；
 * - [stop] 返回 **WAV 字节**；没录到东西时返回 `null`（而不是空数组）——
 *   调用方据此区分「太短」与「有音频」；
 * - [cancel] 丢弃当前录音，不返回数据；
 * - [start]/[stop] 抛出的异常文案必须**面向用户可读**（不是 `AudioRecord` 错误码）。
 */
interface AudioSource {

    /** 是否正在录。 */
    val isRecording: Boolean

    /** 开始录音；[scope] 用于跑采集循环。 */
    suspend fun start(scope: CoroutineScope)

    /** 停止并返回 WAV 字节；没录到内容返回 null。 */
    suspend fun stop(): ByteArray?

    /** 取消并丢弃。 */
    suspend fun cancel()
}
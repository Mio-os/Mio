package com.mine.minechat.core.audio

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow

// 录音能力接口，供编排层单测替换假实现；约定：start 幂等、stop 返回 WAV（空则 null）、cancel 丢弃、异常文案面向用户可读
interface AudioSource {

    // 是否正在录
    val isRecording: Boolean

    // 实时响度（0..1 归一化），~20Hz 发布，供 UI 波形显示；非录音期恒为 0
    val amplitude: StateFlow<Float>

    // 开始录音；scope 用于跑采集循环
    suspend fun start(scope: CoroutineScope)

    // 停止并返回 WAV 字节；没录到内容返回 null
    suspend fun stop(): ByteArray?

    // 取消并丢弃
    suspend fun cancel()
}

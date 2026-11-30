package com.mine.mio.core.domain.session

import com.mine.mio.core.model.RunMode
import com.mine.mio.core.model.SessionConfig

// 会话配置快照的写入尺子（「已建会话」分支专用，顶层 internal 纯函数、JVM 可测）。
// 基座只能是会话快照；助手那份配置只允许在快照缺失时整包回退，绝不参与同值判据、绝不当写回基座。

// 压缩双值直切：两值与本快照相同 = 原实例返回；否则一次 copy 同写（分两次写会露中间态）。
internal fun SessionConfig.withCompressParams(ratio: Int, keepPercent: Int): SessionConfig =
    if (ratio == compressRatio && keepPercent == compressKeepPercent) this
    else copy(compressRatio = ratio, compressKeepPercent = keepPercent)

// 压缩方式直切（true = 预压缩，false = 触顶压缩）；兼容旧 0 触发档自动归一默认触发档。
internal fun SessionConfig.withCompressPrecompact(precompact: Boolean): SessionConfig {
    val trigger = com.mine.mio.core.model.effectiveCompressTriggerPercent(compressTriggerPercent)
    return if (precompact == compressPrecompact && trigger == compressTriggerPercent) this
    else copy(compressPrecompact = precompact, compressTriggerPercent = trigger)
}

internal fun SessionConfig.withCompressTrigger(percent: Int): SessionConfig =
    if (percent == compressTriggerPercent) this else copy(compressTriggerPercent = percent)

internal fun SessionConfig.withCompressKeep(percent: Int): SessionConfig =
    if (percent == compressKeepPercent) this else copy(compressKeepPercent = percent)

internal fun SessionConfig.withCompressRatio(ratio: Int): SessionConfig =
    if (ratio == compressRatio) this else copy(compressRatio = ratio)

// 压缩模型直切：同值 = 原实例返回；空串 = 解绑（运行期 TaskModelResolver 回落聊天模型）。
internal fun SessionConfig.withCompressModel(modelId: String): SessionConfig =
    if (modelId == compressModelId) this else copy(compressModelId = modelId)

// 执行模式直切：同值 = 原实例返回；RunMode 只由显式切换写入，永不从 flowId 推导（绑了流程图 ≠ 切流程模式）。
internal fun SessionConfig.withRunMode(mode: RunMode): SessionConfig =
    if (mode == runMode) this else copy(runMode = mode)

// 流程图软引用直切：同值 = 原实例返回；空串 = 解绑。死引用不在此清（读侧过滤 + 界面标红）。
internal fun SessionConfig.withFlowId(flowId: String): SessionConfig =
    if (flowId == this.flowId) this else copy(flowId = flowId)

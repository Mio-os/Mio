package com.mine.minechat.feature.chat

import com.mine.minechat.core.model.RunMode
import com.mine.minechat.core.model.SessionConfig

/*
 * 会话配置快照的**写入尺子**（#47 分流写「已建会话」分支专用，顶层 internal 纯函数、JVM 可测）。
 *
 * 一条铁律：**基座只能是会话快照**；助手那份配置只允许出现在「快照缺失（新聊天未落库 /
 * config 坏 JSON 哨兵）时的整包回退」里，绝不参与同值判据、也绝不当写回基座。
 * 思考已下沉为模型资源属性，不在本文件（也不在任何会话写入尺子里）。
 */

/**
 * 压缩双值直切：两值都与**本快照**相同 = 原实例返回；否则一次 `copy` 同写
 * （分两次写会露中间态：只改了一项的行被别的读方看到）。
 */
internal fun SessionConfig.withCompressParams(ratio: Int, keepPercent: Int): SessionConfig =
    if (ratio == compressRatio && keepPercent == compressKeepPercent) this
    else copy(compressRatio = ratio, compressKeepPercent = keepPercent)

/**
 * 压缩模型直切：同值 = 原实例返回；
 * 空串 = 解绑（运行期 [TaskModelResolver.compressModelId] 回落聊天模型）。
 */
internal fun SessionConfig.withCompressModel(modelId: String): SessionConfig =
    if (modelId == compressModelId) this else copy(compressModelId = modelId)

/**
 * 采样双值直切：两值与**本快照**相同 = 原实例返回；
 * `null` 是**显式值**（关闭 = 该键不进请求体），不是「未配置」，故判据是 `==` 而非「非空才比」。
 */
internal fun SessionConfig.withSampling(temperature: Float?, topP: Float?): SessionConfig =
    if (temperature == this.temperature && topP == this.topP) this
    else copy(temperature = temperature, topP = topP)

/**
 * 执行模式直切（#65 M0 / D5 铁律）：同值 = 原实例返回。
 * [RunMode] 只由显式切换写入，**永不从 flowId 推导**（绑了流程图 ≠ 切流程模式）。
 */
internal fun SessionConfig.withRunMode(mode: RunMode): SessionConfig =
    if (mode == runMode) this else copy(runMode = mode)

/**
 * 流程图软引用直切（#65 M0）：同值 = 原实例返回；空串 = 解绑。
 * 死引用不在此清（读侧过滤 + 界面标红，对齐 workenvId 先例——删除动作只影响被指向方）。
 */
internal fun SessionConfig.withFlowId(flowId: String): SessionConfig =
    if (flowId == this.flowId) this else copy(flowId = flowId)

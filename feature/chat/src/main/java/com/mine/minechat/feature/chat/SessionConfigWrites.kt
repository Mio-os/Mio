package com.mine.minechat.feature.chat

import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.ThinkingConfig
import com.mine.minechat.core.model.defaultThinking
import com.mine.minechat.core.model.forType

/*
 * 会话配置快照的**写入尺子**（#47 分流写「已建会话」分支专用，顶层 internal 纯函数、JVM 可测）。
 *
 * 一条铁律：**基座只能是会话快照**。档位表、选中位、clamp 上限一律取快照那份；助手那份配置
 * 只允许出现在「快照缺失（新聊天未落库 / config 坏 JSON 哨兵）时的整包回退」里，
 * **绝不参与同值判据、也绝不当写回基座**。
 *
 * 2026-10-26 事故（用户实报）：`ChatMessageOps` 的两处直切把「同值早退判据」和「copy 基座」双双取成
 * 助手 cfg（B3「分流写」只换了外层调用，内层数据面没跟着换源）⇒ **助手当前停在哪一档，哪一档在会话里
 * 就永远点不动**（默认助手停「中」⇒ 面板只剩 关闭/低/高），且第一次切档会把助手的 template/levels
 * 反向烧回会话快照（破「创建瞬间冻结、助手后改不回溯」）。把口径收进本文件的两个函数后，
 * 调用方拿不到助手那份配置，结构性杜绝再错。
 */

/**
 * 思考档位直切：索引按**本快照**的档位表 clamp；与快照选中位相同 = 原实例返回
 * （`SessionRepository.updateConfig` 见同值即跳过落库，滑条高频同值回调不产生无效写）。
 */
internal fun SessionConfig.withThinkingLevel(type: ProviderType, index: Int): SessionConfig {
    val cfg = thinking.forType(type)
    val next = index.coerceIn(0, cfg.levels.lastIndex)
    return if (next == cfg.selectedIndex) this
    else copy(thinking = thinking + (type to cfg.copy(selectedIndex = next)))
}

/**
 * 思考**整包**直写（模板 / 档位表 / 选中位任一处编辑，配置弹窗「思考」详情页用）：
 * 与本快照那一份逐字段相同 = 原实例返回；写回基座恒为**快照那一份**的 Map（缺键 = 该协议未配置）。
 *
 * ⚠ 与 [withThinkingLevel] 同一把尺子：判据与基座都只认传入的这一份，助手那份一次都不许参与。
 * 整包写入是**详情页编辑**的正当形态——详情页把「模板 + 档位表 + 选中位」作为一体交回，
 * 拆成三路写会露中间态（模板已换、档位表未换的瞬间被请求侧读到）。
 */
internal fun SessionConfig.withThinkingConfig(type: ProviderType, next: ThinkingConfig): SessionConfig {
    val cur = thinking.forType(type)
    return if (cur == next) this else copy(thinking = thinking + (type to next))
}

/**
 * 压缩双值直切：两值都与**本快照**相同 = 原实例返回；否则一次 `copy` 同写
 * （分两次写会露中间态：只改了一项的行被别的读方看到）。
 */
internal fun SessionConfig.withCompressParams(targetTokens: Int, keepPercent: Int): SessionConfig =
    if (targetTokens == compressTargetTokens && keepPercent == compressKeepPercent) this
    else copy(compressTargetTokens = targetTokens, compressKeepPercent = keepPercent)

/**
 * 压缩模型直切（2026-10-27 配置弹窗「模型」分区接入会话级）：同值 = 原实例返回；
 * 空串 = 解绑（运行期 [TaskModelResolver.compressModelId] 回落聊天模型）。
 */
internal fun SessionConfig.withCompressModel(modelId: String): SessionConfig =
    if (modelId == compressModelId) this else copy(compressModelId = modelId)

/**
 * 采样双值直切（温度 / Top-p，2026-10-26 进会话私有配置层）：两值与**本快照**相同 = 原实例返回；
 * `null` 是**显式值**（关闭 = 该键不进请求体），不是「未配置」，故判据是 `==` 而非「非空才比」。
 */
internal fun SessionConfig.withSampling(temperature: Float?, topP: Float?): SessionConfig =
    if (temperature == this.temperature && topP == this.topP) this
    else copy(temperature = temperature, topP = topP)

/**
 * 同上（思考），但作用于「助手出厂值」那份 Map：**只给新聊天态用**
 * ——那时会话行还没落库，出厂值就是当前生效配置（分流写的助手分支）。
 * 一旦会话行存在，一律走 [withThinkingLevel] 的快照基座，不得回落本函数。
 */
internal fun Map<ProviderType, ThinkingConfig>.withThinkingLevel(
    type: ProviderType,
    index: Int,
): Map<ProviderType, ThinkingConfig> {
    val cfg = forType(type)
    val next = index.coerceIn(0, cfg.levels.lastIndex)
    return if (next == cfg.selectedIndex) this else this + (type to cfg.copy(selectedIndex = next))
}

/**
 * 同上（思考整包），作用于「助手出厂值」那份 Map：**只给新聊天态用**。
 *
 * 与助手页同一口径：**等于该协议默认 ⇒ 摘键**（不把默认烧进库，将来修默认时存量助手自动跟随）；
 * 当前生效值就是 [next] ⇒ 原实例返回（零落库）。
 */
internal fun Map<ProviderType, ThinkingConfig>.withThinkingConfig(
    type: ProviderType,
    next: ThinkingConfig,
): Map<ProviderType, ThinkingConfig> {
    if (forType(type) == next) return this
    val map = toMutableMap()
    if (next == type.defaultThinking()) map.remove(type) else map[type] = next
    return map
}

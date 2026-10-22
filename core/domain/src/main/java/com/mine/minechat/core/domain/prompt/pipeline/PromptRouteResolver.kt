package com.mine.minechat.core.domain.prompt.pipeline

import com.mine.minechat.core.model.PromptMode
import com.mine.minechat.core.model.TavernPreset

/**
 * 提示词模式路由的**唯一解析入口**（铁律 → design/claude/st-boundary.md §1 第 5 条；
 * 方案 → design/功能/提示词模式路由/方案.md §3.2）。
 *
 * ★ 与 `TaskModelResolver` 同款铁律：**路线与载荷的判定只准经本对象**，
 * 禁止任何调用点直读 `presetId` 判路线（两处各写一份必然漂移，症状 = 开关能点但发出去是空的）。
 *
 * 两个职责，都是纯逻辑（查库 IO 经 [lookup] / [builtin] 注入，可测）：
 *  1. [effectiveMode] —— 生效模式 = 会话覆盖 → 助手 → SIMPLE（助手列 NOT NULL DEFAULT 已兜，
 *     会话 null = 未覆盖；[PromptMode.DEFAULT] = 永久默认 = 保险丝）。
 *  2. [resolvePayload] —— PRESET 载荷三层下沉：会话绑定 → 助手绑定 → 内置默认预设
 *     （[builtin]）。**悬空引用 = 该层视为未绑定并继续下沉**（不报错、不静默改模式）；
 *     内置也缺失（工程事故：播种失败/行损坏）⇒ 返回 null = **空注入**（与 SIMPLE 同构的产出，
 *     调用方负责可见告警，绝不静默成默认值）。SIMPLE 模式不消费绑定，调用方不进本函数。
 */
object PromptRouteResolver {

    /** 生效模式：会话覆盖 → 助手（列默认已兜 SIMPLE）。 */
    fun effectiveMode(sessionMode: PromptMode?, assistantMode: PromptMode): PromptMode =
        sessionMode ?: assistantMode

    /** 载荷来源层（UI 显示「继承自谁」的依据）。 */
    enum class PayloadSource { SESSION, ASSISTANT, BUILTIN }

    /** PRESET 模式下解析出的生效预设 + 来源层。 */
    data class Payload(val preset: TavernPreset, val source: PayloadSource)

    /**
     * PRESET 载荷解析（suspend：查库经 [lookup]，内置预设经 [builtin]——两者由调用方注入，
     * 本对象零仓库依赖）。逐层：
     *  1. [sessionPresetId] 非空且 [lookup] 命中 → SESSION；
     *  2. 否则下沉：[assistantPresetId] 非空且命中 → ASSISTANT；
     *  3. 否则 [builtin] → BUILTIN；再缺失（工程事故）→ null = 空注入。
     */
    suspend fun resolvePayload(
        sessionPresetId: String?,
        assistantPresetId: String,
        lookup: suspend (String) -> TavernPreset?,
        builtin: suspend () -> TavernPreset?,
    ): Payload? {
        sessionPresetId?.takeIf { it.isNotBlank() }?.let { id ->
            lookup(id)?.let { return Payload(it, PayloadSource.SESSION) }
        }
        assistantPresetId.takeIf { it.isNotBlank() }?.let { id ->
            lookup(id)?.let { return Payload(it, PayloadSource.ASSISTANT) }
        }
        return builtin()?.let { Payload(it, PayloadSource.BUILTIN) }
    }
}

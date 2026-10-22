package com.mine.minechat.core.domain.prompt.pipeline

import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.PromptMode
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.TavernPreset

/**
 * 提示词模式路由的**唯一解析入口**（铁律 → design/claude/st-boundary.md §1 第 5 条；
 * 方案 → design/功能/提示词模式路由/方案.md §3.2 + design/功能/会话配置快照化/方案.md D2/D8）。
 *
 * ★ 与 `TaskModelResolver` 同款铁律：**生效配置与载荷的判定只准经本对象**，禁止任何调用点
 * 直读 `presetId` 判路线（两处各写一份必然漂移，症状 = 开关能点但发出去是空的）。
 *
 * #47 快照制下的两个职责（查库 IO 经 lambda 注入，可测）：
 *  1. [effectiveConfig] —— **生效配置**：会话快照在场 = 原样返回（生成零引用链）；null = 新聊天
 *     未落库态 / config 坏 JSON（工程哨兵）⇒ 读助手**当前值** [SessionConfig.of] 定型回退一次。
 *     这不是活继承后门——正常路径（建行即定型，见 `ChatSessionManager.ensureSession` /
 *     `SubagentRunStore.openChild`）下 config 恒非空，回退只兜不可达态。
 *  2. [resolvePreset] —— PRESET 载荷解析（快照制坍缩为两层）：快照绑定可解析 → CONFIG；
 *     未绑/悬空 → 内置默认预设（[BUILTIN_PRESET_ID]）；内置也缺失（工程事故）⇒ null = **空注入**
 *     （与 SIMPLE 同构产出，调用方负责可见告警，绝不静默成默认值）。
 */
object PromptRouteResolver {

    /** 生效配置：会话快照优先；null = 新聊天/坏 JSON 哨兵 ⇒ 助手当前值定型回退一次。 */
    fun effectiveConfig(config: SessionConfig?, assistant: Assistant): SessionConfig =
        config ?: SessionConfig.of(assistant)

    /** 载荷来源层（UI 显示「用的哪份」的依据）。快照制下只有两层：快照值 / 内置兜底。 */
    enum class PayloadSource { CONFIG, BUILTIN }

    /** PRESET 模式下解析出的生效预设 + 来源层。 */
    data class Payload(val preset: TavernPreset, val source: PayloadSource)

    /**
     * PRESET 载荷解析（suspend：查库经 [lookup]，内置预设经 [builtin]——由调用方注入，本对象零仓库
     * 依赖）。[configPresetId] = 生效配置（[effectiveConfig] 产物）的绑定：可解析 → CONFIG；
     * 空/悬空 → [builtin] → BUILTIN；再缺失（工程事故）→ null = 空注入。
     */
    suspend fun resolvePreset(
        configPresetId: String,
        lookup: suspend (String) -> TavernPreset?,
        builtin: suspend () -> TavernPreset?,
    ): Payload? {
        configPresetId.takeIf { it.isNotBlank() }?.let { id ->
            lookup(id)?.let { return Payload(it, PayloadSource.CONFIG) }
        }
        return builtin()?.let { Payload(it, PayloadSource.BUILTIN) }
    }

    /** 生效注入模式（[effectiveConfig] 产物的便捷取键；SIMPLE = 永久默认 = 保险丝，禁改）。 */
    fun modeOf(config: SessionConfig): PromptMode = config.promptMode
}

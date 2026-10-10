package com.mine.minechat.feature.chat

import com.mine.minechat.core.domain.repository.MessageVariableRepository
import com.mine.minechat.core.domain.repository.SettingsRepository
import com.mine.minechat.core.domain.repository.WorldBookRepository
import com.mine.minechat.core.domain.variable.VariableEngine
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.MessageVariable
import com.mine.minechat.core.model.VariableUpdateStatus
import com.mine.minechat.core.model.WorldBook
import com.mine.minechat.core.model.log.MineLog
import com.mine.minechat.core.domain.prompt.macro.MacroContext
import com.mine.minechat.core.domain.prompt.macro.TavernMacroResolver
import com.mine.minechat.core.model.UserProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/**
 * MVU ②链根初始化（`variable_init.ts` 的 IO 壳）：开场白刚落库成版本行后，把
 * `[initvar]` 世界书条目 + 开场白级块铺成该行的**初始变量快照**——没有这一步，
 * 后续 `_.set` 的路径全是空的（方案 §3.6「没有 ② 就没有 ⑤」）。
 *
 * 调用点 = [ChatGreetingSeeder.persistPending]（返回的版本行 id 即变量锚）。
 *
 * ## 职责边界（纯计算在 core:domain 的 VariableEngine.initialize）
 * - 取书：**全局引用书在前**（= MVU :232-240 的扫描序，跨书浅合并时先扫的顶层键赢）、
 *   私有书在后；**不按 [Assistant.worldBookEnabled] 门控**——MVU :271 连禁用条目都算，
 *   initvar 是数据初始化不是提示词注入，门控会静默丢掉初始值；
 * - 宏：条目内容是**原文**，这里逐条过 [TavernMacroResolver]（MVU :282 的 substitudeMacros；
 *   每条新开解析器，对齐播种器的「条内 setvar 不跨条污染」）；开场白文本**已**在播种器过宏，不重过；
 * - 幂等：该行已有快照（`ofMessage != null`）直接回，重复发送/竞态下不重铺；
 * - 失败策略：**解析失败已由 loader 落成 `ParseError` 快照行（可见）**；本层只兜底基础设施
 *   异常（读库/写库）——日志一行，**不阻塞发送**（变量缺席的后果 = 后续更新命令全拒绝，可见）。
 */
internal class ChatVariableInitializer(
    private val variableRepo: MessageVariableRepository,
    private val worldBookRepo: WorldBookRepository,
    private val settingsRepo: SettingsRepository,
) {
    private val tag = "ChatVariableInitializer"

    /** [greetingRowId] = 播种器返回的选中版本行 id（变量锚）；[greetingText] = 该版本的已过宏文本。 */
    suspend fun initializeFor(greetingRowId: String, assistant: Assistant, greetingText: String) {
        runCatching { initializeInternal(greetingRowId, assistant, greetingText) }
            .onFailure { MineLog.w(tag, "initvar 初始化失败（不阻塞发送，该链后续变量命令将拒绝）：row=$greetingRowId", it) }
    }

    private suspend fun initializeInternal(greetingRowId: String, assistant: Assistant, greetingText: String) {
        if (variableRepo.ofMessage(greetingRowId) != null) return
        val globals = worldBookRepo.getByIds(assistant.referencedWorldBookIds)
        val privates = worldBookRepo.getPrivateForAssistant(assistant.id)
        if (globals.isEmpty() && privates.isEmpty()) return // MVU：无启用书 ⇒ initCheck 早退
        val profile = settingsRepo.userProfile.first()

        val result = withContext(Dispatchers.Default) {
            val ctx = macroContext(assistant, profile)
            VariableEngine.initialize(
                greetingText = greetingText,
                globalSources = globals.flatMap { it.toSources() },
                privateSources = privates.flatMap { it.toSources() },
                resolve = { raw -> TavernMacroResolver(ctx).apply(raw) ?: raw },
            )
        } ?: return // 无 [initvar] 内容且开场白无块 ⇒ 不写行（loader 的平凡裁剪）

        variableRepo.upsert(
            MessageVariable(
                messageId = greetingRowId,
                statData = result.statData,
                rawUpdate = result.rawUpdate,
                initializedLorebooks = result.initializedLorebooks,
                status = result.status,
            ),
        )
        if (result.status == VariableUpdateStatus.ParseError) {
            MineLog.w(tag, "initvar 全军覆没收口为 ParseError 行：row=$greetingRowId")
        }
    }

    private fun WorldBook.toSources(): List<VariableEngine.InitSource> =
        entries.map { VariableEngine.InitSource(bookId = id, title = it.title, content = it.content) }

    /** 上下文同 [ChatGreetingSeeder.resolveMacros]（对齐 PromptBuilder 第 3 步的 {{user}}/{{persona}} 源）。 */
    private fun macroContext(a: Assistant, profile: UserProfile) = MacroContext(
        user = profile.name,
        char = a.name,
        description = a.description,
        personality = a.personality,
        scenario = a.scenario,
        persona = profile.persona,
        mesExamplesRaw = a.mesExamples,
        charPrompt = a.mainPromptOverride.ifBlank { a.systemPrompt },
        charInstruction = a.postHistoryInstructions,
        creatorNotes = a.creatorNotes,
        charVersion = a.characterVersion,
    )
}
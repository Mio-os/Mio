package com.mine.minechat.core.domain.prompt.regex

import com.mine.minechat.core.domain.prompt.pipeline.PipelineRegexRouting
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.core.model.RegexPlacement
import com.mine.minechat.core.model.RegexScript

/**
 * 显示端正则通道（方案 B「渲染前临时变换」，2026-09-15 用户裁决「B + 全换」；
 * 设计档案 design/功能/显示正则通道/方案.md）：库里永远存原文，渲染前经此换肤，
 * 变换产物**不落库、不进 prompt 管线**（提示词侧由 PromptBuilder 独立消费原文，一个字节不动）。
 * 2026-10-10 快照层（design/功能/显示换肤快照/方案.md）：皮的**可再生缓存**落 cacheDir
 * （feature:chat 磁盘仓）——快照永远不是库真相，库/管线语义零变化。
 *
 * ST 对照（最高参照，逐坐标）：
 *  - 触发面 = `script.js` messageFormatting :1785-1814（`isMarkdown: true`）；
 *  - 位置路由 :1786-1800：isReasoning→REASONING、isUser→USER_INPUT、narrator→SLASH_COMMAND、
 *    其余→AI_OUTPUT。本 App 无 narrator/斜杠消息 → SLASH 位不可达；WORLD_INFO 属世界书通道，
 *    聊天渲染永不进；
 *  - 深度 :1804-1806：非系统消息内从最新往回数，**最新 = 0**（`usableMessages.length - indexOf - 1`；
 *    与 prompt 语境最新 = 1 不同，判定见 PipelineRegexRouting.displayApplies）；
 *  - 三分支 `engine.js` :348-354：isMarkdown=true 时 markdownOnly 脚本必跑；**默认脚本
 *    （双 only 皆假）在本 App 显示期补跑**——ST 中它在落库期已持久化改写（cleanUpMessage
 *    `script.js:6422` getRegexedString 无 flags → 分支 3），本 App 库储原文（方案 B 裁决），
 *    显示期补跑使净可见语义 ≡ ST（原文+默认+皮肤 ≡ 改写文+皮肤）；
 *  - 判定序 engine.js :356-376：isEdit 门（:356-359）显示通道不可达（runOnEdit 属编辑落库
 *    通道——已落地：编辑落库不跑正则、只烘焙宏，见 design/功能/编辑落库通道/方案.md）；
 *    深度窗口守卫（:362-372）与 placement ∋ 位置（:374-376）经 displayApplies。
 *
 * 宏求值（ST engine.js:444/:460 substituteParams）：[macroEval] 钩子承载——生产调用方传
 * [DisplayMacroEvaluator.eval]（显示期实时宏上下文，ChatScreen 每重组刷新）；null = 字面
 * （Preview 等无宏场景原样）。替换串拼装产物与 trimStrings 条目均经钩子（[RegexEngine] 层实现）。
 *
 * 与 ST 的已记录偏差：
 *  - trimStrings 不做 characterOverride 的 {{char}} 折算（ST :438 filterString 第三参，
 *    [RegexEngine] KDoc 文档化偏差——本 App 宏上下文无 per-call override 入口）；
 *  - 方案 B 净效果：本端宏求值所见聊天 = 库储原文，ST 所见 = 落库期改写后的存储文——
 *    编辑通道已落地（编辑落库 = 原文 + 宏烘焙，正则 receipt 不落库），收敛形态与
 *    runOnEdit=false 残余偏差见 [DisplayMacroEvaluator] KDoc 与编辑落库通道档案。
 *
 * 渲染方自洽约束（消费侧遵守，见 MessageBubble）：编辑对话框 / 复制取**原文** message——
 * 变换文回填库会在下次渲染二次变换；ST 同构（其编辑面板读 chat 存储文，存储文已是落库期改写产物，
 * 本 App 存储文 = 原文，二者对各自存储自洽）。
 */
object DisplayRegexTransformer {

    private val engine = RegexEngine()

    /**
     * 慢名单持久化装配面（design/功能/显示换肤快照/方案.md D5）：进程级名单跨进程存活，
     * 冷进程开局即跳过病态脚本（变换跨进程确定 + 冷启动零次执行）。装配侧（feature/chat
     * ChatModule）进程内**只调一次**；不调 = 名单进程级（原行为）；重复调 = 后者覆盖前者。
     */
    fun installSlowScriptStore(store: SlowScriptStore) {
        SlowScriptRegistry.install(store.load()) { keys -> store.save(keys) }
    }

    /** 慢名单持久化契约（feature/chat 以 SP 实现；load 同步、save 任意线程）。 */
    interface SlowScriptStore {
        /** 进程装配期同步读（小集合，主线程可承受）。 */
        fun load(): Set<String>

        /** 每次记名后回调（罕见事件：每条病态脚本每进程至多一次）。 */
        fun save(keys: Set<String>)
    }

    /**
     * 渲染前临时变换一条消息的 parts（「全换」范围：正文 Text 与思考 Thinking 皆换肤）。
     * [role] 决定 Text 的渲染位（User→USER_INPUT / Assistant→AI_OUTPUT）；Thinking 恒 REASONING
     * （ST isReasoning 判定先于 isUser）；Tool/Image/Document 原样返回（ST 无对应渲染位）。
     * [depth] = 距最新消息数（最新 = 0）。[scripts] = 收集层已按 助手私有→预设内置→引用全局
     * 组装序拼好的候选（与 prompt 侧 ChatPromptAssembler 同构）。[macroEval] = ST :444/:460
     * substituteParams 钩子（null = 字面，见类 KDoc）。
     *
     * 无脚本 → 原列表实例直接返回；单 part 无变化 → 原 part 实例保留（下游 remember/结构相等不扰动）。
     */
    fun transformParts(
        role: ChatRole,
        parts: List<ChatMessagePart>,
        depth: Int,
        scripts: List<RegexScript>,
        macroEval: ((String) -> String)? = null,
    ): List<ChatMessagePart> {
        if (scripts.isEmpty()) return parts
        return parts.map { part -> transformPart(role, part, depth, scripts, macroEval) }
    }

    /**
     * [transformParts] 的逐 part 拆分（2026-10-07 拆出供消费侧逐 part 记忆化复用，见
     * feature:chat DisplayRegexPartCache）：单个 part 的显示变换，语义与循环版逐字节一致——
     * Text 按 [role] 路由、Thinking 恒 REASONING、其余类型原样返回；内容无变化 → 原 part 实例保留。
     * 空脚本表 → 原 part 实例直返（与 [transformParts] 的整表守卫同款语义的单 part 形态）。
     * 纯函数：本对象零共享可变状态（[RegexEngine] 自身无状态约束见其 KDoc），同输入恒同输出。
     */
    fun transformPart(
        role: ChatRole,
        part: ChatMessagePart,
        depth: Int,
        scripts: List<RegexScript>,
        macroEval: ((String) -> String)? = null,
    ): ChatMessagePart = transformPartResult(role, part, depth, scripts, macroEval).part

    /**
     * [transformPart] 的带可缓存性形态（快照层消费，feature:chat DisplayRegexPartCache）：
     * [PartTransformResult.cacheable] = 该产物是否值得进缓存/落盘。规则（方案档案 D4）：
     * **只有 `WHY_BUDGET_TOTAL`（总耗时停链，机器时序依赖、跨设备不可复现）判不可缓存**；
     * INPUT/OUTPUT 停链是内容确定函数、SLOW 停链在慢名单落盘后跨进程确定 → 皆可缓存
     * （防「冷机器的一次时序性截断被缓存永久化」，同时不把热进程的正常慢跳过皮肤拒之门外）。
     */
    fun transformPartResult(
        role: ChatRole,
        part: ChatMessagePart,
        depth: Int,
        scripts: List<RegexScript>,
        macroEval: ((String) -> String)? = null,
    ): PartTransformResult {
        if (scripts.isEmpty()) return PartTransformResult(part, cacheable = true)
        return when (part) {
            is ChatMessagePart.Text -> withTransformed(
                part, part.content,
                if (role == ChatRole.User) RegexPlacement.USER_INPUT else RegexPlacement.AI_OUTPUT,
                depth, scripts, macroEval,
            ) { part.copy(content = it) }
            is ChatMessagePart.Thinking -> withTransformed(
                part, part.content, RegexPlacement.REASONING, depth, scripts, macroEval,
            ) { part.copy(content = it) }
            else -> PartTransformResult(part, cacheable = true)
        }
    }

    /**
     * 跑显示语境脚本；内容无变化 → 返回原 part 实例（保结构相等/引用相等）。
     * [RegexRunBudget.Display] 在环（2026-10-08 显示换肤通道 v2 · D2）：第三方预设的正则是
     * **不可信输入**，显示通道必须自带上限与降级——超预算即停在该检查点并返回已得产物
     * （最坏 = 少一层皮肤，绝不把主线程/后台线程挂死在一条病态正则上）。
     */
    private fun withTransformed(
        part: ChatMessagePart,
        content: String,
        kind: RegexPlacement,
        depth: Int,
        scripts: List<RegexScript>,
        macroEval: ((String) -> String)?,
        copy: (String) -> ChatMessagePart,
    ): PartTransformResult {
        val applicable = scripts.filter { PipelineRegexRouting.displayApplies(it, kind, depth) }
        if (applicable.isEmpty()) return PartTransformResult(part, cacheable = true)
        val result = engine.run(content, applicable, macroEval = macroEval, budget = RegexRunBudget.Display)
        val out = result.text
        // D4：总耗时停链 = 时序依赖产物，冻结它会永久化一次机器偶发截断
        val cacheable = !result.applied.any { it.why == WHY_BUDGET_TOTAL }
        return PartTransformResult(if (out == content) part else copy(out), cacheable)
    }
}

/** [DisplayRegexTransformer.transformPartResult] 的产物：part + 可缓存性（见其 KDoc D4 规则）。 */
class PartTransformResult(val part: ChatMessagePart, val cacheable: Boolean)

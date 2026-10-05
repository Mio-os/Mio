package com.mine.minechat.core.domain.prompt.pipeline

import com.mine.minechat.core.model.RegexPlacement
import com.mine.minechat.core.model.RegexScript

/**
 * 正则调度路由（ST 语义；真实抓包 `F:\ST\Test\out\st_req.txt` 逐字节实证——
 * Python 参照 assembler.py 的「步骤 9 全消息无差别正则」为参照失真，此处以 ST 为准）：
 *
 *  - **按消息类型路由**：USER_INPUT(1) 脚本只跑 user 聊天消息、AI_OUTPUT(2) 只跑 assistant
 *    聊天消息、WORLD_INFO(5) 只跑世界书条目（[PipelineWorldInfo] 通道）；预设系统块、
 *    扩展提示词、WIDepth 注入块、prefill **零聊天正则**（ST 中它们不是 chat 消息，
 *    实证：`[互动开始]`/jailbreak 等 role=user 的系统块不被 底部正则 包裹）；
 *  - **深度窗口**：chat 消息从最新往回数，最新 = 1（minDepth/maxDepth 闭区间，ST engine.js:362-372
 *    守卫：minDepth ≥ -1 才参与判定、maxDepth ≥ 0 才参与——ST 编辑器「未设」存 -1，守卫使其等价不限深；
 *    实证：包裹最新指示 maxDepth=1 只包「你好」，开场白 depth=2 免疫）；
 *  - **ephemerality 四象限**（prompt 语境）：`markdownOnly && !promptOnly`（纯显示皮肤）跳过
 *    （实证：卡内嵌 UI 正则 markdownOnly=T/promptOnly=F，prompt 保留原始系统面板文本）；
 *    两者皆真（如八股抹除）在 prompt 中照跑；
 *  - 过滤维度与 [RegexEngine.run] 一致：disabled / 脚本 placement / 配置白名单（空 = 不过滤）
 *    / onlyNames（空 = 不过滤）。
 *
 * **显示语境镜像**（[displayApplies]/[displayVisible]，消费方 = prompt/regex/DisplayRegexTransformer，
 * 方案 B 临时皮肤）：共用 disabled/placement/深度窗口判定，四象限换 [displayVisible]（纯 promptOnly
 * 不渲染）；显示无配置白名单/onlyNames（那是请求对照实验态参数）。注意**显示深度最新 = 0**
 * （ST script.js:1806 `usableMessages.length - indexOf - 1`），与 prompt 语境最新 = 1 不同，勿混用。
 */
internal object PipelineRegexRouting {

    /** 聊天消息槽位（[com.mine.minechat.core.domain.prompt.preset.PresetExpander] 展开与裸卡回退同此命名）。 */
    private const val CHAT_USER_SLOT = "chatHistory·user"
    private const val CHAT_ASSISTANT_SLOT = "chatHistory·assistant"

    /**
     * 消息槽位 → 聊天正则位置：user 聊天行 = USER_INPUT、assistant 聊天行 = AI_OUTPUT；
     * 其余槽位（系统块/扩展/WIDepth）→ null = 不跑聊天正则。
     */
    fun chatPlacementOf(slot: String): RegexPlacement? = when (slot) {
        CHAT_USER_SLOT -> RegexPlacement.USER_INPUT
        CHAT_ASSISTANT_SLOT -> RegexPlacement.AI_OUTPUT
        else -> null
    }

    /** prompt 语境可见性：纯显示皮肤（markdownOnly 且非 promptOnly）不进 prompt 通道。 */
    fun promptVisible(s: RegexScript): Boolean = !(s.markdownOnly && !s.promptOnly)

    /**
     * 显示语境可见性（[promptVisible] 的镜像，ST engine.js:348-354 三分支）：纯 prompt 修饰
     * （promptOnly 且非 markdownOnly）不进显示通道。四象限：默认（皆假）= ST 落库期已改写、
     * 本 App 库储原文由显示期补跑（方案 B，净可见语义一致）；markdownOnly = ST 渲染分支照跑；
     * 两者皆真 = 双通道照跑。
     */
    fun displayVisible(s: RegexScript): Boolean = !(s.promptOnly && !s.markdownOnly)

    /**
     * 脚本对某条 chat 消息是否生效：[kind] = 消息类型（[chatPlacementOf]），
     * [depth] = 距最新聊天消息数（最新 = 1）。判定序 = disabled → 脚本 placement ∋ kind →
     * 配置白名单（空不过滤）→ 四象限 → 深度闭区间 → onlyNames（空不过滤）。
     */
    fun applies(s: RegexScript, kind: RegexPlacement, depth: Int, config: PipelineConfig): Boolean {
        if (s.disabled) return false
        if (kind !in s.placement) return false
        if (config.regexPlacements.isNotEmpty() && kind !in config.regexPlacements) return false
        if (!promptVisible(s)) return false
        if (!inDepthWindow(s, depth)) return false
        if (config.regexOnlyNames.isNotEmpty() && s.name !in config.regexOnlyNames) return false
        return true
    }

    /**
     * 显示语境判定（[applies] 的显示侧对应，无配置参数）：[kind] = 渲染位
     * （Text→USER_INPUT/AI_OUTPUT 按角色、Thinking→REASONING，ST script.js:1786-1800），
     * [depth] = 距最新消息数（**最新 = 0**，ST script.js:1806）。
     * 判定序 = disabled → 脚本 placement ∋ kind → 显示四象限 → 深度闭区间。
     */
    fun displayApplies(s: RegexScript, kind: RegexPlacement, depth: Int): Boolean {
        if (s.disabled) return false
        if (kind !in s.placement) return false
        if (!displayVisible(s)) return false
        return inDepthWindow(s, depth)
    }

    /**
     * 深度窗口闭区间（ST engine.js:362-372 逐字移植）：minDepth ≥ -1 才参与「depth < min 则跳过」、
     * maxDepth ≥ 0 才参与「depth > max 则跳过」；null（本模型「未设」）与 -1（ST 编辑器「未设」存值）
     * 均等价不限深。**修复注记**：旧实现无守卫，maxDepth=-1 会全深度误杀（ST 语义 = 不限），
     * 依 ST 源码修正；已验证 golden（st_req.txt 逐字节 + 全量测试）不含负值 maxDepth，零影响。
     */
    private fun inDepthWindow(s: RegexScript, depth: Int): Boolean {
        val min = s.minDepth
        if (min != null && min >= -1 && depth < min) return false
        val max = s.maxDepth
        if (max != null && max >= 0 && depth > max) return false
        return true
    }
}

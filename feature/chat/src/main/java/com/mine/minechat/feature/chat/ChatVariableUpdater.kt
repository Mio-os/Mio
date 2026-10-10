package com.mine.minechat.feature.chat

import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.MessageVariableRepository
import com.mine.minechat.core.domain.repository.WorldBookRepository
import com.mine.minechat.core.domain.variable.VariableEnablement
import com.mine.minechat.core.domain.variable.VariableEngine
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.MessageVariable
import com.mine.minechat.core.model.VariableUpdateStatus
import com.mine.minechat.core.model.log.MineLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * MVU ⑤⑥生成收尾（`update_variables.ts` 的 IO 壳）：**助手消息行落库之后**，把该楼正文里的
 * `<UpdateVariable>` 块解析成新快照并写回 [MessageVariableRepository]——变量随对话变化的闭环最后一环。
 *
 * 调用点 = [ChatTimelineWriter] 的收尾漏斗（persistReply / persistRegenerate，三路生成共用），
 * 在 `messageRepo` 落库**之后**、`reload` **之前**——消息行已在库，D5 的 parent 链才走得动。
 *
 * ## 语义契约（逐条钉死）
 *  - **启用判定先于一切**：[VariableEnablement] 不命中 ⇒ 整条链路静默跳过（零读零写）——
 *    非MVU 会话不应为此付任何成本；
 *  - **取底 = D5 祖先链**：`nearestWithData(本行 id)`——本行此刻必无快照行 ⇒ 含自身语义退化为
 *    **严格祖先**（仓库接口 KDoc 的写入侧口径）。重生成的新版本是**兄弟分支**（parent = 被替换
 *    版本的 parent）⇒ 旧版本的快照天然不进底，分叉语义零特殊处理；
 *  - **写行判据 = 引擎给不给数据**：`statData != null` 才 upsert（`Ok` / `Partial`）；一条都没
 *    执行成功 ⇒ **不写新快照**（该楼沿用祖先快照，链不脏，D11）——`ParseError` 只留日志可见；
 *  - **rawText 口径** = Text 块按序 `'\n'` 拼接（与 `ChatInputMapper` / `DisplayMacroEvaluator`
 *    同款——模型看到的、用户看到的、引擎解析的是同一份文本；Thinking / Tool 块不参与）；
 *  - **失败绝不污染消息**：本方法**永不抛**（连取消也吞——收尾方 [ChatTimelineWriter] 的
 *    「落库→reload→摘在飞」三步契约必须走完，消息完整性 > 变量行）。
 *
 * ## 与宿主的偏差（记入方案 §3.1 落地注记）
 * 宿主在 `GENERATION_ENDED` 事件上跑解析；本端在落库漏斗跑——**中断半截（persistPartial）同样
 * 过引擎**（生成多少看多少，残缺块由引擎的遮蔽/ParseError 语义兜住），对齐「中途失败保留半截
 * 内容」的既有契约。宿主的「额外模型重解析」是 M2（§3.10），M1 = 解析聊天模型自己的输出。
 */
internal class ChatVariableUpdater(
    private val variableRepo: MessageVariableRepository,
    private val worldBookRepo: WorldBookRepository,
    private val assistantRepo: AssistantRepository,
) {
    private val tag = "ChatVariableUpdater"

    /** [messageId] = 刚落库的助手消息行 id；[assistantId] 来自在飞注册表；[parts] = 落库的最终 parts。 */
    suspend fun updateFor(messageId: String, assistantId: String?, parts: List<ChatMessagePart>) {
        if (assistantId.isNullOrBlank()) return
        runCatching { updateInternal(messageId, assistantId, parts) }
            .onFailure { MineLog.w(tag, "MVU ⑤生成收尾失败（不污染消息，快照缺席由后续命令拒绝可见）：msg=$messageId", it) }
    }

    private suspend fun updateInternal(messageId: String, assistantId: String, parts: List<ChatMessagePart>) {
        val assistant = assistantRepo.getById(assistantId) ?: return
        val globals = worldBookRepo.getByIds(assistant.referencedWorldBookIds)
        val privates = worldBookRepo.getPrivateForAssistant(assistant.id)
        if (!VariableEnablement.isUpdateEnabled(globals + privates)) return

        val rawText = parts.filterIsInstance<ChatMessagePart.Text>().joinToString("\n") { it.content }
        if (rawText.isBlank()) return

        val base = variableRepo.nearestWithData(messageId)
        val result = withContext(Dispatchers.Default) {
            VariableEngine.apply(base?.statData, rawText)
        }

        val statData = result.statData
        if (statData != null) {
            variableRepo.upsert(
                MessageVariable(
                    messageId = messageId,
                    statData = statData,
                    rawUpdate = result.rawUpdate.ifBlank { null },
                    status = result.status,
                ),
            )
        } else if (result.status == VariableUpdateStatus.ParseError) {
            MineLog.w(tag, "MVU 更新一条都没成（不写新快照，链不脏）：msg=$messageId 原因=${result.rejections}")
        }
    }
}

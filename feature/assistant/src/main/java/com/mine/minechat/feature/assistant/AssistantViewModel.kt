package com.mine.minechat.feature.assistant

import android.content.ContentResolver
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.model.DEFAULT_ASSISTANT_ID
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.MemoryRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.RegexRepository
import com.mine.minechat.core.domain.repository.WorldBookRepository
import com.mine.minechat.core.domain.prompt.card.CharacterCardWriter
import com.mine.minechat.core.domain.prompt.card.ParsedCharacterCard
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.WorldBook
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.UUID

class AssistantViewModel(
    private val assistantRepo: AssistantRepository,
    private val modelRepo: ModelRepository,
    private val worldBookRepo: WorldBookRepository,
    private val regexRepo: RegexRepository,
    private val selection: ChatSelection,
    private val memoryRepo: MemoryRepository,
) : ViewModel() {

    val uiState: StateFlow<AssistantUiState> = combine(
        assistantRepo.assistants,
        modelRepo.models,
    ) { assistants, models ->
        AssistantUiState(
            assistants = assistants.map { a ->
                AssistantListItem(
                    id = a.id,
                    name = a.name,
                    avatar = a.avatar,
                    modelName = models.firstOrNull { it.id == a.modelId }?.displayName ?: a.modelId,
                    isDefault = a.id == DEFAULT_ASSISTANT_ID,
                )
            }
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AssistantUiState())

    /** 新建助手：仅名称（+ 默认模型）落库，其余角色卡字段留空；onCreated 回传新 id 供跳转详情。 */
    fun onCreate(name: String, onCreated: (String) -> Unit = {}) = viewModelScope.launch {
        val newId = UUID.randomUUID().toString()
        assistantRepo.upsert(
            Assistant(
                id = newId,
                name = name,
                avatar = "",
                systemPrompt = "",
                modelId = modelRepo.models.first().firstOrNull()?.id.orEmpty(),
            )
        )
        onCreated(newId)
    }

    /**
     * 导入角色卡建助手：整卡字段填充（PNG tEXt/zTXt/iTXt 或 JSON 的 V1/V2/V3），
     * 缺的字段保持空，其余配置走默认；**内嵌资产同落库**（阶段 G）：
     * character_book → 该助手私有世界书（非空才建，enabled=true，受助手总开关管）、
     * regex_scripts → 该助手私有正则（scope=SCOPED）；书/脚本 id 一律本机重生成
     * （卡内 id 仅书内唯一 / 是 ST 本地 uuid，避免跨卡撞主键）。onCreated 回传新 id 供跳转详情。
     */
    fun onCreateFromCard(card: ParsedCharacterCard, onCreated: (String) -> Unit = {}) = viewModelScope.launch {
        val newId = UUID.randomUUID().toString()
        val fields = card.fields
        assistantRepo.upsert(
            Assistant(
                id = newId,
                name = fields.name,
                avatar = "",
                systemPrompt = "",
                modelId = modelRepo.models.first().firstOrNull()?.id.orEmpty(),
                description = fields.description,
                personality = fields.personality,
                scenario = fields.scenario,
                firstMessage = fields.firstMessage,
                mesExamples = fields.mesExamples,
                nickname = fields.nickname,
                groupOnlyGreetings = fields.groupOnlyGreetings,
                alternateGreetings = fields.alternateGreetings,
                mainPromptOverride = fields.systemPrompt,
                postHistoryInstructions = fields.postHistoryInstructions,
                creatorNotes = fields.creatorNotes,
                creator = fields.creator,
                characterVersion = fields.characterVersion,
                source = fields.source,
                cardTags = fields.tags,
            )
        )
        val book = card.book
        if (book != null && book.entries.isNotEmpty()) {
            worldBookRepo.upsert(
                WorldBook(
                    id = UUID.randomUUID().toString(),
                    name = book.name,
                    ownerAssistantId = newId,
                    enabled = true,
                    entries = book.entries,
                )
            )
        }
        card.regexScripts.forEach { script ->
            regexRepo.upsert(script.copy(id = UUID.randomUUID().toString(), ownerAssistantId = newId))
        }
        onCreated(newId)
    }

    /** 复制助手：新副本名称加「（副本）」后缀落库。 */
    fun onCopy(id: String) = viewModelScope.launch { assistantRepo.copy(id) }

    /**
     * 导出暂存：序列化好的 V2 卡 JSON 文本。放 VM 字段而非 Screen remember——
     * SAF 文件选择器（CreateDocument）是独立 Activity，宿主页在后台被销毁重建后
     * remember 归零 → 0 字节空文件（预设导出原缺陷同款根因）；VM 随导航条目存活。
     */
    private var pendingExportJson: String? = null

    /**
     * 导出第一段（角色卡 JSON，2026-10-02 D1/D3 决议）：助手 16 卡字段 + 私有世界书
     * （单内置书语义，firstOrNull）+ 私有正则脚本，经 [CharacterCardWriter] 序列化为
     * V2 卡（内嵌 data.character_book / data.extensions.regex_scripts），暂存
     * [pendingExportJson]，文件名回传 Screen 拉起 SAF 选择器。
     * 全局引用项不随行（各自走全局库的独立导出）。
     */
    fun onExport(id: String, onReady: (fileName: String) -> Unit) = viewModelScope.launch {
        val assistant = assistantRepo.getById(id) ?: return@launch
        val book = worldBookRepo.getPrivateForAssistant(id).firstOrNull()
        val scripts = regexRepo.getPrivateForAssistant(id)
        pendingExportJson = CharacterCardWriter.toPrettyJson(assistant, book, scripts)
        onReady("${assistant.name}.json")
    }

    /**
     * 导出第二段（SAF 回调）：取出暂存 JSON（即取即清）写入用户选定 Uri。
     * 返回 false = 无暂存 / 输出流打不开；写入抛异常原样上抛——由 Screen 捕获并提示条告知。
     */
    fun writePendingExport(resolver: ContentResolver, uri: Uri): Boolean {
        val json = pendingExportJson ?: return false
        pendingExportJson = null
        resolver.openOutputStream(uri)?.use { it.write(json.toByteArray()) } ?: return false
        return true
    }

    /** 删除助手（级联删其全部会话 + 该助手的角色记忆域，M2-5）。 */
    fun onDelete(id: String) = viewModelScope.launch {
        // 回落目标在**删除前**直查库真值取（[AssistantRepository.assistantsNow]，非 Flow 快照）：
        // 删除后 Room invalidation → Flow 重发射是异步的，删后读列表会撞上仍含已删行的旧值
        // （竞态选回已删 id = 悬空指针原地复活）。
        val fallback = assistantRepo.assistantsNow().firstOrNull { it.id != id }
        assistantRepo.delete(id)
        // 角色记忆域级联清理（失败不阻断删除主链——预览期残留无害，仅记日志）
        runCatching { memoryRepo.deleteScopeFiles(com.mine.minechat.core.model.MemoryScope.assistant(id)) }
            .onFailure { com.mine.minechat.core.model.log.MineLog.w("Memory", "删除助手时清理角色记忆失败", it) }
        // 删的是当前选中 → 切到剩余第一个（完整切换语义：内存 + 落盘 + 新聊天态），指针不悬空。
        // 悬空 = 侧边栏兜底头像 + 发送静默吞消息（2026-10-15 根治，与首启让位卡死同症状的运行中
        // 入口）。无回落（删光，正常不可达：内置助手不可删）则留待下次冷启兜底（悬空校验当空重选）。
        if (selection.currentAssistantId.value == id) {
            fallback?.let { selection.selectAssistant(it.id) }
        }
    }
}
package com.mine.mio.navigation

import androidx.compose.runtime.mutableStateOf
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.AutomationTask
import com.mine.mio.core.model.Container
import com.mine.mio.core.model.KnowledgeBase
import com.mine.mio.core.model.McpServer
import com.mine.mio.core.model.MemoryFile
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.NetworkLogEntry
import com.mine.mio.core.model.PresetEntry
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.RegexScript
import com.mine.mio.core.model.TavernPreset
import com.mine.mio.core.model.VoiceProfile
import com.mine.mio.feature.chat.attachments.DraftImagePreviewSnapshot
import com.mine.mio.feature.datadetails.GalleryImagePreviewSnapshot

// 详情页首帧兜底快照槽（app 壳唯一持有，2026-11-10 全局铺开）：
// 各列表点击瞬间「先写值再 push」，对应 entry 读值送屏——转场首帧即终态，
// 根治「异步 load → 首帧空壳 → 数据帧裸弹」双拍（对齐工具页 2026-11-06 / 记忆编辑页 2026-11-10 手法）；
// 进程恢复槽空 = 回落旧异步装载路径（同工具页残余档）。
// 约定：槽只做首帧渲染不做权威——各 VM 的 load() 到场以库真值接管；seed 一律幂等。
class DetailSnapshotSlots internal constructor(internal val automationScope: AutomationScopeNavigation) {
    val draftImage = mutableStateOf<DraftImagePreviewSnapshot?>(null)
    val galleryImage = mutableStateOf<GalleryImagePreviewSnapshot?>(null)

    // 记忆编辑页（列表行 → MemoryFileEditRoute）
    val memoryFile = mutableStateOf<MemoryFile?>(null)

    // 提供商详情 / 模型编辑（提供商列表 → ProviderDetailRoute → 模型页 → ModelEditRoute）
    val provider = mutableStateOf<Provider?>(null)
    val model = mutableStateOf<ModelInfo?>(null)

    // 预设详情 / 条目编辑（列表或聚合页 → PresetDetailRoute → 条目 → PresetEntryRoute）
    val preset = mutableStateOf<TavernPreset?>(null)
    val presetEntry = mutableStateOf<PresetEntry?>(null)

    // 正则详情（正则列表 → RegexDetailRoute）
    val regexScript = mutableStateOf<RegexScript?>(null)

    // 语音详情（语音列表 → VoiceDetailRoute）
    val voiceProfile = mutableStateOf<VoiceProfile?>(null)

    // 助手详情与子页族（助手列表 → AssistantDetailRoute → 各子页）
    val assistant = mutableStateOf<Assistant?>(null)

    // MCP 服务器详情 / 知识库详情 / 抓包详情 / 工作环境详情 / 自动化详情与编辑器
    val mcpServer = mutableStateOf<McpServer?>(null)
    val knowledgeBase = mutableStateOf<KnowledgeBase?>(null)
    val networkLog = mutableStateOf<NetworkLogEntry?>(null)
    val container = mutableStateOf<Container?>(null)
    val automationTask = mutableStateOf<AutomationTask?>(null)
    val automationDraftEditor = mutableStateOf<com.mine.mio.feature.automation.AutomationEditorViewModel?>(null)
    val traceRecord = mutableStateOf<Pair<String, com.mine.mio.core.domain.session.TraceRecord>?>(null)

    fun clearForNodeSwitch() {
        draftImage.value = null
        galleryImage.value = null
        memoryFile.value = null
        provider.value = null
        model.value = null
        preset.value = null
        presetEntry.value = null
        regexScript.value = null
        voiceProfile.value = null
        assistant.value = null
        mcpServer.value = null
        knowledgeBase.value = null
        networkLog.value = null
        container.value = null
        automationTask.value = null
        automationDraftEditor.value = null
        traceRecord.value = null
    }
}

package com.mine.minechat.navigation

import androidx.compose.runtime.mutableStateOf
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.AutomationTask
import com.mine.minechat.core.model.FlowGraph
import com.mine.minechat.core.model.KnowledgeBase
import com.mine.minechat.core.model.McpServer
import com.mine.minechat.core.model.MemoryFile
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.NetworkLogEntry
import com.mine.minechat.core.model.PresetEntry
import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.RegexScript
import com.mine.minechat.core.model.TavernPreset
import com.mine.minechat.core.model.VoiceProfile
import com.mine.minechat.core.model.WorkEnv
import com.mine.minechat.core.model.WorldBook
import com.mine.minechat.core.model.WorldBookEntry
import com.mine.minechat.feature.chat.attachments.DraftImagePreviewSnapshot
import com.mine.minechat.feature.datadetails.GalleryImagePreviewSnapshot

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

    // 世界书详情 / 条目编辑（列表或聚合页 → WorldBookDetailRoute → 条目 → WorldBookEntryRoute）
    val worldBook = mutableStateOf<WorldBook?>(null)
    val worldBookEntry = mutableStateOf<WorldBookEntry?>(null)

    // 预设详情 / 条目编辑（列表或聚合页 → PresetDetailRoute → 条目 → PresetEntryRoute）
    val preset = mutableStateOf<TavernPreset?>(null)
    val presetEntry = mutableStateOf<PresetEntry?>(null)

    // 正则详情（正则列表 → RegexDetailRoute）
    val regexScript = mutableStateOf<RegexScript?>(null)

    // 语音详情（语音列表 → VoiceDetailRoute）
    val voiceProfile = mutableStateOf<VoiceProfile?>(null)

    // Flow 编辑（Flow 列表 → FlowDetailRoute）
    val flow = mutableStateOf<FlowGraph?>(null)

    // 助手详情与子页族（助手列表 → AssistantDetailRoute → 各子页）
    val assistant = mutableStateOf<Assistant?>(null)

    // MCP 服务器详情 / 知识库详情 / 抓包详情 / 工作环境详情 / 自动化详情与编辑器
    val mcpServer = mutableStateOf<McpServer?>(null)
    val knowledgeBase = mutableStateOf<KnowledgeBase?>(null)
    val networkLog = mutableStateOf<NetworkLogEntry?>(null)
    val workEnv = mutableStateOf<WorkEnv?>(null)
    internal val intervention = mutableStateOf<Pair<com.mine.minechat.feature.chat.navigation.InterventionStepRoute, com.mine.minechat.core.model.SessionConfig>?>(null)
    val automationTask = mutableStateOf<AutomationTask?>(null)
    val automationDraftEditor = mutableStateOf<com.mine.minechat.feature.automation.AutomationEditorViewModel?>(null)
}

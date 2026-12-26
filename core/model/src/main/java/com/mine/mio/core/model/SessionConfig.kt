package com.mine.mio.core.model

import kotlinx.serialization.Serializable

// 应用与运行层读取的生效配置值。会话仓库从出生基线与当前覆盖解析本对象。
@Serializable
data class SessionConfig(
    // 本地工具勾组 / MCP server 勾选
    val localTools: List<String> = emptyList(),
    // ---- 预设与显示正则绑定 ----
    val presetId: String = BUILTIN_PRESET_ID,
    val regexEnabled: Boolean = true,
    val regexGroupIds: List<String> = emptyList(),
    // ---- 压缩配置（快照后互不相扰） ----
    val compressModelId: String = "",
    // 预压缩比例（后台静默遮蔽，0 = 关闭，默认 55%）
    val compressPrecompactPercent: Int = DEFAULT_COMPRESS_PRECOMPACT_PERCENT,
    // 触顶压缩比例（前台同步阻塞压，0 = 关闭，默认 75%）
    val compressTriggerPercent: Int = DEFAULT_COMPRESS_TRIGGER_PERCENT,
    val compressKeepPercent: Int = DEFAULT_COMPRESS_KEEP_PERCENT,
    // 压缩比：折叠区 ÷ 本值 = 摘要目标
    val compressRatio: Int = DEFAULT_COMPRESS_RATIO,
    // ---- 其余软引用（死引用读时过滤：查不到 = 该功能按未绑定处理） ----
    val knowledgeBaseId: String = "",
    // 工作环境（容器/运行工具链环境）ID；留空 = 使用原生宿主机环境
    val workenvId: String = "",
    // 工作区（侧边栏项目真实目录 + 会话与工作区记忆归属）ID；创建会话时锁定
    val workspaceId: String = "",
    // 全局默认挂载的助手（角色卡 / 人设）ID；新建会话默认继承，单会话可在绑定页或配置盒切换
    val defaultAssistantId: String = "",
    val imageModelId: String = "",
    val advancedImageProfileId: String = "",
    // 当前层配置生效后的聊天模型引用。
    val chatModelId: String = "",
    val workspaceContext: Boolean = false,
    val workspaceBindingId: String = "",
    // 空串 = 跟随当前节点 / 已绑定工作区的默认工作目录；非空 = 用户显式选定的真实目录路径
    val workspaceCwd: String = "",
    // ---- 记忆提取（提示词完全由绑定预设承载，零硬编码提示词、零隐式注入）----
    // 开关：开后在主会话每轮提交完成后由后台钩子按游标增量提取记忆。
    val memoryAutoExtract: Boolean = false,
    // 提取用模型（空 = 复用当前聊天模型）。
    val memoryExtractModelId: String = "",
    // 提取用预设（默认内置记忆预设 builtin_memory，用户可在预设页自由编辑）。
    val memoryExtractPresetId: String = MEMORY_PRESET_ID,
    val videoProfileId: String = "",
    // 按需挂载的 opt_in 钩子有序列表（元素为 "pluginId:handler" 或 "pluginId"，顺序即执行顺序）。
    val enabledHooks: List<String> = emptyList(),
    // 执行沙箱模式（"off" 宿主机直通 / "strict" 强制 OS 级沙箱，默认 "off"）。
    val sandboxMode: String = "off",
    // 严格沙箱网络策略（"inherit" 允许联网 / "deny" 断网，默认 "inherit"）。
    val sandboxNetwork: String = "inherit",
    // 是否在写入工作区文件前自动拍摄 Shadow-Git 回合快照（默认关闭）。
    val autoCheckpoints: Boolean = false,
)

fun List<String>.toggleGroupBinding(id: String, keepLast: Boolean = false): List<String> = when {
    keepLast && singleOrNull() == id -> this
    id in this -> this - id
    else -> this + id
}

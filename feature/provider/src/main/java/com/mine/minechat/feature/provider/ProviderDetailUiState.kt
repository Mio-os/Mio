package com.mine.minechat.feature.provider

import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.ProviderType

// 提供商详情页状态：连接配置草稿 + 归属模型 + 挑选器目录。
data class ProviderDetailUiState(
    val providerId: String = "",
    val name: String = "",
    // 已存名快照：仅保存成功后更新，顶栏标题绑定此。
    val savedName: String = "",
    // API 格式（只读展示）。
    val type: ProviderType = ProviderType.OpenAI,
    val apiKey: String = "",
    val baseUrl: String = "",
    val path: String = "",
    val enabled: Boolean = true,
    // 思考回传（2026-11-10）：历史轮思考内容随请求发回；默认开，即时落库（同启用开关）。
    val thinkingPassback: Boolean = true,
    val models: List<ModelInfo> = emptyList(),
    // 「自动获取模型」挑选器的备选目录。
    val availableModels: List<ModelInfo> = emptyList(),
    // 正在拉取远端模型目录。
    val availableModelsLoading: Boolean = false,
    // 正在做连接测试；底部左圆转圈并防重复点。
    val testing: Boolean = false,
    // 保存校验：地址为空标红。
    val baseUrlError: Boolean = false,
    // 保存校验：路径为空标红。
    val pathError: Boolean = false,
)
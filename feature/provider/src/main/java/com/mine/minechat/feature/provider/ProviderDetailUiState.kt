package com.mine.minechat.feature.provider

import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.ProviderType

/**
 * 提供商详情页状态：连接配置（格式/名称/APIKey + 三份地址/路径） + 该提供商下的模型。
 * BaseUrl / Path 按三种 API 格式各存一份（[baseUrls] / [paths]），切换格式只切 [type]，
 * 编辑与保存均落到「当前格式那一份」，不丢其它格式已填内容。
 * [baseUrl] / [path] 是当前格式的派生值，供编辑框直接绑定。
 */
data class ProviderDetailUiState(
    val providerId: String = "",
    val name: String = "",
    /** 已存名快照：load 写入、保存校验通过后回写；顶栏 logo/名称绑此——
     *  打字草稿不跟随、仅保存成功后才更新（2026-09-18 用户拍板）。 */
    val savedName: String = "",
    val type: ProviderType = ProviderType.OpenAI,
    val apiKey: String = "",
    val baseUrls: Map<ProviderType, String> = emptyMap(),
    val paths: Map<ProviderType, String> = emptyMap(),
    val enabled: Boolean = true,
    val models: List<ModelInfo> = emptyList(),
    /** 「自动获取模型」挑选器可选目录（该提供商全部备选模型，未挂到 models 的可一键添加）。 */
    val availableModels: List<ModelInfo> = emptyList(),
    /** 正在拉取远端模型目录。 */
    val availableModelsLoading: Boolean = false,
    /** 保存校验：当前格式 API 地址为空（保存被拦、字段标红）。 */
    val baseUrlError: Boolean = false,
    /** 保存校验：当前格式路径为空（保存被拦、字段标红）。 */
    val pathError: Boolean = false,
) {
    /** 当前格式的 BaseUrl（编辑框绑定此派生值；空则空着，不自动补默认）。 */
    val baseUrl: String get() = baseUrls[type].orEmpty()

    /** 当前格式的 Path。 */
    val path: String get() = paths[type].orEmpty()
}
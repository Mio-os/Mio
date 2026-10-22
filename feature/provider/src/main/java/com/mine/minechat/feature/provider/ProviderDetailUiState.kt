package com.mine.minechat.feature.provider

import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.ProviderType

/**
 * 提供商详情页状态：连接配置（格式/名称/APIKey/地址/路径） + 该提供商下的模型。
 * 格式 [type] **只读**（创建即定型，见 `Provider` KDoc），故连接配置只有单份 [baseUrl] / [path]；
 * 编辑与保存直接落这一份，不再按格式分桶。
 */
data class ProviderDetailUiState(
    val providerId: String = "",
    val name: String = "",
    /** 已存名快照：load 写入、保存校验通过后回写；顶栏标题绑定此——
     *  打字草稿不跟随、仅保存成功后才更新（2026-09-18 用户拍板；2026-10-22 顶栏改为公共骨架纯文字标题，不再画 logo）。 */
    val savedName: String = "",
    /** API 格式（只读展示，不可更改）。 */
    val type: ProviderType = ProviderType.OpenAI,
    val apiKey: String = "",
    val baseUrl: String = "",
    val path: String = "",
    val enabled: Boolean = true,
    val models: List<ModelInfo> = emptyList(),
    /** 「自动获取模型」挑选器可选目录（该提供商全部备选模型，未挂到 models 的可一键添加）。 */
    val availableModels: List<ModelInfo> = emptyList(),
    /** 正在拉取远端模型目录。 */
    val availableModelsLoading: Boolean = false,
    /** 正在做连接测试（最小请求）；底部左圆显示转圈并防重复点。 */
    val testing: Boolean = false,
    /** 保存校验：API 地址为空（保存被拦、字段标红）。 */
    val baseUrlError: Boolean = false,
    /** 保存校验：路径为空（保存被拦、字段标红）。 */
    val pathError: Boolean = false,
)
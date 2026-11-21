package com.mine.minechat.core.domain.repository

import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.Provider

// 远端模型目录接口：从提供商 /models 接口拉取可用模型列表，供「自动获取模型」挑选器使用
interface RemoteModelRepository {
    // 拉取模型目录（带进程内缓存；forceRefresh=true 跳过缓存重打网络），失败即抛
    suspend fun listModels(provider: Provider, forceRefresh: Boolean = false): List<ModelInfo>
}
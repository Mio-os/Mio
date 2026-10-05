package com.mine.minechat.core.domain.repository

import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.Provider

/**
 * 远端模型目录：从提供商 `/models` 接口拉取可用模型列表（对齐 MR `Provider.listModels`）。
 * 用于「自动获取模型」挑选器——展示远端真实产物，而非本地写死的目录。
 */
interface RemoteModelRepository {
    /**
     * 拉取模型目录。**带进程内结果缓存**（TTL + 有界 LRU，参数见实现 KDoc）。
     *
     * - 默认优先走缓存（命中且未过期 ⇒ 直接返回，不发请求）——「进入模型页自动拉一次」这条路径
     *   在来回切页面时不再反复打网络；
     * - [forceRefresh] = true ⇒ 跳过缓存重打网络并覆盖缓存（UI「刷新」按钮走这里，保证手动刷新永远是真的）；
     * - 缓存键含格式 / 地址 / 密钥指纹 ⇒ 用户改了配置自然 miss，不会拿旧配置的结果糊弄；
     * - 失败**不**回退过期缓存：保持既有「失败即抛、由调用方决定静默还是报错」的语义不变（可用性换正确性，有意）。
     *
     * 返回值视为只读（缓存命中时会把同一实例交给多个调用方），调用方不得原地修改。
     */
    suspend fun listModels(provider: Provider, forceRefresh: Boolean = false): List<ModelInfo>
}
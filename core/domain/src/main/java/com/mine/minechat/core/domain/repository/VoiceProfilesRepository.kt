package com.mine.minechat.core.domain.repository

import com.mine.minechat.core.model.VoiceProfile
import kotlinx.coroutines.flow.Flow

/**
 * 语音配置列表仓库（TTS / ASR 各自多条配置，实现在 core:repository 委托 core:datastore）。
 *
 * ## 模型：列表里的每一条 = 一套可用的语音服务
 *
 * 与「提供商」同构：每条自带 baseUrl / apiKey / model，互不干扰。用户可以同时配
 * 「便宜的中文 TTS」和「高质量情感 TTS」，分别挂到不同助手/会话。
 *
 * ## 只暴露两个口
 *
 * [profiles] 读、[save] 整体写。不做单条 upsert/delete——条数是个位数量级，
 * 整体写更简单、也不会出现「删除时漏清某个索引」这类问题。
 * 排序即列表顺序（用户拖拽后整体回写）。
 */
interface VoiceProfilesRepository {

    /** 全部语音配置（顺序 = 列表顺序）。 */
    val profiles: Flow<List<VoiceProfile>>

    /** 整体覆盖写入。 */
    suspend fun save(profiles: List<VoiceProfile>)
}

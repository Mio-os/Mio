package com.mine.minechat.core.domain.repository

import com.mine.minechat.core.model.VoiceProfile
import kotlinx.coroutines.flow.Flow

/**
 * 语音配置列表仓库（TTS / ASR 各自多条配置）。
 *
 * ## 模型：列表里的每一条 = 一个 provider（连接+密钥）+ 一个 model（TTS/ASR）
 *
 * M5 起不再单独落 DataStore：`VoiceProfile` 只是**领域视图**，由 `provider` 表（baseUrl/apiKey）
 * 与 `model` 表（type=TTS/ASR + capability_config）现拼。同一服务下多条音色/模型共用一份 key。
 *
 * ## 只暴露两个口
 *
 * [profiles] 读、[save] 整体写。不做单条 upsert/delete——条数是个位数量级，
 * 整体写更简单、也不会出现「删除时漏清某个索引」这类问题。
 * 排序即列表顺序（按 provider 的 sort_order，再按显示名）。
 */
interface VoiceProfilesRepository {

    /** 全部语音配置（顺序 = 列表顺序）。 */
    val profiles: Flow<List<VoiceProfile>>

    /** 整体覆盖写入。 */
    suspend fun save(profiles: List<VoiceProfile>)
}

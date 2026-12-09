package com.mine.mio.core.domain.repository

import com.mine.mio.core.model.SessionConfig
import kotlinx.coroutines.flow.Flow

// 全局层配置读写口（scope = GLOBAL）：二层配置根，实时直通全部未覆盖对应字段的会话。
// 缺行 = 出厂默认 SessionConfig()，读时即兜底。
interface ConfigRepository {

    // 全局配置（热流；未落行 = 出厂默认）
    fun observeGlobal(): Flow<SessionConfig>

    // 全局配置一次取值
    suspend fun global(): SessionConfig

    // 改全局配置：读-改-写一跳；transform 原样返回 = 零落库
    suspend fun updateGlobal(transform: (SessionConfig) -> SessionConfig)
}
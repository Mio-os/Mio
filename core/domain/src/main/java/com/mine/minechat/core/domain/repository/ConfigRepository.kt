package com.mine.minechat.core.domain.repository

import com.mine.minechat.core.model.SessionConfig
import kotlinx.coroutines.flow.Flow

// 全局层配置读写口：scope = GLOBAL 的出厂种子，新建助手时读一次并物化，此后改全局不回溯
// 缺行 = 出厂默认 SessionConfig()，读时即兜底
interface ConfigRepository {

    // 全局种子（热流；未落行 = 出厂默认）
    fun observeGlobal(): Flow<SessionConfig>

    // 全局种子一次取值（新建助手物化用）
    suspend fun global(): SessionConfig

    // 改全局种子：读-改-写一跳；transform 原样返回 = 零落库
    suspend fun updateGlobal(transform: (SessionConfig) -> SessionConfig)
}
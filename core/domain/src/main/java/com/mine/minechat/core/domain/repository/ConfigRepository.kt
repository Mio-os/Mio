package com.mine.minechat.core.domain.repository

import com.mine.minechat.core.model.SessionConfig
import kotlinx.coroutines.flow.Flow

/**
 * **配置层读写口**（2026-10-26 配置层表落地；三层同表 `config_snapshot`）。
 *
 * 已收口的两层走各自仓库的投影（会话 → `SessionRepository`，助手 → `AssistantRepository`），
 * 本接口负责**全局层**（`scope = GLOBAL`，全库唯一一行，`owner_id = ""`）：
 *  - 全局 = **出厂种子**：新建助手时读它一次并物化（见 `SessionConfig.applyTo`），
 *    此后改全局**不回溯**已有助手/会话（想同步是助手页的显式「重置为全局」动作）；
 *  - 缺行 = 出厂默认 `SessionConfig()`（首启/清库后不需要额外播种步骤，读时即兜底）。
 */
interface ConfigRepository {

    /** 全局种子（热流；未落行 = 出厂默认）。 */
    fun observeGlobal(): Flow<SessionConfig>

    /** 全局种子一次取值（新建助手物化用）。 */
    suspend fun global(): SessionConfig

    /** 改全局种子：读-改-写一跳；transform 原样返回 = 零落库（同值幂等）。 */
    suspend fun updateGlobal(transform: (SessionConfig) -> SessionConfig)
}

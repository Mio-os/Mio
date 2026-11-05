package com.mine.minechat.core.repository

import com.mine.minechat.core.database.dao.ConfigSnapshotDao
import com.mine.minechat.core.domain.repository.ConfigRepository
import com.mine.minechat.core.model.ConfigScope
import com.mine.minechat.core.model.SessionConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

// 全局配置层实现：config_snapshot 表 scope=GLOBAL 的唯一行，作为新建助手物化的种子配置
class ConfigRepositoryImpl(
    private val configDao: ConfigSnapshotDao,
) : ConfigRepository {

    override fun observeGlobal(): Flow<SessionConfig> =
        configDao.observe(ConfigScope.GLOBAL.name, GLOBAL_OWNER)
            .map { it?.toSessionConfig() ?: SessionConfig() }

    override suspend fun global(): SessionConfig =
        configDao.get(ConfigScope.GLOBAL.name, GLOBAL_OWNER)?.toSessionConfig() ?: SessionConfig()

    override suspend fun updateGlobal(transform: (SessionConfig) -> SessionConfig) {
        val current = global()
        val next = transform(current)
        if (next == current) return
        configDao.upsert(next.toConfigRow(ConfigScope.GLOBAL, GLOBAL_OWNER))
    }

    private companion object {
        // 全局行 owner_id 固定空串，靠 (scope, owner_id) 唯一索引保证全库一行
        const val GLOBAL_OWNER = ""
    }
}

package com.mine.minechat.core.repository

import com.mine.minechat.core.database.dao.AgentConfigDao
import com.mine.minechat.core.domain.repository.ConfigRepository
import com.mine.minechat.core.model.ConfigScope
import com.mine.minechat.core.model.SessionConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class ConfigRepositoryImpl(
    private val configDao: AgentConfigDao,
    private val tx: TransactionRunner,
) : ConfigRepository {
    override fun observeGlobal(): Flow<SessionConfig> =
        configDao.observe(ConfigScope.GLOBAL.name, "").map { it.globalConfig().values }

    override suspend fun global(): SessionConfig =
        configDao.get(ConfigScope.GLOBAL.name, "").globalConfig().values

    override suspend fun updateGlobal(transform: (SessionConfig) -> SessionConfig) = tx.run {
        val row = configDao.get(ConfigScope.GLOBAL.name, "") ?: configRow(ConfigScope.GLOBAL, "")
        val current = row.globalConfig().values
        val next = row.patch(current, transform(current))
        if (next != row) configDao.upsert(next)
    }
}

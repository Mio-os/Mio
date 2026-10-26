package com.mine.minechat.core.repository

import com.mine.minechat.core.database.dao.ConfigSnapshotDao
import com.mine.minechat.core.domain.repository.ConfigRepository
import com.mine.minechat.core.model.ConfigScope
import com.mine.minechat.core.model.SessionConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * 全局配置层实现（`config_snapshot` 表 `scope = GLOBAL` 的那一行，`owner_id = ""` ⇒ 全库唯一）。
 *
 * 语义（用户拍板 2026-10-26）：「全局是助手创建时的默认配置，助手可以修改」——即**种子**而非活继承：
 * 新建助手读一次并物化，之后各层互不回溯。缺行 = 出厂默认 `SessionConfig()`（读时兜底，
 * 不需要首启播种步骤，因此清库/首装都是自然可用的）。
 */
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
        /** 全局行 owner_id 固定空串（表有 `(scope, owner_id)` 唯一索引 ⇒ 天然只允许一行）。 */
        const val GLOBAL_OWNER = ""
    }
}

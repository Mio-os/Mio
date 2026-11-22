package com.mine.minechat.core.repository

import com.mine.minechat.core.database.dao.AssistantDao
import com.mine.minechat.core.database.dao.ProviderDao
import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.ProviderKind
import com.mine.minechat.core.domain.repository.ProviderRepository
import com.mine.minechat.core.repository.security.ApiKeyCipher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

class ProviderRepositoryImpl(
    private val providerDao: ProviderDao,
    // 清扫悬空软引用要的助手 DAO：模型随提供商级联删除，助手引用同样会悬空
    private val assistantDao: AssistantDao,
    // 事务边界：级联删除与清扫不可分离
    private val tx: TransactionRunner,
    // api_key 落盘编解码（Keystore AES-GCM）；域模型始终是明文
    private val cipher: ApiKeyCipher,
) : ProviderRepository {

    // 通用模型提供商流；语音渠道（VOICE）只归语音页管，不在这条流里
    override val providers: Flow<List<Provider>> =
        providerDao.observeAll()
            .map { list ->
                list.filter { it.kind == ProviderKind.MODEL.name }.map { it.toDomain(cipher) }
            }
            // Keystore 解密是 binder 调用，不能落在主线程（UI/VM 直接 collect 这条流）
            .flowOn(Dispatchers.IO)

    override suspend fun getById(id: String): Provider? = withContext(Dispatchers.IO) {
        providerDao.getById(id)?.toDomain(cipher)
    }

    override suspend fun upsert(provider: Provider) = withContext(Dispatchers.IO) {
        // 位置与种类不可变：已有行保留原 sort_order/kind，新行追加末尾；改位置只走 reorder
        val existing = providerDao.getById(provider.id)
        val sortOrder = existing?.sortOrder ?: ((providerDao.maxSortOrder() ?: -1) + 1)
        val kind = existing?.kind ?: provider.kind.name
        providerDao.upsert(provider.toEntity(cipher).copy(sortOrder = sortOrder, kind = kind))
    }

    // 删提供商（模型 FK 级联删除）+ 同事务清扫助手侧悬空软引用
    override suspend fun delete(id: String) {
        tx.run {
            providerDao.getById(id)?.let { providerDao.delete(it) }
            assistantDao.clearOrphanModelRefs()
        }
    }

    // 单事务原子落盘：避免逐条 UPDATE 触发 Room 吐出重复 sort_order 的半成品序导致拖拽松手闪回
    override suspend fun reorder(orderedIds: List<String>) {
        tx.run {
            orderedIds.forEachIndexed { index, id ->
                providerDao.updateSortOrder(id, index)
            }
        }
    }
}
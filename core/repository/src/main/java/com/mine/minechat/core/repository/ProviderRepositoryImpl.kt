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
    /** 清扫悬空软引用要的助手 DAO：模型随提供商级联删除，助手引用同样会悬空。 */
    private val assistantDao: AssistantDao,
    /** 事务边界（生产装配点传 [RoomTransactionRunner]）：级联删除与清扫不可分离，见 [delete]。 */
    private val tx: TransactionRunner,
    /** api_key 落盘编解码（Keystore AES-GCM）；域模型始终是明文。 */
    private val cipher: ApiKeyCipher,
) : ProviderRepository {

    /**
     * 通用模型提供商（`kind = MODEL`）。语音专用渠道（`kind = VOICE`）刻意不出现在这条流里：
     * 它只归语音页管（语音仓库直接走 DAO），提供商页/聊天侧/助手侧一律看不见它。
     */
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
        // 位置（sort_order）是存储侧概念：upsert 绝不改动已有行的位置（否则 toggle/编辑把 sort_order 抹成 0
        // 会触发「禁用后自己换位置」）；改位置只走 reorder。
        // 已有行 → 保留原 sort_order；新行 → 追加到末尾（max+1，空表给 0）。
        // 种类（kind）同样不可变：它是身份的一部分（同 type），新行用入参，旧行一律保留库内值。
        val existing = providerDao.getById(provider.id)
        val sortOrder = existing?.sortOrder ?: ((providerDao.maxSortOrder() ?: -1) + 1)
        val kind = existing?.kind ?: provider.kind.name
        providerDao.upsert(provider.toEntity(cipher).copy(sortOrder = sortOrder, kind = kind))
    }

    /**
     * 删提供商（其下模型经 FK 级联一并删除）+ **同事务**清扫助手侧悬空软引用。
     *
     * 级联只覆盖有 FK 的表（模型行没了），指向那些模型的助手引用无 FK 可言，级联碰不到：
     * 删提供商 = 一次删掉一批模型 ⇒ 悬空软引用是「批量」发生的，比单个删模型更容易留下肉眼可见的错配，
     * 故同一个清扫挂在这里（与 [ModelRepositoryImpl.delete] 同款，理由见那里）。
     */
    override suspend fun delete(id: String) {
        tx.run {
            providerDao.getById(id)?.let { providerDao.delete(it) }
            assistantDao.clearOrphanModelRefs()
        }
    }

    override suspend fun reorder(orderedIds: List<String>) {
        orderedIds.forEachIndexed { index, id ->
            providerDao.updateSortOrder(id, index)
        }
    }
}
package com.mine.minechat.core.repository

import com.mine.minechat.core.database.dao.ModelDao
import com.mine.minechat.core.database.dao.ProviderDao
import com.mine.minechat.core.database.entity.ModelEntity
import com.mine.minechat.core.database.entity.ProviderEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

internal class VoiceFakeProviderDao : ProviderDao {
    val rows = mutableListOf<ProviderEntity>()
    private val flow = MutableStateFlow<List<ProviderEntity>>(emptyList())
    private fun refresh() { flow.value = rows.toList() }
    override fun observeAll(): Flow<List<ProviderEntity>> = flow
    override suspend fun getAll(): List<ProviderEntity> = rows.toList()
    override suspend fun getById(id: String): ProviderEntity? = rows.firstOrNull { it.id == id }
    override suspend fun upsert(provider: ProviderEntity) {
        val i = rows.indexOfFirst { it.id == provider.id }
        if (i >= 0) rows[i] = provider else rows.add(provider)
        refresh()
    }
    override suspend fun delete(provider: ProviderEntity) { rows.removeAll { it.id == provider.id }; refresh() }
    override suspend fun deleteById(id: String) { rows.removeAll { it.id == id }; refresh() }
    override suspend fun updateSortOrder(id: String, sortOrder: Int) {
        val i = rows.indexOfFirst { it.id == id }
        if (i >= 0) rows[i] = rows[i].copy(sortOrder = sortOrder)
        refresh()
    }
    override suspend fun maxSortOrder(): Int? = rows.maxOfOrNull { it.sortOrder }
}

internal class VoiceFakeModelDao : ModelDao {
    val rows = mutableListOf<ModelEntity>()
    private val flow = MutableStateFlow<List<ModelEntity>>(emptyList())
    private fun refresh() { flow.value = rows.toList() }
    override fun observeAll(): Flow<List<ModelEntity>> = flow
    override suspend fun getByProvider(providerId: String): List<ModelEntity> =
        rows.filter { it.providerId == providerId }
    override suspend fun getByTypes(types: List<String>): List<ModelEntity> =
        rows.filter { it.type in types }
    override suspend fun countByProvider(providerId: String): Int =
        rows.count { it.providerId == providerId }
    override suspend fun getById(id: String): ModelEntity? = rows.firstOrNull { it.id == id }
    override suspend fun findIdByWire(providerId: String, wireId: String): String? =
        rows.firstOrNull { it.providerId == providerId && it.wireId == wireId }?.id
    override suspend fun upsert(model: ModelEntity) {
        val i = rows.indexOfFirst { it.id == model.id }
        if (i >= 0) rows[i] = model else rows.add(model)
        refresh()
    }
    override suspend fun deleteById(id: String) { rows.removeAll { it.id == id }; refresh() }
}

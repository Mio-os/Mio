package com.mine.minechat.navigation

import com.mine.minechat.core.domain.repository.PresetRepository
import com.mine.minechat.core.domain.repository.RegexGroupRepository
import com.mine.minechat.core.domain.repository.RegexRepository
import com.mine.minechat.core.domain.repository.WorldBookRepository
import com.mine.minechat.core.model.RegexGroup
import com.mine.minechat.core.model.RegexScript
import com.mine.minechat.core.model.TavernPreset
import com.mine.minechat.core.model.WorldBook
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf

/**
 * `app` 壳布局冒烟测试的**最小 fake 依赖集**（只服务 `PromptInjectionScreen`）。
 *
 * 为什么需要它：该页的三个页签体（`PresetListHost` / `WorldBookListHost` / `RegexGroupListHost`）
 * 的 `viewModel` 都是带默认值的普通构造参数（默认 `koinViewModel()`）。纯 JVM 测试没有 Koin 容器，
 * 显式传三个用 fake 仓库构造的 VM 即可完全绕开 Koin——不需要 startKoin、mockk、数据库。
 *
 * 一律返回空值（空列表 / null）；需要「有数据」的用例自己传入一条最小种子数据。
 * 冒烟测试只 `setContent` + `waitForIdle` ⇒ 所有 suspend 写入口永不触达，这里不记账。
 */

internal class FakePresetRepository(
    seed: List<TavernPreset> = emptyList(),
) : PresetRepository {

    override val presets = MutableStateFlow(seed)

    override suspend fun getById(id: String): TavernPreset? =
        presets.value.firstOrNull { it.id == id }

    override suspend fun upsert(preset: TavernPreset) = Unit

    override suspend fun delete(id: String) = Unit
}

internal class FakeRegexRepository : RegexRepository {

    override val globalScripts: Flow<List<RegexScript>> = flowOf(emptyList())

    override fun observeByOwner(assistantId: String): Flow<List<RegexScript>> = flowOf(emptyList())

    override fun observeByPreset(presetId: String): Flow<List<RegexScript>> = flowOf(emptyList())

    override fun observeByGroup(groupId: String): Flow<List<RegexScript>> = flowOf(emptyList())

    override suspend fun getByPreset(presetId: String): List<RegexScript> = emptyList()

    override suspend fun getById(id: String): RegexScript? = null

    override suspend fun getByIds(ids: List<String>): List<RegexScript> = emptyList()

    override suspend fun getPrivateForAssistant(assistantId: String): List<RegexScript> = emptyList()

    override suspend fun upsert(script: RegexScript) = Unit

    override suspend fun delete(id: String) = Unit
}

internal class FakeWorldBookRepository(
    seed: List<WorldBook> = emptyList(),
) : WorldBookRepository {

    override val globalWorldBooks = MutableStateFlow(seed)

    override suspend fun ensurePrivateBook(assistantId: String): String = ""

    override suspend fun getById(id: String): WorldBook? =
        globalWorldBooks.value.firstOrNull { it.id == id }

    override suspend fun getByIds(ids: List<String>): List<WorldBook> = emptyList()

    override suspend fun getPrivateForAssistant(assistantId: String): List<WorldBook> = emptyList()

    override suspend fun upsert(worldBook: WorldBook) = Unit

    override suspend fun delete(id: String) = Unit
}

internal class FakeRegexGroupRepository(
    seed: List<RegexGroup> = emptyList(),
) : RegexGroupRepository {

    override val groupsWithCount = MutableStateFlow(seed)

    override suspend fun getById(id: String): RegexGroup? =
        groupsWithCount.value.firstOrNull { it.id == id }

    override suspend fun create(name: String): String = ""

    override suspend fun rename(id: String, name: String) = Unit

    override suspend fun delete(id: String) = Unit
}
package com.mine.minechat.feature.assistant

import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.PresetRepository
import com.mine.minechat.core.domain.repository.ProviderRepository
import com.mine.minechat.core.domain.repository.RegexRepository
import com.mine.minechat.core.domain.repository.WorldBookRepository
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.RegexScript
import com.mine.minechat.core.model.TavernPreset
import com.mine.minechat.core.model.WorldBook
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * 布局冒烟测试用的仓库替身（只服务 `*LayoutTest`，与 VM 契约单测里的 fake 互不相干）。
 *
 * 布局测试的判断对象是「这棵树能不能被测量」，不涉及任何写路径 ⇒ 这里的实现一律**最笨的读写**：
 * 读给空集合 / 种子数据，写直接落内存。页面 mount 时 VM 的 `load()` 与 `stateIn` 会真的跑，
 * 所以 fake 不能是 `TODO()` 空壳，必须是「读得到、写不炸」的最小实现。
 *
 * 为什么不走 Koin：这些 Screen 的 `viewModel` 参数都有 `koinViewModel()` 默认值，但测试里
 * **直接传实例**更干脆——不起 DI 容器，页面就是纯函数 + 一个已载入的 VM。
 */

/** 助手仓库：内存表 + 响应式流（布局页靠 [assistants] 取首帧数据）。 */
internal class LayoutAssistantRepository(seed: List<Assistant> = emptyList()) : AssistantRepository {

    private val stored = seed.associateBy { it.id }.toMutableMap()

    override val assistants = MutableStateFlow(seed)

    override fun assistantsSnapshot(): List<Assistant> = assistants.value

    override suspend fun assistantsNow(): List<Assistant> = assistants.value

    override suspend fun getById(id: String): Assistant? = stored[id]

    override suspend fun upsert(assistant: Assistant) {
        stored[assistant.id] = assistant
        assistants.value = stored.values.toList()
    }

    override suspend fun delete(id: String) {
        stored.remove(id)
        assistants.value = stored.values.toList()
    }

    override suspend fun copy(id: String): Assistant? {
        val source = stored[id] ?: return null
        val copied = source.copy(id = "${source.id}-copy", name = "${source.name}（副本）")
        upsert(copied)
        return copied
    }
}

/** 模型仓库：恒空（胶囊走「未选择」分支，页面就覆盖到空值构造）。 */
internal class LayoutModelRepository : ModelRepository {
    override val models = MutableStateFlow<List<ModelInfo>>(emptyList())
    override fun modelsSnapshot(): List<ModelInfo> = emptyList()
    override suspend fun getById(id: String): ModelInfo? = null
    override suspend fun getByProvider(providerId: String): List<ModelInfo> = emptyList()
    override suspend fun upsert(model: ModelInfo) = Unit
    override suspend fun delete(id: String) = Unit
}

/** 提供商仓库：恒空（"当前生效协议"回落「未知」分支，思考页照常放行编辑）。 */
internal class LayoutProviderRepository : ProviderRepository {
    override val providers = MutableStateFlow<List<Provider>>(emptyList())
    override suspend fun getById(id: String): Provider? = null
    override suspend fun upsert(provider: Provider) = Unit
    override suspend fun delete(id: String) = Unit
    override suspend fun reorder(orderedIds: List<String>) = Unit
}

/** 预设仓库：恒空（绑定页三个气泡全落「未绑定」）。 */
internal class LayoutPresetRepository : PresetRepository {
    override val presets = MutableStateFlow<List<TavernPreset>>(emptyList())
    override suspend fun getById(id: String): TavernPreset? = null
    override suspend fun upsert(preset: TavernPreset) = Unit
    override suspend fun delete(id: String) = Unit
}

/** 世界书仓库：恒空。 */
internal class LayoutWorldBookRepository : WorldBookRepository {
    override val globalWorldBooks = MutableStateFlow<List<WorldBook>>(emptyList())
    override suspend fun ensurePrivateBook(assistantId: String): String = "book-$assistantId"
    override suspend fun getById(id: String): WorldBook? = null
    override suspend fun getByIds(ids: List<String>): List<WorldBook> = emptyList()
    override suspend fun getPrivateForAssistant(assistantId: String): List<WorldBook> = emptyList()
    override suspend fun upsert(worldBook: WorldBook) = Unit
    override suspend fun delete(id: String) = Unit
}

/** 正则仓库：恒空。 */
internal class LayoutRegexRepository : RegexRepository {
    override val globalScripts = MutableStateFlow<List<RegexScript>>(emptyList())
    override fun observeByOwner(assistantId: String) = MutableStateFlow<List<RegexScript>>(emptyList())
    override fun observeByPreset(presetId: String) = MutableStateFlow<List<RegexScript>>(emptyList())
    override fun observeByGroup(groupId: String) = MutableStateFlow<List<RegexScript>>(emptyList())
    override suspend fun getByPreset(presetId: String): List<RegexScript> = emptyList()
    override suspend fun getById(id: String): RegexScript? = null
    override suspend fun getByIds(ids: List<String>): List<RegexScript> = emptyList()
    override suspend fun getPrivateForAssistant(assistantId: String): List<RegexScript> = emptyList()
    override suspend fun upsert(script: RegexScript) = Unit
    override suspend fun delete(id: String) = Unit
}

/** 空值助手：只给必填五项，其余全默认（布局冒烟不造复杂数据，除非空数据会提前 return）。 */
internal fun layoutAssistant(
    id: String = "a1",
    alternateGreetings: List<String> = emptyList(),
): Assistant = Assistant(
    id = id,
    name = "测试助手",
    avatar = "",
    systemPrompt = "",
    modelId = "m1",
    alternateGreetings = alternateGreetings,
)

/**
 * 已载入 [seed] 的编辑 VM。
 *
 * 调用方须已 `Dispatchers.setMain(UnconfinedTestDispatcher())`：那样 `viewModelScope.launch`
 * 同步执行 ⇒ `load()` 在 setContent 之前就把助手放进状态，**首帧**即渲染主体布局
 * （不依赖 LaunchedEffect 的下一次重组，测试结果才稳定）。
 */
internal fun loadedEditViewModel(seed: Assistant): AssistantEditViewModel {
    val repo = LayoutAssistantRepository(listOf(seed))
    return AssistantEditViewModel(repo, LayoutModelRepository(), LayoutProviderRepository())
        .also { it.load(seed.id) }
}

/**
 * 未载入的编辑 VM（空态）：页面走 `assistant == null` 的空壳分支。
 *
 * 这条是真机首帧的常态（Room 还没发第一帧就已完成首次组合），也因此是
 * 「空内容 + `fillMaxSize`」类约束违反的高发分支，值得和满载态各钉一条。
 */
internal fun emptyEditViewModel(): AssistantEditViewModel =
    AssistantEditViewModel(LayoutAssistantRepository(), LayoutModelRepository(), LayoutProviderRepository())
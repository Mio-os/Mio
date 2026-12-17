package com.mine.mio.feature.preset

import com.mine.mio.core.designsystem.component.AppSnackbarNotice
import com.mine.mio.core.designsystem.component.AppSnackbarType
import com.mine.mio.core.domain.prompt.preset.DefaultPresetFactory
import com.mine.mio.core.domain.repository.PresetRepository
import com.mine.mio.core.model.PresetEntry
import com.mine.mio.core.model.TavernPreset
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

// PresetViewModel 契约单测：新建播种 / ST 导入回落与正则联动 / 复制 / 导出文件名回调
@OptIn(ExperimentalCoroutinesApi::class)
class PresetViewModelTest {

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    // 预设仓库 fake：头表流 + getById 整组聚合；upsert 记录且落库即回流
    private class FakePresetRepository : PresetRepository {
        private val byId = mutableMapOf<String, TavernPreset>()
        val stored = MutableStateFlow<List<TavernPreset>>(emptyList())
        val upserts = mutableListOf<TavernPreset>()
        var error: Throwable? = null
        override val presets: Flow<List<TavernPreset>> get() = stored
        override suspend fun getById(id: String): TavernPreset? {
            error?.let { throw it }
            return byId[id]
        }
        override suspend fun upsert(preset: TavernPreset) {
            error?.let { throw it }
            upserts += preset
            byId[preset.id] = preset
            stored.value = stored.value.filterNot { it.id == preset.id } + preset.copy(entries = emptyList())
        }
        override suspend fun delete(id: String) {
            error?.let { throw it }
            byId.remove(id)
        }

        fun seed(preset: TavernPreset) {
            byId[preset.id] = preset
            stored.value = stored.value + preset.copy(entries = emptyList())
        }
    }

    private fun entry(index: Int, identifier: String) =
        PresetEntry(entryIndex = index, identifier = identifier, name = identifier)

    private fun kotlinx.coroutines.test.TestScope.subscribe(vararg vms: PresetViewModel) = vms.forEach { vm ->
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.toList(mutableListOf()) }
    }

    @Test
    fun `新建空白名回落默认名并按默认结构播种13项`() = runTest {
        val repo = FakePresetRepository()
        val vm = PresetViewModel(repo)
        subscribe(vm)
        vm.onCreate("   ")
        val saved = repo.upserts.single()
        assertEquals("新建预设", saved.name, "空白名回落「新建预设」")
        assertNotEquals(DefaultPresetFactory.DEFAULT_PRESET_ID, saved.id, "新建必须换新 id，不得撞内置默认预设的全零 id")
        assertEquals(13, saved.entries.size, "默认结构 = 13 项全显式可视化条目")
        assertEquals(DefaultPresetFactory.DEFAULT_ORDER, saved.entries.map { it.identifier }, "13 项按 DEFAULT_ORDER 顺序播种")
        assertTrue(saved.entries.all { it.systemPrompt }, "默认 13 项全部走系统提示词通道")
        assertEquals(
            listOf("genUi", "pluginDev"),
            saved.entries.filterNot { it.enabled }.map { it.identifier },
            "仅 genUi 与 pluginDev 默认停用",
        )
    }

    @Test
    fun `导入非对象根失败回调且仓库零写入`() = runTest {
        val repo = FakePresetRepository()
        val vm = PresetViewModel(repo)
        subscribe(vm)
        val results = mutableListOf<Boolean>()
        vm.onImport(Json.parseToJsonElement("[]"), null) { results += it }
        assertEquals(listOf(false), results, "非对象根在 jsonObject 处抛、经 runCatching 转 onResult(false)，不崩协程")
        assertTrue(repo.upserts.isEmpty(), "映射失败预设零写入（throw 先于任何落库）")
    }

    @Test
    fun `导入根无名回落文件名且忽略预设内嵌正则扩展`() = runTest {
        val stPresetJson = """
            {
              "prompts": [
                { "identifier": "main", "name": "Main Prompt", "content": "Write the reply.", "system_prompt": true },
                { "identifier": "chatHistory", "name": "Chat History", "marker": true },
                { "identifier": "censor", "name": "Censor", "content": "stay sfw" }
              ],
              "prompt_order": [
                { "character_id": 100001, "order": [
                  { "identifier": "main", "enabled": true },
                  { "identifier": "chatHistory", "enabled": true }
                ] }
              ],
              "extensions": {
                "regex_scripts": [
                  { "scriptName": "删除思考", "findRegex": "/<think>[\\s\\S]*?</think>/g", "replaceString": "", "placement": [2] }
                ]
              }
            }
        """.trimIndent()
        val repo = FakePresetRepository()
        val vm = PresetViewModel(repo)
        subscribe(vm)
        val results = mutableListOf<Boolean>()
        vm.onImport(Json.parseToJsonElement(stPresetJson), "浴室.json") { results += it }
        assertEquals(listOf(true), results)
        val preset = repo.upserts.single()
        assertEquals("浴室", preset.name)
        assertEquals(listOf("main", "chatHistory", "censor"), preset.entries.map { it.identifier })
        assertFalse(preset.entries.last().mounted)
    }

    @Test
    fun `复制预设整组换id明细随行`() = runTest {
        val repo = FakePresetRepository().apply {
            seed(TavernPreset(id = "p1", name = "X", entries = listOf(entry(0, "e0"), entry(1, "e1"))))
        }
        val vm = PresetViewModel(repo)
        subscribe(vm)
        vm.onCopy("p1")
        val saved = repo.upserts.single()
        assertEquals("X (副本)", saved.name)
        assertNotEquals("p1", saved.id)
        assertEquals(listOf("e0", "e1"), saved.entries.map { it.identifier })
    }

    @Test
    fun `复制或导出不存在id早退零写入不回调`() = runTest {
        val repo = FakePresetRepository()
        val vm = PresetViewModel(repo)
        subscribe(vm)
        vm.onCopy("ghost")
        var ready: String? = null
        vm.onExport("ghost") { ready = it }
        assertTrue(repo.upserts.isEmpty())
        assertNull(ready)
    }

    @Test
    fun `导出回调文件名为预设名加json后缀`() = runTest {
        val repo = FakePresetRepository().apply {
            seed(TavernPreset(id = "p1", name = "X", entries = listOf(entry(0, "e0"))))
        }
        val vm = PresetViewModel(repo)
        subscribe(vm)
        var ready: String? = null
        vm.onExport("p1") { ready = it }
        assertEquals("X.json", ready)
    }

    @Test
    fun `新建复制导出删除遇服务端异常受控弹错不崩溃`() = runTest {
        val repo = FakePresetRepository().apply { error = IOException("服务端拒绝请求") }
        val vm = PresetViewModel(repo)
        val notices = mutableListOf<AppSnackbarNotice>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.events.collect { notices += it } }

        vm.onCreate("测试")
        vm.onCopy("p1")
        var exportCalled = false
        vm.onExport("p1") { exportCalled = true }
        vm.onDelete("p1")

        assertFalse(exportCalled)
        assertEquals(4, notices.size)
        assertTrue(notices.all { it.type == AppSnackbarType.Error && it.message == "服务端拒绝请求" })
    }
}

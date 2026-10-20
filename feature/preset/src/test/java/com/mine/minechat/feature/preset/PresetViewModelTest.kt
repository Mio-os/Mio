package com.mine.minechat.feature.preset

import com.mine.minechat.core.domain.prompt.preset.DefaultPresetFactory
import com.mine.minechat.core.domain.repository.PresetRepository
import com.mine.minechat.core.domain.repository.RegexRepository
import com.mine.minechat.core.model.PresetEntry
import com.mine.minechat.core.model.RegexScope
import com.mine.minechat.core.model.RegexScript
import com.mine.minechat.core.model.TavernPreset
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

/**
 * [PresetViewModel] 契约单测（纯 JVM，两仓库全 fake；DefaultPresetFactory /
 * StPresetMapper / StRegexMapper / StPresetExporter 为真实现不 fake）：
 * 新建默认播种 / ST JSON 导入三级回落与内置正则联动 / 复制整组换 id / 导出文件名回调。
 * 脚手架：Main 落 UnconfinedTestDispatcher（viewModelScope 即时执行）；
 * uiState 是 WhileSubscribed stateIn——断言前用 backgroundScope 订阅打开上游。
 */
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

    /** 预设仓库 fake：头表流（仅头）+ getById 整组聚合；upsert 记录且落库即回流（真仓库同语义）。 */
    private class FakePresetRepository : PresetRepository {
        private val byId = mutableMapOf<String, TavernPreset>()
        val stored = MutableStateFlow<List<TavernPreset>>(emptyList())
        val upserts = mutableListOf<TavernPreset>()
        override val presets: Flow<List<TavernPreset>> get() = stored
        override suspend fun getById(id: String): TavernPreset? = byId[id]
        override suspend fun upsert(preset: TavernPreset) {
            upserts += preset
            byId[preset.id] = preset
            stored.value = stored.value.filterNot { it.id == preset.id } + preset.copy(entries = emptyList())
        }
        override suspend fun delete(id: String) {
            TODO()
        }

        fun seed(preset: TavernPreset) {
            byId[preset.id] = preset
            stored.value = stored.value + preset.copy(entries = emptyList())
        }
    }

    /** 正则仓库 fake：只实现列表页用到的 getByPreset / upsert；upsert 落库即归属回流。 */
    private class FakeRegexRepository : RegexRepository {
        private val byPreset = mutableMapOf<String, List<RegexScript>>()
        val upserts = mutableListOf<RegexScript>()
        override val globalScripts: Flow<List<RegexScript>> get() = TODO()
        override fun observeByOwner(assistantId: String): Flow<List<RegexScript>> = TODO()
        override fun observeByPreset(presetId: String): Flow<List<RegexScript>> = TODO()
        override fun observeByGroup(groupId: String): Flow<List<RegexScript>> = TODO()
        override suspend fun getByPreset(presetId: String): List<RegexScript> = byPreset[presetId].orEmpty()
        override suspend fun getById(id: String): RegexScript? = TODO()
        override suspend fun getByIds(ids: List<String>): List<RegexScript> = TODO()
        override suspend fun getPrivateForAssistant(assistantId: String): List<RegexScript> = TODO()
        override suspend fun upsert(script: RegexScript) {
            upserts += script
            val key = script.presetId ?: return
            byPreset[key] = byPreset[key].orEmpty() + script
        }
        override suspend fun delete(id: String) {
            TODO()
        }

        fun seedPreset(presetId: String, scripts: List<RegexScript>) {
            byPreset[presetId] = scripts.toList()
        }
    }

    private fun script(id: String, presetId: String) = RegexScript(
        id = id,
        name = "R-$id",
        presetId = presetId,
        scope = RegexScope.PRESET,
        findRegex = "f-$id",
    )

    private fun entry(index: Int, identifier: String) =
        PresetEntry(entryIndex = index, identifier = identifier, name = identifier)

    /** 打开 WhileSubscribed 订阅（stateIn 无订阅者时 uiState.value 停在初值）。 */
    private fun kotlinx.coroutines.test.TestScope.subscribe(vararg vms: PresetViewModel) = vms.forEach { vm ->
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.toList(mutableListOf()) }
    }

    @Test
    fun `新建空白名回落默认名并按默认结构播种12项`() = runTest {
        val repo = FakePresetRepository()
        val vm = PresetViewModel(repo, FakeRegexRepository())
        subscribe(vm)
        vm.onCreate("   ")
        val saved = repo.upserts.single()
        assertEquals("新建预设", saved.name, "空白名回落「新建预设」（对齐 MR）")
        assertNotEquals(DefaultPresetFactory.DEFAULT_PRESET_ID, saved.id, "新建必须换新 id，不得撞内置默认预设的全零 id")
        assertEquals(12, saved.entries.size, "默认结构 = 12 项（MR 数据为准，非方案文档笔误的 14 项）")
        assertEquals(DefaultPresetFactory.DEFAULT_ORDER, saved.entries.map { it.identifier }, "12 项按 DEFAULT_ORDER 顺序播种")
        assertTrue(saved.entries.all { it.systemPrompt }, "默认 12 项全部走系统提示词通道")
        assertEquals(
            listOf("enhanceDefinitions"),
            saved.entries.filterNot { it.enabled }.map { it.identifier },
            "仅 enhanceDefinitions 默认停用（其余 11 项启用）",
        )
    }

    @Test
    fun `导入非对象根失败回调且两仓库零写入`() = runTest {
        val repo = FakePresetRepository()
        val regex = FakeRegexRepository()
        val vm = PresetViewModel(repo, regex)
        subscribe(vm)
        val results = mutableListOf<Boolean>()
        vm.onImport(Json.parseToJsonElement("[]"), null) { results += it }
        assertEquals(listOf(false), results, "非对象根在 jsonObject 处抛、经 runCatching 转 onResult(false)，不崩协程")
        assertTrue(repo.upserts.isEmpty(), "映射失败预设零写入（throw 先于任何落库）")
        assertTrue(regex.upserts.isEmpty(), "映射失败正则零写入")
    }

    @Test
    fun `导入根无名回落文件名并整组联动内置正则`() = runTest {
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
                  { "scriptName": "删除思考", "findRegex": "/<think>[\\s\\S]*?</think>/g", "replaceString": "", "placement": [2] },
                  { "scriptName": "强调括号", "findRegex": "a(b+)", "replaceString": "*$1*", "placement": [1, 2], "markdownOnly": true }
                ]
              }
            }
        """.trimIndent()
        val repo = FakePresetRepository()
        val regex = FakeRegexRepository()
        val vm = PresetViewModel(repo, regex)
        subscribe(vm)
        val results = mutableListOf<Boolean>()
        vm.onImport(Json.parseToJsonElement(stPresetJson), "浴室.json") { results += it }
        assertEquals(listOf(true), results)
        val preset = repo.upserts.single()
        assertEquals("浴室", preset.name, "根无 name → 文件基名（ST 原生导出文件不内嵌根 name，名字在文件名里）")
        assertEquals(listOf("main", "chatHistory", "censor"), preset.entries.map { it.identifier }, "挂载项按 prompt_order，仓库独有项殿后")
        assertFalse(preset.entries.last().mounted, "不在选中顺序里的仓库项落未挂载区")
        assertEquals(2, regex.upserts.size, "extensions.regex_scripts 逐条落为 preset_id 行")
        assertTrue(regex.upserts.all { it.scope == RegexScope.PRESET }, "预设内置正则 scope=PRESET（随预设生灭）")
        assertTrue(regex.upserts.all { it.presetId == preset.id }, "外键指向本次新签的预设 id")
        assertEquals(listOf("删除思考", "强调括号"), regex.upserts.map { it.name })
    }

    @Test
    fun `复制预设整组换id且内置正则逐条新id随行`() = runTest {
        val repo = FakePresetRepository().apply {
            seed(TavernPreset(id = "p1", name = "X", entries = listOf(entry(0, "e0"), entry(1, "e1"))))
        }
        val regex = FakeRegexRepository().apply {
            seedPreset("p1", listOf(script("r1", "p1"), script("r2", "p1")))
        }
        val vm = PresetViewModel(repo, regex)
        subscribe(vm)
        vm.onCopy("p1")
        val saved = repo.upserts.single()
        assertEquals("X (副本)", saved.name, "复制名加「 (副本)」后缀（对齐 MR）")
        assertNotEquals("p1", saved.id, "副本换新 id")
        assertEquals(listOf("e0", "e1"), saved.entries.map { it.identifier }, "明细整组随行")
        assertEquals(2, regex.upserts.size)
        assertTrue(regex.upserts.all { it.presetId == saved.id }, "副本正则外键指向新预设 id")
        assertTrue(regex.upserts.map { it.id }.none { it == "r1" || it == "r2" }, "逐条新发脚本 id（旧 id 不带入避免撞库）")
        assertEquals(listOf("R-r1", "R-r2"), regex.upserts.map { it.name }, "其余字段照搬源脚本")
    }

    @Test
    fun `复制或导出不存在id早退零写入不回调`() = runTest {
        val repo = FakePresetRepository()
        val regex = FakeRegexRepository()
        val vm = PresetViewModel(repo, regex)
        subscribe(vm)
        vm.onCopy("ghost")
        var ready: String? = null
        vm.onExport("ghost") { ready = it }
        assertTrue(repo.upserts.isEmpty(), "不存在 id 复制早退零落库")
        assertTrue(regex.upserts.isEmpty(), "不存在 id 复制不联动正则")
        assertNull(ready, "不存在 id 导出早退：不回调 onReady（不拉起 SAF 选择器）")
    }

    @Test
    fun `导出回调文件名为预设名加json后缀`() = runTest {
        val repo = FakePresetRepository().apply {
            seed(TavernPreset(id = "p1", name = "X", entries = listOf(entry(0, "e0"))))
        }
        val regex = FakeRegexRepository().apply { seedPreset("p1", listOf(script("r1", "p1"))) }
        val vm = PresetViewModel(repo, regex)
        subscribe(vm)
        var ready: String? = null
        vm.onExport("p1") { ready = it }
        assertEquals("X.json", ready, "文件名 = 预设名 + .json（SAF CreateDocument 的建议名）")
    }
}

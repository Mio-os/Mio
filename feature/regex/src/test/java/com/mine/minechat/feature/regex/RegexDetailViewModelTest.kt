package com.mine.minechat.feature.regex

import com.mine.minechat.core.domain.repository.RegexRepository
import com.mine.minechat.core.model.RegexPlacement
import com.mine.minechat.core.model.RegexScope
import com.mine.minechat.core.model.RegexScript
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertDoesNotThrow
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.util.UUID

/**
 * [RegexDetailViewModel] 契约单测（纯 JVM，仓库全 fake）：
 * load 新建/已删两态、新建守卫（全空白跳过 + 名称 trim）、scope 随 owner 且 id 铸新 UUID、
 * trimStrings 按行清洗与 placement 按 code 升序落库、深度文本解析（非数字/空串 → null）、
 * 编辑模式 old.copy 保留归属四键（getById null 零落库）。
 * uiState 是 asStateFlow 直读（无 WhileSubscribed，免订阅）。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class RegexDetailViewModelTest {

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private class FakeRegexRepository : RegexRepository {
        override val globalScripts = MutableStateFlow<List<RegexScript>>(emptyList())
        val stored = mutableMapOf<String, RegexScript>()
        val upserts = mutableListOf<RegexScript>()
        override fun observeByOwner(assistantId: String): Flow<List<RegexScript>> = MutableStateFlow(emptyList<RegexScript>())
        override fun observeByPreset(presetId: String): Flow<List<RegexScript>> = MutableStateFlow(emptyList<RegexScript>())
        override fun observeByGroup(groupId: String): Flow<List<RegexScript>> = MutableStateFlow(emptyList<RegexScript>())
        override suspend fun getByPreset(presetId: String): List<RegexScript> = TODO()
        override suspend fun getById(id: String): RegexScript? = stored[id]
        override suspend fun getByIds(ids: List<String>): List<RegexScript> = TODO()
        override suspend fun getPrivateForAssistant(assistantId: String): List<RegexScript> = TODO()
        override suspend fun upsert(script: RegexScript) {
            upserts += script
            stored[script.id] = script
        }
        override suspend fun delete(id: String) { stored.remove(id) }
    }

    @Test
    fun `load新建与已删两态`() = runTest {
        val vm = RegexDetailViewModel(FakeRegexRepository())
        vm.load(scriptId = "", ownerAssistantId = null)
        val created = vm.uiState.value
        assertTrue(created.loaded, "新建模式空草稿直接就绪")
        assertTrue(created.isCreateMode)
        assertFalse(created.exists)
        vm.load("ghost", null)
        val deleted = vm.uiState.value
        assertTrue(deleted.loaded, "查无此脚本也置 loaded（空态提示）")
        assertFalse(deleted.exists)
    }

    @Test
    fun `新建全空白跳过落库仅正则非空也落库`() = runTest {
        val repo = FakeRegexRepository()
        val vm = RegexDetailViewModel(repo)
        vm.load("", null)
        vm.save()
        assertTrue(repo.upserts.isEmpty(), "名称与查找正则全空白不产垃圾脚本")
        vm.onNameChange("   ")
        vm.onFindRegexChange("x+")
        vm.save()
        assertEquals("", repo.upserts.single().name, "仅 findRegex 非空即满足 canSave，空白名 trim 成空串仍落库")
        vm.onNameChange("  脚本甲  ")
        vm.save()
        assertEquals("脚本甲", repo.upserts[1].name, "名称按 trim 落库")
        assertEquals("x+", repo.upserts[1].findRegex)
    }

    @Test
    fun `新建scope随owner且id铸新UUID`() = runTest {
        val repo = FakeRegexRepository()
        val vm = RegexDetailViewModel(repo)
        vm.load("", ownerAssistantId = null)
        vm.onFindRegexChange("f")
        vm.save()
        val global = repo.upserts.single()
        assertEquals(RegexScope.GLOBAL, global.scope, "owner 为 null 建为全局脚本")
        assertNull(global.ownerAssistantId)
        assertDoesNotThrow { UUID.fromString(global.id) }
        val scopedVm = RegexDetailViewModel(repo)
        scopedVm.load("", "a1")
        scopedVm.onFindRegexChange("f")
        scopedVm.save()
        val scoped = repo.upserts[1]
        assertEquals(RegexScope.SCOPED, scoped.scope, "owner 非空建为助手私有")
        assertEquals("a1", scoped.ownerAssistantId)
        assertDoesNotThrow { UUID.fromString(scoped.id) }
        assertFalse(scoped.id == global.id, "两次新建各铸新 UUID 不复用")
    }

    @Test
    fun `trimStrings按行清洗placement按code升序`() = runTest {
        val repo = FakeRegexRepository()
        val vm = RegexDetailViewModel(repo)
        vm.load("", null)
        vm.onTrimStringsTextChange("a\n\n b \n")
        vm.onTogglePlacement(RegexPlacement.REASONING) // 乱序点选：6 → 1 → 2
        vm.onTogglePlacement(RegexPlacement.USER_INPUT)
        vm.onTogglePlacement(RegexPlacement.AI_OUTPUT)
        vm.onFindRegexChange("f") // canSave 守卫：findRegex 空则 save 早退零落库
        vm.save()
        val saved = repo.upserts.single()
        assertEquals(listOf("a", "b"), saved.trimStrings, "按行拆分 + 行内去空白 + 滤空行")
        assertEquals(
            listOf(RegexPlacement.USER_INPUT, RegexPlacement.AI_OUTPUT, RegexPlacement.REASONING),
            saved.placement,
            "落库按 code 升序（1,2,6），与点选顺序无关",
        )
    }

    @Test
    fun `深度文本非数字与空白落null数字落值`() = runTest {
        val repo = FakeRegexRepository()
        val vm = RegexDetailViewModel(repo)
        vm.load("", null)
        vm.onFindRegexChange("f")
        vm.onMinDepthTextChange("abc")
        vm.onMaxDepthTextChange("abc")
        vm.save()
        assertNull(repo.upserts[0].minDepth, "非数字解析失败 = 不限")
        assertNull(repo.upserts[0].maxDepth)
        vm.onMinDepthTextChange("")
        vm.onMaxDepthTextChange("")
        vm.save()
        assertNull(repo.upserts[1].minDepth, "空串 = 不限")
        assertNull(repo.upserts[1].maxDepth)
        vm.onMinDepthTextChange("7")
        vm.onMaxDepthTextChange("9")
        vm.save()
        assertEquals(7, repo.upserts[2].minDepth)
        assertEquals(9, repo.upserts[2].maxDepth)
    }

    @Test
    fun `编辑模式按old复制保留归属查无脚本不落库`() = runTest {
        val repo = FakeRegexRepository().apply {
            stored["s1"] = RegexScript(
                id = "s1", name = "旧名", ownerAssistantId = "a1", presetId = "p1",
                groupId = "g1", scope = RegexScope.SCOPED, findRegex = "old",
                replaceString = "r", disabled = true,
            )
        }
        val vm = RegexDetailViewModel(repo)
        vm.load(scriptId = "s1", ownerAssistantId = null) // 编辑模式以脚本本身归属为准
        vm.onNameChange("新名")
        vm.onFindRegexChange("new")
        vm.save()
        val saved = repo.upserts.single()
        assertEquals("s1", saved.id, "编辑按 id 覆盖不铸新行")
        assertEquals("新名", saved.name)
        assertEquals("new", saved.findRegex)
        assertEquals("a1", saved.ownerAssistantId, "old.copy 保留归属四键不丢")
        assertEquals("p1", saved.presetId)
        assertEquals("g1", saved.groupId)
        assertEquals(RegexScope.SCOPED, saved.scope)
        assertTrue(saved.disabled, "表单未覆盖的字段原样保留")
        repo.stored.remove("s1") // 并发删除
        vm.onNameChange("又一次")
        vm.save()
        assertEquals(1, repo.upserts.size, "getById null 早退零落库")
    }
}

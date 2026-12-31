package com.mine.mio.feature.regex

import com.mine.mio.core.designsystem.component.AppSnackbarNotice
import com.mine.mio.core.designsystem.component.AppSnackbarType
import com.mine.mio.core.domain.repository.RegexRepository
import com.mine.mio.core.model.RegexPlacement
import com.mine.mio.core.model.RegexScope
import com.mine.mio.core.model.RegexScript
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertDoesNotThrow
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

// RegexDetailViewModel 契约与 BUG-0036 回归单测：新建草稿落库/防重、正则前置校验、非法语法拦截、服务端异常兜底。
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
        var getByIdError: Throwable? = null
        var upsertError: Throwable? = null
        override fun observeByOwner(assistantId: String): Flow<List<RegexScript>> = MutableStateFlow(emptyList<RegexScript>())
        override fun observeByGroup(groupId: String): Flow<List<RegexScript>> = MutableStateFlow(emptyList<RegexScript>())
        override suspend fun getById(id: String): RegexScript? {
            getByIdError?.let { throw it }
            return stored[id]
        }
        override suspend fun getByIds(ids: List<String>): List<RegexScript> = TODO()
        override suspend fun getPrivateForAssistant(assistantId: String): List<RegexScript> = TODO()
        override suspend fun upsert(script: RegexScript) {
            upsertError?.let { throw it }
            upserts += script
            stored[script.id] = script
        }
        override suspend fun delete(id: String) { stored.remove(id) }
    }

    private fun kotlinx.coroutines.test.TestScope.collectEvents(vm: RegexDetailViewModel): MutableList<AppSnackbarNotice> {
        val notices = mutableListOf<AppSnackbarNotice>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.events.collect { notices += it } }
        return notices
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
    fun `新建全空白跳过落库并放行返回，仅填名缺正则拦截不落库`() = runTest {
        val repo = FakeRegexRepository()
        val vm = RegexDetailViewModel(repo)
        val notices = collectEvents(vm)
        vm.load("", null)
        assertTrue(vm.save(), "名称与查找正则全空白不产垃圾脚本，允许直接返回")
        assertTrue(repo.upserts.isEmpty())

        vm.load("", ownerAssistantId = null, groupId = "g1", initialName = "测试脚本")
        assertFalse(vm.save(), "新建脚本草稿缺查找正则必被前置拦截并返回 false")
        assertTrue(repo.upserts.isEmpty(), "空 findRegex 绝不请求服务端 upsert")
        assertEquals("查找正则不能为空", vm.uiState.value.findRegexError)
        assertEquals(AppSnackbarType.Error, notices.last().type)

        vm.onFindRegexChange("/<think>.*?<\\/think>/gi")
        assertNull(vm.uiState.value.findRegexError, "输入合法正则后内联错误即时清除")
        assertTrue(vm.save(), "补全合法正则后一次落库成功")
        val saved = repo.upserts.single()
        assertEquals("测试脚本", saved.name)
        assertEquals("g1", saved.groupId)
        assertEquals("/<think>.*?<\\/think>/gi", saved.findRegex)
        assertFalse(vm.uiState.value.isCreateMode, "首次落库后切换为已存在态防重复建新脚本")
    }

    @Test
    fun `非法正则与空白名均在前置拦截不落库且不崩溃`() = runTest {
        val repo = FakeRegexRepository().apply {
            stored["s1"] = RegexScript(
                id = "s1",
                name = "旧脚本",
                findRegex = "old+",
            )
        }
        val vm = RegexDetailViewModel(repo)
        val notices = collectEvents(vm)
        vm.load("s1", null)

        // 反例 1：输入未闭合字符类 `[unclosed`（BUG-0036 实测崩溃路径）
        vm.onFindRegexChange("[unclosed")
        assertNotNull(vm.uiState.value.findRegexError, "编辑非法正则即刻显示内联语法错误")
        assertTrue(vm.uiState.value.findRegexError!!.contains("正则表达式语法错误"))
        assertFalse(vm.save(), "非法正则保存返回 false，阻止自动返回且不调用 upsert")
        assertTrue(repo.upserts.isEmpty())
        assertEquals(AppSnackbarType.Error, notices.last().type)

        // 反例 2：清空查找正则
        vm.onFindRegexChange("")
        assertFalse(vm.save(), "空 findRegex 被前置拦下")
        assertEquals("查找正则不能为空", vm.uiState.value.findRegexError)
        assertTrue(repo.upserts.isEmpty())

        // 反例 3：非法正则修饰符
        vm.onFindRegexChange("/abc/z")
        assertNotNull(vm.uiState.value.findRegexError)
        assertFalse(vm.save())
        assertTrue(repo.upserts.isEmpty())

        // 反例 4：空白脚本名 + 合法正则
        vm.onFindRegexChange("valid+")
        vm.onNameChange("   ")
        assertFalse(vm.save(), "空白名称与 Rust 服务端同口径拦截")
        assertEquals("请填写显示正则名称", vm.uiState.value.nameError)
        assertNull(vm.uiState.value.findRegexError)
        assertTrue(repo.upserts.isEmpty())

        // 正例：修复名称与正则后落库成功
        vm.onNameChange("  修好的脚本  ")
        assertTrue(vm.save())
        assertEquals("修好的脚本", repo.upserts.single().name)
        assertEquals("valid+", repo.upserts.single().findRegex)
        assertNull(vm.uiState.value.nameError)
        assertNull(vm.uiState.value.findRegexError)
    }

    @Test
    fun `服务端upsert或load抛异常受控回显不崩溃且不放行返回`() = runTest {
        val repo = FakeRegexRepository().apply {
            stored["s1"] = RegexScript(id = "s1", name = "脚本一", findRegex = "a+")
            upsertError = IOException("正则表达式语法错误：服务端拒绝")
        }
        val vm = RegexDetailViewModel(repo)
        val notices = collectEvents(vm)
        vm.load("s1", null)

        assertFalse(vm.save(), "服务端拒收时返回 false，留在编辑页展示错误不崩溃")
        assertFalse(vm.uiState.value.saving, "异常后 saving 复位，按钮可再次操作")
        assertEquals("正则表达式语法错误：服务端拒绝", vm.uiState.value.errorMessage)
        assertEquals("正则表达式语法错误：服务端拒绝", vm.uiState.value.findRegexError)
        assertEquals(AppSnackbarType.Error, notices.last().type)

        // 通用非正则异常
        repo.upsertError = IllegalStateException("网络连接中断")
        vm.onFindRegexChange("b+")
        assertFalse(vm.save())
        assertEquals("网络连接中断", vm.uiState.value.errorMessage)
        assertNull(vm.uiState.value.findRegexError)

        // load 异常亦不崩
        repo.getByIdError = IOException("读取超时")
        val loadVm = RegexDetailViewModel(repo)
        val loadNotices = collectEvents(loadVm)
        loadVm.load("s1", null)
        assertTrue(loadVm.uiState.value.loaded)
        assertEquals("读取超时", loadVm.uiState.value.errorMessage)
        assertEquals("读取超时", loadNotices.last().message)
    }

    @Test
    fun `新建scope随owner且id铸新UUID`() = runTest {
        val repo = FakeRegexRepository()
        val vm = RegexDetailViewModel(repo)
        vm.load("", ownerAssistantId = null, groupId = "g1", initialName = "全局脚本")
        vm.onFindRegexChange("f")
        assertTrue(vm.save())
        val global = repo.upserts.single()
        assertEquals(RegexScope.GLOBAL, global.scope, "owner 为 null 建为全局脚本")
        assertNull(global.ownerAssistantId)
        assertEquals("g1", global.groupId)
        assertDoesNotThrow { UUID.fromString(global.id) }

        val scopedVm = RegexDetailViewModel(repo)
        scopedVm.load("", "a1", initialName = "助手脚本")
        scopedVm.onFindRegexChange("f")
        assertTrue(scopedVm.save())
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
        vm.load("", null, initialName = "清洗脚本")
        vm.onTrimStringsTextChange("a\n\n b \n")
        vm.onTogglePlacement(RegexPlacement.REASONING) // 乱序点选：6 → 1 → 2
        vm.onTogglePlacement(RegexPlacement.USER_INPUT)
        vm.onTogglePlacement(RegexPlacement.AI_OUTPUT)
        vm.onFindRegexChange("f")
        assertTrue(vm.save())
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
        vm.load("", null, initialName = "深度脚本")
        vm.onFindRegexChange("f")
        vm.onMinDepthTextChange("abc")
        vm.onMaxDepthTextChange("abc")
        assertTrue(vm.save())
        assertNull(repo.upserts[0].minDepth, "非数字解析失败 = 不限")
        assertNull(repo.upserts[0].maxDepth)
        vm.onMinDepthTextChange("")
        vm.onMaxDepthTextChange("")
        assertTrue(vm.save())
        assertNull(repo.upserts[1].minDepth, "空串 = 不限")
        assertNull(repo.upserts[1].maxDepth)
        vm.onMinDepthTextChange("7")
        vm.onMaxDepthTextChange("9")
        assertTrue(vm.save())
        assertEquals(7, repo.upserts[2].minDepth)
        assertEquals(9, repo.upserts[2].maxDepth)
    }

    @Test
    fun `编辑模式按old复制保留归属查无脚本不落库`() = runTest {
        val repo = FakeRegexRepository().apply {
            stored["s1"] = RegexScript(
                id = "s1",
                name = "旧名",
                ownerAssistantId = "a1",
                groupId = "g1",
                scope = RegexScope.SCOPED,
                findRegex = "old",
                replaceString = "r",
                disabled = true,
            )
        }
        val vm = RegexDetailViewModel(repo)
        vm.load(scriptId = "s1", ownerAssistantId = null) // 编辑模式以脚本本身归属为准
        vm.onNameChange("新名")
        vm.onFindRegexChange("new")
        assertTrue(vm.save())
        val saved = repo.upserts.single()
        assertEquals("s1", saved.id, "编辑按 id 覆盖不铸新行")
        assertEquals("新名", saved.name)
        assertEquals("new", saved.findRegex)
        assertEquals("a1", saved.ownerAssistantId, "old.copy 保留归属键不丢")
        assertEquals("g1", saved.groupId)
        assertEquals(RegexScope.SCOPED, saved.scope)
        assertTrue(saved.disabled, "表单未覆盖的字段原样保留")
        repo.stored.remove("s1") // 并发删除
        vm.onNameChange("又一次")
        assertTrue(vm.save())
        assertEquals(1, repo.upserts.size, "getById null 早退零落库")
    }
}

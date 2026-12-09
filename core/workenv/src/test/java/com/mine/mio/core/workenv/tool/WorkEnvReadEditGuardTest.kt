package com.mine.mio.core.workenv.tool

import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.SelectionStore
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.StartupSnapshot
import com.mine.mio.core.workenv.env.HostWorkEnvFactory
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

// 验证 workenv_read_file 统一行号、workenv_edit_file diff 预览、以及会话级 mtime 防覆盖写守卫。
class WorkEnvReadEditGuardTest {

    @Test
    fun `read_file 整读带行号且空文件返回空串，edit_file 返回行号与 diff 预览并支持连续编辑`(@TempDir temp: File) = runBlocking {
        val env = setupTools(temp)
        val writeRes = env.call(
            env.write,
            buildJsonObject { put("path", "sample.kt"); put("content", "fun main() {\n    val v = 1\n}\n") },
            "s1",
        )
        assertFalse(writeRes.isError, writeRes.text)

        val readRes = env.call(env.read, buildJsonObject { put("path", "sample.kt") }, "s1")
        assertFalse(readRes.isError, readRes.text)
        assertEquals(
            "     1  fun main() {\n     2      val v = 1\n     3  }\n（共 3 行）",
            readRes.text,
        )

        // 空文件保持返回空串
        env.call(env.write, buildJsonObject { put("path", "empty.txt"); put("content", "") }, "s1")
        val emptyRead = env.call(env.read, buildJsonObject { put("path", "empty.txt") }, "s1")
        assertFalse(emptyRead.isError, emptyRead.text)
        assertEquals("", emptyRead.text)

        // 连续两次 edit_file：均应成功且带起始行号与 diff 预览
        val edit1 = env.call(
            env.edit,
            buildJsonObject {
                put("path", "sample.kt")
                put("old_text", "val v = 1")
                put("new_text", "val v = 2")
            },
            "s1",
        )
        assertFalse(edit1.isError, edit1.text)
        assertTrue(edit1.text.contains("起始行 L2"), edit1.text)
        assertTrue(edit1.text.contains("-     val v = 1"), edit1.text)
        assertTrue(edit1.text.contains("+     val v = 2"), edit1.text)

        val edit2 = env.call(
            env.edit,
            buildJsonObject {
                put("path", "sample.kt")
                put("old_text", "val v = 2")
                put("new_text", "val v = 3")
            },
            "s1",
        )
        assertFalse(edit2.isError, edit2.text)
        assertTrue(edit2.text.contains("+     val v = 3"), edit2.text)
    }

    @Test
    fun `读后文件被外部修改时拒绝 edit、write、apply_patch，重读后放行且按会话隔离`(@TempDir temp: File) = runBlocking {
        val env = setupTools(temp)
        val diskFile = File(env.workspaceDir, "guarded.txt")
        diskFile.writeText("alpha\nbeta\n")

        // 会话 s1 读取文件建立 mtime 快照
        val read1 = env.call(env.read, buildJsonObject { put("path", "guarded.txt") }, "s1")
        assertFalse(read1.isError, read1.text)

        // 模拟外部进程修改文件（变更内容与 mtime）
        diskFile.writeText("alpha\nbeta-external\n")
        diskFile.setLastModified(System.currentTimeMillis() + 5_000L)

        // s1 的 edit_file / write_file / apply_patch 均被拦截
        val staleEdit = env.call(
            env.edit,
            buildJsonObject {
                put("path", "guarded.txt")
                put("old_text", "alpha")
                put("new_text", "ALPHA")
            },
            "s1",
        )
        assertTrue(staleEdit.isError)
        assertTrue(staleEdit.text.contains("外部变更"), staleEdit.text)

        val staleWrite = env.call(
            env.write,
            buildJsonObject { put("path", "guarded.txt"); put("content", "overwrite") },
            "s1",
        )
        assertTrue(staleWrite.isError)
        assertTrue(staleWrite.text.contains("外部变更"), staleWrite.text)

        val patchText = """
            *** Begin Patch
            *** Update File: guarded.txt
            @@
             alpha
            -beta-external
            +beta-patched
            *** End Patch
        """.trimIndent()
        val stalePatch = env.call(env.patch, buildJsonObject { put("patch_text", patchText) }, "s1")
        assertTrue(stalePatch.isError)
        assertTrue(stalePatch.text.contains("外部变更"), stalePatch.text)

        // s1 重新读取后即可恢复写入
        val reread = env.call(env.read, buildJsonObject { put("path", "guarded.txt") }, "s1")
        assertFalse(reread.isError, reread.text)
        assertTrue(reread.text.contains("beta-external"), reread.text)

        val okPatch = env.call(env.patch, buildJsonObject { put("patch_text", patchText) }, "s1")
        assertFalse(okPatch.isError, okPatch.text)
        assertEquals("alpha\nbeta-patched\n", diskFile.readText())

        // 会话隔离：s2 独立读取并被外部改写不影响 s1 自己的快照
        val s2Read = env.call(env.read, buildJsonObject { put("path", "guarded.txt") }, "s2")
        assertFalse(s2Read.isError, s2Read.text)
        val s1EditAfterOwnPatch = env.call(
            env.edit,
            buildJsonObject {
                put("path", "guarded.txt")
                put("old_text", "beta-patched")
                put("new_text", "beta-s1")
            },
            "s1",
        )
        assertFalse(s1EditAfterOwnPatch.isError, s1EditAfterOwnPatch.text)
        val s2NowStale = env.call(
            env.edit,
            buildJsonObject {
                put("path", "guarded.txt")
                put("old_text", "alpha")
                put("new_text", "ALPHA")
            },
            "s2",
        )
        assertTrue(s2NowStale.isError)
        assertTrue(s2NowStale.text.contains("外部变更"), s2NowStale.text)
    }

    @Test
    fun `workenv_grep 支持单文件精确 count 超 250、多文件 files_with_matches 与超长单行 read 截断`(@TempDir temp: File) = runBlocking {
        val env = setupTools(temp)
        File(env.workspaceDir, ".git").mkdirs()
        File(env.workspaceDir, ".git/ignored.txt").writeText("needle\n")
        File(env.workspaceDir, "many.log").writeText((1..320).joinToString("\n") { "2026-12-03 12:34:56 needle #$it" })
        File(env.workspaceDir, "second.log").writeText("2026-12-03 09:00:00 needle once\n")
        File(env.workspaceDir, "huge_lines.txt").writeText("${"A".repeat(6_000)}\n${"B".repeat(6_000)}\n${"C".repeat(6_000)}\n")

        // 单文件 path 直接 count（必须精确等于 320，而非被截成 250）
        val countRes = env.call(
            env.grep,
            buildJsonObject {
                put("pattern", "needle")
                put("path", "many.log")
                put("output_mode", "count")
            },
            "s1",
        )
        assertFalse(countRes.isError, countRes.text)
        assertTrue(countRes.text.contains("many.log: 320"), countRes.text)

        // files_with_matches 必须同时命中 many.log 和 second.log，且不泄露 .git
        val filesRes = env.call(
            env.grep,
            buildJsonObject {
                put("pattern", "needle")
                put("output_mode", "files_with_matches")
            },
            "s1",
        )
        assertFalse(filesRes.isError, filesRes.text)
        assertTrue(filesRes.text.contains("many.log"), filesRes.text)
        assertTrue(filesRes.text.contains("second.log"), filesRes.text)
        assertFalse(filesRes.text.contains(".git"), filesRes.text)

        // content 模式正文含时间戳 12:34:56 不得破坏路径与行号
        val contentRes = env.call(
            env.grep,
            buildJsonObject {
                put("pattern", "needle #5$")
                put("path", "many.log")
            },
            "s1",
        )
        assertFalse(contentRes.isError, contentRes.text)
        assertTrue(contentRes.text.contains("many.log:5:"), contentRes.text)

        // 3 行每行 6000 字符：read_file 明确提示行内截断，不丢行也不错号
        val readHuge = env.call(env.read, buildJsonObject { put("path", "huge_lines.txt") }, "s1")
        assertFalse(readHuge.isError, readHuge.text)
        assertTrue(readHuge.text.contains("共 3 行"), readHuge.text)
        assertTrue(readHuge.text.contains("已行内截断"), readHuge.text)
    }

    @Test
    fun `workenv_grep 截断时不虚报共 N 且 300 文件 count 与 files 翻页保持真总数，workenv_glob 支持翻页`(@TempDir temp: File) = runBlocking {
        val env = setupTools(temp)
        val dir = File(env.workspaceDir, "many300").apply { mkdirs() }
        repeat(300) { idx ->
            File(dir, "f_%03d.txt".format(idx)).writeText("needle line $idx\n")
        }

        // content 截断：head_limit=5 时绝不可谎称「共 5 条」
        val contentPage = env.call(
            env.grep,
            buildJsonObject {
                put("pattern", "needle")
                put("path", "many300")
                put("head_limit", 5)
                put("offset", 0)
            },
            "s1",
        )
        assertFalse(contentPage.isError, contentPage.text)
        assertFalse(contentPage.text.contains("共 5 条"), "截断态不得冒称共 5 条: ${contentPage.text}")
        assertTrue(contentPage.text.contains("返回第 1–5 条"), contentPage.text)
        assertTrue(contentPage.text.contains("offset=5"), contentPage.text)

        // count 跨翻页：300 个文件在 head_limit=5, offset=100 时仍精确报告「共 300 个文件」
        val countPage = env.call(
            env.grep,
            buildJsonObject {
                put("pattern", "needle")
                put("path", "many300")
                put("output_mode", "count")
                put("head_limit", 5)
                put("offset", 100)
            },
            "s1",
        )
        assertFalse(countPage.isError, countPage.text)
        assertTrue(countPage.text.contains("共 300 个文件"), countPage.text)
        assertTrue(countPage.text.contains("返回第 101–105 个文件"), countPage.text)

        // files_with_matches 跨翻页同样精确报告「共 300 个文件」
        val filesPage = env.call(
            env.grep,
            buildJsonObject {
                put("pattern", "needle")
                put("path", "many300")
                put("output_mode", "files_with_matches")
                put("head_limit", 10)
                put("offset", 20)
            },
            "s1",
        )
        assertFalse(filesPage.isError, filesPage.text)
        assertTrue(filesPage.text.contains("共 300 个文件"), filesPage.text)
        assertTrue(filesPage.text.contains("返回第 21–30 个文件"), filesPage.text)

        // glob 支持 offset / head_limit 翻页
        val globPage = env.call(
            env.glob,
            buildJsonObject {
                put("pattern", "*.txt")
                put("path", "many300")
                put("head_limit", 10)
                put("offset", 10)
            },
            "s1",
        )
        assertFalse(globPage.isError, globPage.text)
        assertTrue(globPage.text.contains("共 300 条"), globPage.text)
        assertTrue(globPage.text.contains("返回第 11–20 条"), globPage.text)
        assertTrue(globPage.text.contains("offset=20"), globPage.text)
    }

    private class Harness(
        val workspaceDir: File,
        val read: Tool,
        val write: Tool,
        val edit: Tool,
        val patch: Tool,
        val grep: Tool,
        val glob: Tool,
    ) {
        suspend fun call(tool: Tool, args: JsonObject, sessionId: String) =
            tool.invoke(args, ToolCallContext(sessionId = sessionId, name = tool.definition.name, tool = tool, arguments = args))
    }

    private fun setupTools(temp: File): Harness {
        val engine = HostWorkEnvFactory.create(baseDir = File(temp, "workenv"), defaultDirectAccess = false)
        val s1 = ChatSession(id = "s1", assistantId = "a1", title = "会话1", config = SessionConfig())
        val s2 = ChatSession(id = "s2", assistantId = "a1", title = "会话2", config = SessionConfig())
        val tools = workenvTools(engine, fakeSelection("s1"), fakeAssistants(), fakeSessions(s1, s2))
        return Harness(
            workspaceDir = engine.defaultNativeRoots().workspace,
            read = tools.first { it.definition.name == WorkEnvReadFileTool.TOOL_NAME },
            write = tools.first { it.definition.name == WorkEnvWriteFileTool.TOOL_NAME },
            edit = tools.first { it.definition.name == WorkEnvEditFileTool.TOOL_NAME },
            patch = tools.first { it.definition.name == WorkEnvApplyPatchTool.TOOL_NAME },
            grep = tools.first { it.definition.name == WorkEnvGrepTool.TOOL_NAME },
            glob = tools.first { it.definition.name == WorkEnvGlobTool.TOOL_NAME },
        )
    }

    private fun fakeSelection(initialSessionId: String): ChatSelection = ChatSelection(
        store = object : SelectionStore {
            override val modelId = MutableStateFlow("")
            override val assistantId = MutableStateFlow("a1")
            override val sessionId = MutableStateFlow(initialSessionId)
            override suspend fun setModelId(id: String) = Unit
            override suspend fun setAssistantId(id: String) = Unit
            override suspend fun setSessionId(id: String) = Unit
            override suspend fun setAssistantAndSession(assistantId: String, sessionId: String) = Unit
            override fun startupSnapshot(): StartupSnapshot = StartupSnapshot()
            override fun syncStartupMirror(snapshot: StartupSnapshot) = Unit
        },
        sessionRepo = fakeSessions(),
    )

    private fun fakeAssistants(): AssistantRepository = object : AssistantRepository {
        private val a = Assistant(id = "a1", name = "A", avatar = "")
        override val assistants: Flow<List<Assistant>> = flowOf(listOf(a))
        override fun assistantsSnapshot(): List<Assistant> = listOf(a)
        override suspend fun assistantsNow(): List<Assistant> = listOf(a)
        override suspend fun getById(id: String): Assistant? = a.takeIf { it.id == id }
        override suspend fun upsert(assistant: Assistant) = Unit
        override suspend fun delete(id: String) = Unit
        override suspend fun copy(id: String): Assistant? = null
    }

    private fun fakeSessions(vararg list: ChatSession): SessionRepository = object : SessionRepository {
        private val map = list.associateBy { it.id }
        override fun observeByAssistant(assistantId: String): Flow<List<ChatSession>> = flowOf(list.toList())
        override fun observeMainSessions(): Flow<List<ChatSession>> = flowOf(list.toList())
        override fun observeChildren(parentSessionId: String): Flow<List<ChatSession>> = flowOf(emptyList())
        override suspend fun sessionIdsOfAssistant(assistantId: String): List<String> = list.map { it.id }
        override suspend fun mainSessionIds(): List<String> = list.map { it.id }
        override suspend fun getById(id: String): ChatSession? = map[id]
        override fun observeById(id: String): Flow<ChatSession?> = flowOf(map[id])
        override suspend fun latestWithMessages(assistantId: String): ChatSession? = null
        override suspend fun upsert(session: ChatSession) = Unit
        override suspend fun updateConfig(sessionId: String, transform: (SessionConfig?) -> SessionConfig) = Unit
        override suspend fun delete(id: String) = Unit
        override suspend fun delete(ids: List<String>) = Unit
        override suspend fun setPinned(id: String, pinned: Boolean) = Unit
        override suspend fun setPinned(ids: List<String>, pinned: Boolean) = Unit
        override suspend fun rename(id: String, title: String) = Unit
        override suspend fun touch(id: String) = Unit
        override suspend fun sweepOrphanChildren() = Unit
        override suspend fun sweepDerivedSessions(cutoff: Long): Int = 0
        override suspend fun sweepEmptySessions(keep: Collection<String>, graceMs: Long) = Unit
    }
}

package com.mine.mio.core.workenv.filecore

import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.SelectionStore
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.StartupSnapshot
import com.mine.mio.core.model.ToolAccess
import com.mine.mio.core.workenv.env.HostWorkEnvFactory
import com.mine.mio.core.workenv.tool.WorkEnvApplyPatchTool
import com.mine.mio.core.workenv.tool.workenvTools
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

// PatchParser + PatchApplier + WorkEnvApplyPatchTool 契约单测。
class ApplyPatchTest {

    @Test
    fun `single file multi-hunk with context header and eof anchor`(@TempDir root: File) {
        val target = File(root, "src/Main.kt")
        target.parentFile.mkdirs()
        target.writeText(
            listOf(
                "package demo",
                "",
                "fun first() {",
                "    println(\"old1\")",
                "}",
                "",
                "fun second() {",
                "    println(\"old2\")",
                "}",
                "",
                "fun tail() {",
                "    println(\"end\")",
                "}",
            ).joinToString("\n") + "\n",
        )

        val patch = """
            *** Begin Patch
            *** Update File: src/Main.kt
            @@ fun first() {
             fun first() {
            -    println("old1")
            +    println("new1")
             }
            @@ fun second() {
            -    println("old2")
            +    println("new2")
            @@
             fun tail() {
            -    println("end")
            +    println("done")
             }
            *** End of File
            *** End Patch
        """.trimIndent()

        val result = PatchApplier.apply(root, patch)
        assertEquals(1, result.changes.size)
        assertEquals(AppliedFileChange.Kind.UPDATE, result.changes.first().kind)
        assertEquals(3, result.changes.first().addedLines)
        assertEquals(3, result.changes.first().removedLines)

        val updated = target.readText()
        assertTrue(updated.contains("println(\"new1\")"))
        assertTrue(updated.contains("println(\"new2\")"))
        assertTrue(updated.contains("println(\"done\")"))
        assertFalse(updated.contains("old1"))
        assertFalse(updated.contains("old2"))
        assertTrue(updated.endsWith("\n"))
    }

    @Test
    fun `multi-file mixed Add Update Move Delete succeeds atomically`(@TempDir root: File) {
        File(root, "keep.txt").writeText("alpha\nbeta\ngamma\n")
        File(root, "old_name.txt").writeText("line1\nline2\n")
        File(root, "obsolete.txt").writeText("bye\n")

        val patch = """
            *** Begin Patch
            *** Add File: nested/created.txt
            +hello
            +world
            *** Update File: keep.txt
            @@
             alpha
            -beta
            +BETA
             gamma
            *** Update File: old_name.txt
            *** Move to: moved/new_name.txt
            @@
             line1
            -line2
            +LINE2
            *** Delete File: obsolete.txt
            *** End Patch
        """.trimIndent()

        val result = PatchApplier.apply(root, patch)
        assertEquals(4, result.changes.size)
        assertEquals("hello\nworld\n", File(root, "nested/created.txt").readText())
        assertEquals("alpha\nBETA\ngamma\n", File(root, "keep.txt").readText())
        assertFalse(File(root, "old_name.txt").exists())
        assertEquals("line1\nLINE2\n", File(root, "moved/new_name.txt").readText())
        assertFalse(File(root, "obsolete.txt").exists())

        val summary = result.formatSummary()
        assertTrue(summary.contains("A nested/created.txt (+2)"))
        assertTrue(summary.contains("M keep.txt (+1 -1)"))
        assertTrue(summary.contains("R old_name.txt -> moved/new_name.txt (+1 -1)"))
        assertTrue(summary.contains("D obsolete.txt"))
    }

    @Test
    fun `preserves CRLF and missing trailing newline`(@TempDir root: File) {
        val crlfFile = File(root, "win.txt")
        crlfFile.writeBytes("one\r\ntwo\r\nthree\r\n".toByteArray(Charsets.UTF_8))

        val noEolFile = File(root, "no_eol.txt")
        noEolFile.writeBytes("first\nsecond".toByteArray(Charsets.UTF_8))

        val patch = """
            *** Begin Patch
            *** Update File: win.txt
            @@
             one
            -two
            +TWO
             three
            *** Update File: no_eol.txt
            @@
             first
            -second
            +SECOND
            *** End Patch
        """.trimIndent()

        PatchApplier.apply(root, patch)
        assertEquals("one\r\nTWO\r\nthree\r\n", crlfFile.readText())
        assertEquals("first\nSECOND", noEolFile.readText())
    }

    @Test
    fun `fuzzy tiers match trimEnd, trim, and Unicode punctuation while rejecting ambiguity`(@TempDir root: File) {
        File(root, "fuzzy.txt").writeText("  say “hello”  \nkeep\n")
        val okPatch = """
            *** Begin Patch
            *** Update File: fuzzy.txt
            @@
            -say "hello"
            +say "world"
             keep
            *** End Patch
        """.trimIndent()
        PatchApplier.apply(root, okPatch)
        assertEquals("say \"world\"\nkeep\n", File(root, "fuzzy.txt").readText())

        File(root, "dup.txt").writeText("same\nsame\n")
        val ambiguousPatch = """
            *** Begin Patch
            *** Update File: dup.txt
            @@
            -same
            +changed
            *** End Patch
        """.trimIndent()
        val ex = assertThrows(WorkEnvFileException::class.java) {
            PatchApplier.apply(root, ambiguousPatch)
        }
        assertTrue(ex.message!!.contains("2 处"), ex.message)
        assertEquals("same\nsame\n", File(root, "dup.txt").readText())
    }

    @Test
    fun `partial failure causes zero disk side effects across all files`(@TempDir root: File) {
        val existing = File(root, "a.txt").apply { writeText("before\n") }
        val toDelete = File(root, "del.txt").apply { writeText("stay\n") }

        val failingPatch = """
            *** Begin Patch
            *** Add File: should_not_exist.txt
            +created
            *** Update File: a.txt
            @@
            -before
            +after
            *** Delete File: del.txt
            *** Update File: a.txt
            @@
            -missing
            +nope
            *** End Patch
        """.trimIndent()

        assertThrows(WorkEnvFileException::class.java) {
            PatchApplier.apply(root, failingPatch)
        }
        assertFalse(File(root, "should_not_exist.txt").exists())
        assertEquals("before\n", existing.readText())
        assertTrue(toDelete.exists())

        // 合法前置操作 + 末尾文件 hunk 不匹配同样必须零落盘
        File(root, "b.txt").writeText("x\n")
        val missingHunkPatch = """
            *** Begin Patch
            *** Add File: never.txt
            +hi
            *** Update File: a.txt
            @@
            -before
            +after
            *** Update File: b.txt
            @@
            -does_not_exist
            +y
            *** End Patch
        """.trimIndent()
        val ex = assertThrows(WorkEnvFileException::class.java) {
            PatchApplier.apply(root, missingHunkPatch)
        }
        assertTrue(ex.message!!.contains("b.txt"), ex.message)
        assertTrue(ex.message!!.contains("第 1 个 hunk"), ex.message)
        assertFalse(File(root, "never.txt").exists())
        assertEquals("before\n", existing.readText())
        assertEquals("x\n", File(root, "b.txt").readText())
    }

    @Test
    fun `blocks path traversal, root targeting, binary files, and 2MB size cap`(@TempDir root: File) {
        val traversalPatch = """
            *** Begin Patch
            *** Add File: ../outside.txt
            +hacked
            *** End Patch
        """.trimIndent()
        assertThrows(WorkEnvFileException::class.java) {
            PatchApplier.apply(root, traversalPatch)
        }
        assertFalse(File(root.parentFile, "outside.txt").exists())

        val absPatch = """
            *** Begin Patch
            *** Delete File: /etc/passwd
            *** End Patch
        """.trimIndent()
        assertThrows(WorkEnvFileException::class.java) {
            PatchApplier.apply(root, absPatch)
        }

        // 二进制文件拒绝
        File(root, "bin.dat").writeBytes(byteArrayOf(0x00, 0x01, 0x02, 0x03))
        val binPatch = """
            *** Begin Patch
            *** Update File: bin.dat
            @@
            -a
            +b
            *** End Patch
        """.trimIndent()
        assertThrows(WorkEnvFileException::class.java) {
            PatchApplier.apply(root, binPatch)
        }

        // 超过 2MB 写入上限拒绝且不落盘
        val bigLine = "x".repeat(1024 * 1024 + 10)
        val hugePatch = buildString {
            appendLine("*** Begin Patch")
            appendLine("*** Add File: huge.txt")
            appendLine("+$bigLine")
            appendLine("+$bigLine")
            appendLine("*** End Patch")
        }
        val sizeEx = assertThrows(WorkEnvFileException::class.java) {
            PatchApplier.apply(root, hugePatch)
        }
        assertTrue(sizeEx.message!!.contains("超过上限"), sizeEx.message)
        assertFalse(File(root, "huge.txt").exists())
    }

    @Test
    fun `rejects malformed patch envelopes and empty patches`() {
        assertThrows(WorkEnvFileException::class.java) { PatchParser.parse("") }
        assertThrows(WorkEnvFileException::class.java) { PatchParser.parse("*** Begin Patch\n*** End Patch") }
        assertThrows(WorkEnvFileException::class.java) { PatchParser.parse("*** Add File: a.txt\n+x\n*** End Patch") }
        assertThrows(WorkEnvFileException::class.java) { PatchParser.parse("*** Begin Patch\n*** Add File: a.txt\n+x") }
        assertThrows(WorkEnvFileException::class.java) {
            PatchParser.parse("*** Begin Patch\n*** Add File: a.txt\nno_plus\n*** End Patch")
        }
        assertThrows(WorkEnvFileException::class.java) {
            PatchParser.parse("*** Begin Patch\n*** Update File: a.txt\n*** End Patch")
        }
    }

    @Test
    fun `WorkEnvApplyPatchTool end-to-end execution and WRITE access classification`(@TempDir temp: File) = runBlocking {
        val engine = HostWorkEnvFactory.create(baseDir = File(temp, "workenv"), defaultDirectAccess = false)
        val session = ChatSession(id = "s1", assistantId = "a1", title = "补丁测试", config = SessionConfig())
        val tools = workenvTools(engine, selectionFor("s1"), fakeAssistants(), fakeSessions(session))
        val patchTool = tools.first { it.definition.name == WorkEnvApplyPatchTool.TOOL_NAME }
        assertEquals(ToolAccess.WRITE, patchTool.definition.access)

        try {
            val addPatch = """
                *** Begin Patch
                *** Add File: hello.kt
                +val x = 1
                *** End Patch
            """.trimIndent()
            val args1 = buildJsonObject { put("patch_text", addPatch) }
            val res1 = patchTool.invoke(
                args1,
                ToolCallContext(sessionId = "s1", name = patchTool.definition.name, tool = patchTool, arguments = args1),
            )
            assertFalse(res1.isError, res1.text)
            assertTrue(res1.text.contains("A hello.kt (+1)"), res1.text)

            val updatePatch = """
                *** Begin Patch
                *** Update File: hello.kt
                @@
                -val x = 1
                +val x = 2
                *** End Patch
            """.trimIndent()
            val args2 = buildJsonObject { put("patch_text", updatePatch) }
            val res2 = patchTool.invoke(
                args2,
                ToolCallContext(sessionId = "s1", name = patchTool.definition.name, tool = patchTool, arguments = args2),
            )
            assertFalse(res2.isError, res2.text)
            assertTrue(res2.text.contains("M hello.kt (+1 -1)"), res2.text)

            val file = File(engine.defaultNativeRoots().workspace, "hello.kt")
            assertEquals("val x = 2\n", file.readText())
        } finally {
            engine.processes.shutdown()
        }
    }

    private fun selectionFor(sessionId: String) = ChatSelection(
        store = object : SelectionStore {
            override val modelId = MutableStateFlow("")
            override val assistantId = MutableStateFlow("a1")
            override val sessionId = MutableStateFlow(sessionId)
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
        private val a = Assistant(id = "a1", name = "测试助手", avatar = "")
        override val assistants: Flow<List<Assistant>> = flowOf(listOf(a))
        override fun assistantsSnapshot(): List<Assistant> = listOf(a)
        override suspend fun assistantsNow(): List<Assistant> = listOf(a)
        override suspend fun getById(id: String): Assistant? = if (id == "a1") a else null
        override suspend fun upsert(assistant: Assistant) = Unit
        override suspend fun delete(id: String) = Unit
        override suspend fun copy(id: String): Assistant? = null
    }

    private fun fakeSessions(vararg items: ChatSession): SessionRepository = object : SessionRepository {
        private val map = items.associateBy { it.id }
        override fun observeByAssistant(assistantId: String): Flow<List<ChatSession>> = flowOf(items.toList())
        override fun observeMainSessions(): Flow<List<ChatSession>> = flowOf(items.toList())
        override fun observeChildren(parentSessionId: String): Flow<List<ChatSession>> = flowOf(emptyList())
        override suspend fun sessionIdsOfAssistant(assistantId: String): List<String> = items.map { it.id }
        override suspend fun mainSessionIds(): List<String> = items.map { it.id }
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

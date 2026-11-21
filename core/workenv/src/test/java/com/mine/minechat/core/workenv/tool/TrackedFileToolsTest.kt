package com.mine.minechat.core.workenv.tool

import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.SelectionStore
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.domain.tool.ToolCallContext
import com.mine.minechat.core.domain.workspace.ChangeAnchor
import com.mine.minechat.core.model.*
import com.mine.minechat.core.workenv.WorkEnvEngine
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.lang.reflect.Proxy
import java.nio.file.Files

class TrackedFileToolsTest {
    @TempDir lateinit var temp: File
    private inline fun <reified T> only(method: String, crossinline get: () -> Any): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, called, _ ->
            require(called.name == method) { called.name }
            get()
        } as T

    private inner class Fixture(base: File) {
        val ext = File(temp, "external").apply { mkdirs() }
        val skills = File(temp, "skills").apply { mkdirs() }
        val engine = WorkEnvEngine(base, temp, { "test" }, { true }, { ext }, skills)
        val a = engine.store.create("A")
        val assistant = Assistant("assistant","助手","","model")
        var config = SessionConfig.of(assistant).copy(workenvId = a.id)
        val sessions = only<SessionRepository>("getById") { ChatSession("s","",assistant.id,config = config) }
        val selection = ChatSelection(only<SelectionStore>("startupSnapshot") { StartupSnapshot() }, sessions)
        val ctx = WorkEnvToolContext(engine, selection, only<AssistantRepository>("getById") { assistant }, sessions)
        suspend fun invoke(tool: Tool, vararg data: Pair<String,String>, reply: String = "r"): String {
            val args = buildJsonObject { data.forEach { (k,v) -> put(k,v) } }
            return tool.invoke(args, ToolCallContext(tool, tool.definition.name, args,"s",reply,userMessageId = "u")).text
        }
    }

    @Test fun realToolsHonorMountAndReplyOwnershipAcrossChangesOfBinding() = runBlocking { with(Fixture(File(temp, "workenv"))) {
        val b = engine.store.create("B")
        engine.store.setExtension(a.id, WorkEnvExtension(global = true))
        val write = WorkEnvWriteFileTool(ctx); val edit = WorkEnvEditFileTool(ctx)
        val move = WorkEnvMoveFileTool(ctx); val delete = WorkEnvDeleteFileTool(ctx)
        val rootA = requireNotNull(engine.rootFor(a.id))
        File(rootA,"old").writeText("base"); File(rootA,"gone").writeText("remove")
        invoke(edit, "path" to "old", "old_text" to "base", "new_text" to "edited")
        invoke(move, "source" to "old", "destination" to "renamed")
        invoke(delete,"path" to "gone")
        invoke(write,"path" to "new", "content" to "created")
        assertTrue(invoke(write,"path" to "/ext/external", "content" to "outside").contains("/ext/external，位于私有工作区之外"))
        assertTrue(invoke(write,"path" to "/skills/other", "content" to "skill").contains("不支持撤回"))
        val card = engine.changes.cards(ChangeAnchor("s","r")).single()
        assertEquals(setOf("new","renamed","gone"),card.files.map { it.path }.toSet())
        config = config.copy(workenvId = "")
        assertTrue(invoke(write,"path" to "after-unbind","content" to "x",reply = "r2").contains("未绑定"))
        config = config.copy(workenvId = b.id)
        invoke(write,"path" to "renamed","content" to "B",reply = "r2")
        assertNull(engine.changes.undo(card.ref))
        assertEquals("base",File(rootA,"old").readText()); assertEquals("remove",File(rootA,"gone").readText())
        assertFalse(File(rootA,"renamed").exists()); assertFalse(File(rootA,"new").exists())
        assertEquals("B",File(engine.rootFor(b.id),"renamed").readText())
        assertEquals("outside",File(ext,"external").readText()); assertEquals("skill",File(skills,"other").readText())
    } }

    @Test fun relativeHtmlAtDefaultWorkspaceCreatesReopenableCard() = runBlocking {
        with(Fixture(File(temp, "workenv"))) {
            val writer = WorkEnvWriteFileTool(ctx)
            val result = invoke(writer, "path" to "hello.html", "content" to "<html>\n</html>\n")
            assertFalse(result.contains("不支持撤回"), result)
            val anchor = ChangeAnchor("s", "r")
            val reopened = WorkEnvEngine(File(temp, "workenv"), temp)
            val card = reopened.changes.cards(anchor).single()
            assertEquals("hello.html", card.files.single().path)
            assertEquals(2, card.additions)
            assertNull(reopened.changes.undo(card.ref))
            assertFalse(File(engine.rootFor(a.id), "hello.html").exists())
        }
    }

    @Test fun trustedRootAliasTracksRelativeHtmlAndKeepsLinkedEntriesOut() = runBlocking {
        val real = File(temp, "private-data").apply { mkdirs() }
        val alias = File(temp, "app-data")
        try { Files.createSymbolicLink(alias.toPath(), real.toPath()) } catch (e: java.io.IOException) {
            assumeTrue(false, "宿主无法创建符号链接：${e.message}")
        }
        with(Fixture(File(alias, "workenv"))) {
            val writer = WorkEnvWriteFileTool(ctx)
            val root = requireNotNull(engine.rootFor(a.id))
            val file = File(root, "hello.html")
            val content = "<html>\nHello\n</html>\n"
            val result = invoke(writer, "path" to "hello.html", "content" to content)
            assertFalse(result.contains("不支持撤回"), result)
            val anchor = ChangeAnchor("s", "r")
            val card = engine.changes.cards(anchor).single()
            assertEquals("hello.html", card.files.single().path)
            assertEquals(3, card.additions)
            val reopened = WorkEnvEngine(File(real, "workenv"), temp)
            assertEquals(card.ref, reopened.changes.cards(anchor).single().ref)
            assertNull(reopened.changes.undo(card.ref))
            assertFalse(file.exists())

            val target = File(root, "original").apply { writeText("old") }
            Files.createSymbolicLink(File(root, "linked").toPath(), target.toPath())
            val linked = invoke(writer, "path" to "linked", "content" to "new", reply = "linked")
            assertTrue(linked.contains("/workspace/linked，符号链接"), linked)
            assertTrue(engine.changes.cards(ChangeAnchor("s", "linked")).isEmpty())
        }
    }

    @Test fun hardLinkedFileKeepsItsExplicitReason() = runBlocking {
        assumeTrue(System.getProperty("java.vm.name") == "Dalvik" ||
            "unix" in java.nio.file.FileSystems.getDefault().supportedFileAttributeViews(), "宿主不提供链接计数")
        with(Fixture(File(temp, "workenv"))) {
            val root = requireNotNull(engine.rootFor(a.id))
            val target = File(root, "original").apply { writeText("old") }
            try { Files.createLink(File(root, "shared").toPath(), target.toPath()) }
            catch (e: java.nio.file.AccessDeniedException) { assumeTrue(false, "宿主禁止创建硬链接") }
            val hard = invoke(WorkEnvWriteFileTool(ctx), "path" to "shared", "content" to "own", reply = "shared")
            assertTrue(hard.contains("/workspace/shared，硬链接"), hard)
            assertTrue(engine.changes.cards(ChangeAnchor("s", "shared")).isEmpty())
            assertEquals("old", target.readText())
        }
    }
}

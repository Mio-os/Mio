package com.mine.minechat.core.repository

import com.mine.minechat.core.domain.workspace.*
import com.mine.minechat.core.model.ChatMessagePart
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class WorkspaceMessageLinksTest {
    private val messages = FakeMessageDao()
    private val parts = FakeMessagePartDao(messages)
    private val tx = object : TransactionRunner {
        override suspend fun <R> run(block: suspend () -> R) = block()
    }
    private class History : WorkspaceChanges {
        val refs = mutableListOf<ChangeRef>()
        val linked = mutableListOf<ChangeRef>()
        var recover: suspend (suspend (ChangeRef, String?, String?, Long) -> Boolean) -> Unit = {}
        override suspend fun references(anchor: ChangeAnchor) = refs.filter { it.anchor == anchor }
        override suspend fun markLinked(ref: ChangeRef) { linked.add(ref) }
        override suspend fun recoverUnlinked(attach: suspend (ChangeRef, String?, String?, Long) -> Boolean) = recover(attach)
        override suspend fun sweep(isRetained: suspend (ChangeAnchor) -> Boolean) {}
        override suspend fun cards(anchor: ChangeAnchor, limit: Int) = emptyList<ChangeCard>()
        override suspend fun page(ref: ChangeRef, offset: Int, limit: Int) = emptyList<ChangeFile>()
        override suspend fun detail(ref: ChangeRef, path: String) = error("unexpected")
        override suspend fun undo(ref: ChangeRef): String? = error("unexpected")
    }
    private val history = History()
    private val links = WorkspaceMessageLinks(history, messages, parts, tx)
    private val repo = MessageRepositoryImpl(messages, parts, StubAttachmentRepository(), {}, tx, workspaceLinks = links)
    private val body = listOf(ChatMessagePart.Text("body"))
    private fun ref(id: String) = ChangeRef(ChangeAnchor("s", id), "change-$id")

    @Test fun appendAndRegenerateKeepIndependentLinksOutsideModelParts() = runBlocking {
        repo.appendUser("s", "u", body, null)
        val r = ref("r"); val v = ref("v"); history.refs.addAll(listOf(r, v))
        assertEquals(listOf(r.changeSetId), repo.appendAssistant("s","r","u",body,null).workspaceChangeIds)
        repo.regenerate("r","v",body,null)
        assertEquals(listOf(r,v),history.linked)
        for (item in listOf(r,v)) {
            val msg = requireNotNull(repo.messageVersion(item.anchor.replyId))
            assertEquals(body,msg.parts); assertEquals(listOf(item.changeSetId),msg.workspaceChangeIds)
            val raw = parts.getByMessage(msg.id).single { it.type == "workspace_changes" }
            val json = Json.parseToJsonElement(raw.content).jsonObject
            assertEquals("workspace_changes",json["type"]?.jsonPrimitive?.content)
            assertEquals(1,json["version"]?.jsonPrimitive?.int); assertEquals(item.changeSetId,json["changeSetId"]?.jsonPrimitive?.content)
        }
        assertTrue(requireNotNull(repo.messageVersion("u")).workspaceChangeIds.isEmpty())
    }

    @Test fun copyingTheConversationDoesNotCopyUndoCapability() = runBlocking {
        repo.appendUser("s","u",body,null)
        history.refs.add(ref("r")); repo.appendAssistant("s","r","u",body,null)
        SessionForkOps.forkAll(messages, parts, "s", "copy")
        val copied = messages.getBySession("copy").single { it.role == "Assistant" }
        assertEquals(body,requireNotNull(repo.messageVersion(copied.id)).parts)
        assertTrue(requireNotNull(repo.messageVersion(copied.id)).workspaceChangeIds.isEmpty())
        assertEquals(1,requireNotNull(repo.messageVersion("r")).workspaceChangeIds.size)
    }

    @Test fun coldRecoveryCreatesAnInterruptedReplyOnceAndRejectsOrphans() = runBlocking {
        repo.appendUser("s","u",body,null)
        val ref = ref("interrupted")
        history.recover = { attach ->
            assertTrue(attach(ref,"u",null,10L))
            assertFalse(attach(ref("no-parent"),"missing",null,10L))
            assertFalse(attach(ref("no-version"),"u","missing",10L))
            assertFalse(attach(ref.copy(anchor = ChangeAnchor("other","interrupted")),"u",null,10L))
        }
        assertTrue(repo.getTimeline("s").messages.any { ref.changeSetId in it.workspaceChangeIds })
        WorkspaceMessageLinks(history,messages,parts,tx).recover()
        val msg = requireNotNull(repo.messageVersion("interrupted"))
        assertEquals("u",msg.parentId); assertTrue(msg.parts.isEmpty()); assertEquals(listOf(ref.changeSetId), msg.workspaceChangeIds)
        assertTrue(requireNotNull(messages.getById(msg.id)).interrupted)
        assertNull(messages.getById("no-parent"))
    }
}

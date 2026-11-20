package com.mine.minechat.core.workenv.changes

import com.mine.minechat.core.domain.workspace.*
import com.mine.minechat.core.workenv.filecore.FileOps
import kotlinx.coroutines.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.IOException

class WorkspaceChangeHistoryTest {
    @TempDir lateinit var temp: File
    private val anchor = ChangeAnchor("s", "r")
    private val a get() = File(temp, "A").apply { mkdirs() }
    private val archives get() = File(temp, "history")
    private var available = true
    private var name = "原名"
    private fun open() = WorkspaceChangeHistory(archives, { id -> File(temp, id).takeIf { available && it.isDirectory } },
        { if (available) name else null })
    private val history by lazy { open() }
    private fun write(path: String, value: String, who: ChangeAnchor = anchor, env: String = "A") {
        val root = File(temp, env).apply { mkdirs() }
        history.record(who, env, name, listOf(path), value, "u", null, { error("unexpected fallback") }) {
            FileOps.write(root, path, value)
        }
    }
    private fun move(src: String, dst: String) = history.record(anchor, "A", name, listOf(src, dst), null,
        "u", null, { error("unexpected fallback") }) { FileOps.move(a, src, dst) }
    private fun delete(path: String) = history.record(anchor, "A", name, listOf(path), null, "u", null,
        { error("unexpected fallback") }) { FileOps.delete(a, path) }
    private suspend fun card() = history.cards(anchor).single()

    @Test fun samePathComputesNetLines() = runBlocking {
        val base = (1..100).joinToString("\n")
        val f = File(a, "f").apply { writeText(base) }
        write("f", base.replace("45", "forty-five")); write("f", base.replace("46", "forty-six"))
        val c = card()
        assertEquals(1, c.fileCount); assertEquals(1, c.additions); assertEquals(1, c.deletions)
        assertTrue(history.detail(c.ref, "f").contains("forty-six"))
        assertNull(history.undo(c.ref)); assertEquals(base, f.readText())
    }
    @Test fun noOpAndRejectedCallDoNotProduceCards() = runBlocking {
        File(a, "f").writeText("a"); write("f", "b"); write("f", "a")
        assertTrue(history.cards(anchor).isEmpty())
        assertThrows(Exception::class.java) { move("f", "f") }
        assertTrue(history.cards(anchor).isEmpty())
    }
    @Test fun originalWorkspaceSurvivesRebindRenameAndRestart() = runBlocking {
        write("f", "A"); write("f", "B", ChangeAnchor("s", "r2"), "B")
        val ref = card().ref
        name = "新名"
        assertEquals(name, open().cards(anchor).single().workspace)
        assertNull(open().undo(ref))
        assertFalse(File(a, "f").exists())
        assertEquals("B", File(temp, "B/f").readText())
        assertTrue(open().cards(anchor).single().undone); assertNull(open().undo(ref))
    }
    @Test fun deletedWorkspaceRemainsReadableAndCannotTargetNamesake() = runBlocking {
        write("f", "hello"); val ref = card().ref; available = false
        assertTrue(open().cards(anchor).single().deleted)
        assertTrue(open().detail(ref, "f").contains("hello"))
        assertEquals("原工作区已删除", open().undo(ref))
    }
    @Test fun hiddenFilesParticipateInConflictAndAtomicUndo() = runBlocking {
        for (i in 1..8) write("f$i", "file$i")
        val c = card(); assertEquals(8, c.additions); assertEquals(8, c.fileCount)
        File(a, "f8").writeText("手改")
        assertTrue(history.undo(c.ref)!!.contains("f8")); assertEquals(8, a.list()!!.size)
        File(a, "f8").writeText("file8")
        assertNull(history.undo(c.ref)); assertTrue(a.list()!!.isEmpty())
    }
    @Test fun anotherWriterBetweenTwoEditsIsProtected() = runBlocking {
        write("f", "first"); write("f", "other", ChangeAnchor("other", "other-r")); write("f", "last")
        assertTrue(history.undo(card().ref)!!.contains("f"))
        assertEquals("last", File(a, "f").readText())
    }
    @Test fun recursiveDeleteRestoresEmptyDirectoriesAndRawBinary() = runBlocking {
        File(a, "d/empty").mkdirs()
        val raw = byteArrayOf(0, -1, 3, 13)
        File(a, "d/file").writeBytes(raw); File(a, "d/zero").createNewFile()
        delete("d")
        val c = card(); assertEquals(2, c.fileCount)
        assertTrue(c.files.any { it.kind == "binary" }); assertEquals(0, c.deletions)
        assertNull(history.undo(c.ref)); assertTrue(File(a, "d/empty").isDirectory)
        assertArrayEquals(raw, File(a, "d/file").readBytes()); assertEquals(0, File(a, "d/zero").length())
    }
    @Test fun renameTreeShowsOneFileAndRejectsLaterChildren() = runBlocking {
        File(a, "src").mkdir(); File(a, "src/f").writeText("a\nb")
        move("src","dst"); val c = card()
        assertEquals(1,c.fileCount); assertEquals(0,c.additions)
        assertEquals("src/f",c.files.single { it.kind == "text" }.previousPath)
        File(a,"dst/later").writeText("later")
        assertTrue(history.undo(c.ref)!!.contains("dst/later"))
        File(a,"dst/later").delete(); assertNull(history.undo(c.ref)); assertEquals("a\nb", File(a,"src/f").readText())
    }
    @Test fun undoCannotRecreateAnUntrackedParentRemovedLater() = runBlocking {
        File(a, "parent").mkdir(); File(a, "parent/f").writeText("old")
        delete("parent/f"); File(a, "parent").delete()
        val c = card()
        assertTrue(history.undo(c.ref)!!.contains("parent")); assertFalse(File(a, "parent").exists())
    }
    @Test fun replacingFileWithDirectoryRestoresTheOriginalFile() = runBlocking {
        File(a,"d").writeText("before"); delete("d"); write("d/child","after")
        val c = card()
        assertEquals(2,c.fileCount); assertEquals(1,c.additions); assertEquals(1,c.deletions)
        assertNull(history.undo(c.ref)); assertEquals("before", File(a,"d").readText())
    }
    @Test fun replacingDirectoryWithFileRestoresItsChildren() = runBlocking {
        File(a,"d").mkdir(); File(a,"d/child").writeText("old")
        delete("d"); write("d","new")
        val card = card()
        assertEquals(2,card.fileCount); assertEquals(1,card.additions); assertEquals(1,card.deletions)
        assertNull(history.undo(card.ref)); assertEquals("old", File(a,"d/child").readText())
    }
    @Test fun autoCreatedParentsKeepLaterFiles() = runBlocking {
        write("parent/x/own", "a"); File(a,"parent/external").writeText("keep")
        assertNull(history.undo(card().ref))
        assertFalse(File(a,"parent/x").exists()); assertEquals("keep",File(a,"parent/external").readText())
    }
    @Test fun wrongAnchorAndActiveShellCannotWrite() = runBlocking {
        write("f","x"); val ref = card().ref
        assertNotNull(history.undo(ref.copy(anchor = ChangeAnchor("wrong","r"))))
        history.whileShellRuns("A") { assertEquals("工作区使用中",history.undo(ref)) }
        assertNull(history.undo(ref))
    }
    @Test fun failedDirectoryOperationRetainsOnlyActualEffects() = runBlocking {
        File(a,"d").mkdir(); File(a,"d/a").writeText("one"); File(a,"d/b").writeText("two")
        assertThrows(IOException::class.java) {
            history.record(anchor,"A",name,listOf("d"),null,"u",null,{ error("fallback") }) {
                File(a,"d/a").delete(); throw IOException("injected")
            }
        }
        val c=card(); assertEquals(listOf("d/a"),c.files.map { it.path })
        assertNull(history.undo(c.ref)); assertEquals("one",File(a,"d/a").readText())
    }
    @Test fun interruptedWriteAndUndoRecoverFromDurableIntent() = runBlocking {
        File(a,"f").writeText("before"); write("f","after")
        val store = ChangeStorage(archives); val file = store.manifest(anchor,"A"); val rec=store.read(file)
        store.save(file,rec.copy(operations = emptyList(), pending = rec.operations.single()))
        val reopened=open(); val c=reopened.cards(anchor).single()
        assertTrue(reopened.detail(c.ref,"f").contains("before"))
        store.save(file,store.read(file).copy(state="undoing"))
        File(a,"f").writeText("before")
        assertFalse(open().cards(anchor).single().undone); assertEquals("after",File(a,"f").readText())
        assertNull(open().undo(c.ref)); assertEquals("before",File(a,"f").readText())
    }
    @Test fun unpublishedLinksRecoveredOnceAndSweptByOwner() = runBlocking {
        write("f","text")
        val reopened=open(); var n=0
        reopened.recoverUnlinked { ref,parent,_,_ -> assertEquals(anchor,ref.anchor); assertEquals("u",parent); n++; true }
        reopened.recoverUnlinked { _,_,_,_-> error("duplicate recovery") }
        assertEquals(1,n)
        reopened.sweep { false }; assertTrue(reopened.cards(anchor).isEmpty())
        assertTrue(archives.walkTopDown().none { it.isFile })
    }
    @Test fun summariesPageWithoutChangingTotals() = runBlocking {
        for (i in 1..8) write("f$i", "one\ntwo")
        val first = open().cards(anchor, 3).single()
        assertEquals(8, first.fileCount); assertEquals(8, first.entryCount); assertEquals(16, first.additions)
        assertEquals((1..3).map { "f$it" }, first.files.map { it.path })
        assertEquals((4..6).map { "f$it" }, open().page(first.ref, 3, 3).map { it.path })
        assertEquals(listOf("f7", "f8"), open().page(first.ref, 6, 3).map { it.path })
        assertTrue(open().page(first.ref, 8, 3).isEmpty())
        assertNull(history.undo(first.ref)); assertEquals(0, a.list()!!.size)
    }
    @Test fun interruptedWriteWithUnrecognizedBytesDoesNotClaimIntent() = runBlocking {
        File(a,"f").writeText("base"); write("f","intended\nlines")
        val store = ChangeStorage(archives); val file = store.manifest(anchor, "A"); val record = store.read(file)
        store.save(file, record.copy(operations = emptyList(), pending = record.operations.single(), summary = null))
        File(a, "f").writeText("outside")
        val card = open().cards(anchor).single()
        assertEquals("conflict", card.files.single().kind); assertEquals(0, card.additions); assertEquals(0, card.fileCount)
        assertTrue(open().undo(card.ref)!!.contains("f")); assertEquals("outside", File(a, "f").readText())
    }
    @Test fun interruptedUndoPreservesSubsequentDeletion() = runBlocking {
        File(a,"f").writeText("base"); write("f","new")
        val store = ChangeStorage(archives); val file = store.manifest(anchor, "A")
        store.save(file, store.read(file).copy(state = "undoing")); File(a, "f").delete()
        val card = open().cards(anchor).single()
        assertTrue(open().undo(card.ref)!!.contains("f")); assertFalse(File(a, "f").exists())
    }
    @Test fun corruptBackupCompensatesEarlierFilesAndAllowsRetry() = runBlocking {
        for (path in listOf("a","b")) { File(a,path).writeText("old-$path"); write(path,"new-$path") }
        val ref = card().ref
        val store = ChangeStorage(archives); val file = store.manifest(anchor, "A")
        val old = store.read(file).operations.first().before.getValue("a")
        val blob = store.blob(store.blobs(file), old); blob.writeText("corrupt")
        assertNotNull(history.undo(ref))
        assertEquals("new-a", File(a,"a").readText()); assertEquals("new-b", File(a,"b").readText())
        assertFalse(card().undone); blob.writeText("old-a")
        assertNull(open().undo(ref)); assertEquals("old-a",File(a,"a").readText()); assertEquals("old-b",File(a,"b").readText())
    }
    @Test fun cleanupRetainsSharedVersionsUntilLastReferenceGoes() = runBlocking {
        val other = ChangeAnchor("s", "other")
        write("a","shared"); write("b","shared",other)
        val ref = card().ref; val otherRef = history.references(other).single()
        history.markLinked(ref); history.markLinked(otherRef)
        history.sweep { it == other }; assertTrue(history.references(anchor).isEmpty())
        assertTrue(open().detail(otherRef,"b").contains("shared"))
        assertEquals(1, archives.walkTopDown().count { it.parentFile?.name == "blobs" && it.isFile })
        history.sweep { false }; assertFalse(archives.walkTopDown().any { it.isFile })
    }
    @Test fun startupReclaimsUnpublishedBlobAndKeepsLinkedVersions() = runBlocking {
        write("published","keep"); val ref = card().ref; history.markLinked(ref)
        val store = ChangeStorage(archives); val folder = store.blobs(store.manifest(anchor,"A"))
        val extra = store.capture("orphan".byteInputStream(),folder,6)
        open().recoverUnlinked { _,_,_,_ -> error("already linked") }
        assertFalse(store.blob(folder,extra).exists()); assertTrue(open().detail(ref,"published").contains("keep"))
    }
    @Test fun noNetChangeReleasesTransientVersions() = runBlocking {
        write("temp","value"); delete("temp")
        assertTrue(history.references(anchor).isEmpty())
        assertFalse(archives.walkTopDown().any { it.isFile })
    }
    @Test fun concurrentIndependentWritesCombineInOneCard() = runBlocking {
        coroutineScope { repeat(12) { launch(Dispatchers.IO) { write("f$it","a") } } }
        val c=card(); assertEquals(12,c.fileCount)
        val results=coroutineScope { List(2) { async(Dispatchers.IO) { history.undo(c.ref) } }.awaitAll() }
        assertTrue(results.all { it==null }); assertTrue(a.list()!!.isEmpty())
    }
}

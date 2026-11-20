package com.mine.minechat.core.workenv.changes

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.random.Random

class ChangeDiffTest {
    @TempDir lateinit var temp: File

    @Test fun compareAgainstExactLcsForRepeatedAndDisjointLines() {
        val old = File(temp,"old")
        val new = File(temp,"new")
        val random = Random(116)
        repeat(1000) {
            val a = List(random.nextInt(35)) { random.nextInt(8) }
            val b = List(random.nextInt(35)) { random.nextInt(8) }
            val lcs = Array(a.size + 1) { IntArray(b.size + 1) }
            for (i in a.indices) for (j in b.indices) lcs[i+1][j+1] =
                if (a[i]==b[j]) lcs[i][j]+1 else maxOf(lcs[i][j+1],lcs[i+1][j])
            old.writeText(a.joinToString("") { "$it\n" }); new.writeText(b.joinToString("") { "$it\n" })
            val d = ChangeDiff.compare(old,new,false)
            assertEquals(a.size-lcs.last().last(),d.removed)
            assertEquals(b.size-lcs.last().last(),d.added)
        }
    }

    @Test fun bulkRewriteAndLongUnterminatedLineKeepExactCounts() {
        val old = File(temp,"old"); val new = File(temp,"new")
        old.writeText((1..5000).joinToString("\n") { "first $it" })
        new.writeText((1..9000).joinToString("\n") { "second $it" })
        val delta = ChangeDiff.compare(old,new,false)
        assertEquals(5000,delta.removed); assertEquals(9000,delta.added)
        new.writeText("x".repeat(100_000))
        assertEquals(1,ChangeDiff.compare(null,new,false).added)
        assertTrue(ChangeDiff.compare(null,new,true).preview.length < 4100)
    }

    @Test fun newlineEmptyAndBinary() {
        val old=File(temp,"old").apply { writeText("last") }
        val new=File(temp,"new").apply { writeText("last\n") }
        assertEquals(1,ChangeDiff.compare(old,new,false).removed)
        assertEquals(1,ChangeDiff.compare(null,new,false).added)
        old.writeText(""); assertEquals(0,ChangeDiff.compare(old,null,false).removed)
        new.writeBytes(byteArrayOf(-1)); assertTrue(ChangeDiff.compare(old,new,false).binary)
    }
}

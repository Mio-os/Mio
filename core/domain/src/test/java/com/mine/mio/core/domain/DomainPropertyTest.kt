package com.mine.mio.core.domain

import com.mine.mio.core.domain.attachment.filekind.FileClassifier
import com.mine.mio.core.domain.attachment.filekind.FileKind
import com.mine.mio.core.domain.chat.ChainPager
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.byte
import io.kotest.property.arbitrary.byteArray
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.string
import io.kotest.property.checkAll
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * Track 05 JVM Property-Based Invariants using standalone `kotest-property-jvm:6.2.7`
 * (zero JUnit Platform 6.1.3 engine conflict, Java 17 + Kotlin coroutines native).
 */
class DomainPropertyTest {

    @OptIn(io.kotest.common.ExperimentalKotest::class)
    private fun propConfig(): PropTestConfig {
        val iters = System.getProperty("mio.proptest.iterations")?.toIntOrNull()?.coerceAtLeast(32) ?: 256
        val seed = System.getProperty("mio.proptest.seed")?.toLongOrNull() ?: 20261219L
        return PropTestConfig(iterations = iters, seed = seed)
    }

    @Test
    fun `FileClassifier never classifies NUL-bearing buffer as Text even with text extension`() = runTest {
        val textExt = Arb.element(listOf(".txt", ".md", ".kt", ".rs", ".json", ".py"))
        val prefix = Arb.byteArray(Arb.int(0..32), Arb.byte())
        val suffix = Arb.byteArray(Arb.int(0..32), Arb.byte())
        checkAll(propConfig(), textExt, prefix, suffix) { ext, pre, suf ->
            val buf = ByteArray(pre.size + 1 + suf.size)
            pre.copyInto(buf, 0)
            buf[pre.size] = 0
            suf.copyInto(buf, pre.size + 1)
            val result = FileClassifier.classify("sample$ext", buf)
            assertNotEquals(
                FileKind.Text,
                result.kind,
                "NUL byte in sample$ext must never enter FileKind.Text channel",
            )
        }
    }

    @Test
    fun `FileClassifier never throws on arbitrary filenames and raw head bytes`() = runTest {
        checkAll(
            propConfig(),
            Arb.string(0..40),
            Arb.byteArray(Arb.int(0..128), Arb.byte()),
        ) { name, bytes ->
            val result = FileClassifier.classify(name, bytes)
            assertTrue(result.mime.isNotBlank())
        }
    }

    @Test
    fun `ChainPager resident window is always a contiguous suffix within valid bounds`() = runTest {
        checkAll(
            propConfig(),
            Arb.int(0..140),
            Arb.int(-5..150),
        ) { count, anchorIdx ->
            val chain = (0 until count).map { i ->
                ChatMessage(
                    id = "m$i",
                    role = if (i % 2 == 0) ChatRole.User else ChatRole.Assistant,
                    parts = listOf(ChatMessagePart.Text("msg-$i")),
                )
            }
            val anchorId = when {
                anchorIdx < 0 -> null
                anchorIdx < count -> "m$anchorIdx"
                else -> "nonexistent-$anchorIdx"
            }
            val start = ChainPager.startOf(chain, anchorId)
            assertTrue(start in 0..chain.size, "start=$start out of 0..${chain.size}")
            val resident = ChainPager.resident(chain, anchorId)
            assertEquals(chain.subList(start, chain.size), resident)
        }
    }

    @Test
    fun `ChainPager normalizedAnchor is strictly idempotent`() = runTest {
        checkAll(
            propConfig(),
            Arb.int(0..120),
            Arb.int(-3..130),
        ) { count, anchorIdx ->
            val chain = (0 until count).map { i ->
                ChatMessage(
                    id = "n$i",
                    role = ChatRole.Assistant,
                    parts = listOf(ChatMessagePart.Text("payload-$i")),
                )
            }
            val anchor = if (anchorIdx < 0) null else "n$anchorIdx"
            val once = ChainPager.normalizedAnchor(chain, anchor)
            val twice = ChainPager.normalizedAnchor(chain, once)
            assertEquals(once, twice, "normalizedAnchor must be idempotent")
        }
    }
}

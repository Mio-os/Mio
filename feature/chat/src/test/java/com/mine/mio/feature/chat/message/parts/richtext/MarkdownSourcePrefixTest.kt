package com.mine.mio.feature.chat.message.parts.richtext

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.jsoup.Jsoup

class MarkdownSourcePrefixTest {
    @Test fun completedBlocksRetainTheirIdentityAndTheOriginalParseIsUntouched() {
        val artifact = MarkdownArtifact(emptyList(), Jsoup.parse("<p>first paragraph</p><p><strong>second paragraph</strong></p>"))
        val projection = MarkdownSourcePrefix(artifact)
        val original = artifact.document.outerHtml()
        val partial = projection.blocks("first paragraph".length + 3)
        assertSame(artifact.stableBlocks.first(), partial.first())
        assertEquals("sec", partial.last().node.childNodes().flatMap { it.childNodes() }.joinToString("") { it.toString() })
        assertEquals(original, artifact.document.outerHtml())
        assertSame(artifact.stableBlocks, projection.blocks(projection.total))
    }

    @Test fun aPrefixCannotSplitUnicodePairsOrFormulaPlaceholders() {
        assertEquals("a", sourceTextPrefix("a😀b", 2))
        assertEquals("a😀", sourceTextPrefix("a😀b", 3))
        assertEquals("a", sourceTextPrefix("a\uE000I12\uE001b", 4))
        assertTrue(sourceTextPrefix("a\uE000I12\uE001b", 6).endsWith('\uE001'))
    }
}

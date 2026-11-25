package com.mine.mio.feature.chat.message.document

import com.mine.mio.feature.chat.message.document.html.HtmlSourceMap
import com.mine.mio.feature.chat.message.parts.richtext.flavour
import com.mine.mio.feature.chat.message.parts.richtext.parser
import org.intellij.markdown.html.HtmlGenerator
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// HTML 适配必须保留真实可见节点的来源；属性、链接目标和生成标签不能充当正文来源。
// 这里验证真实编译产物及 S3→S1/S0，不模拟选字手柄，也不要求实体/公式可逐字符逆变换。
class HtmlSourceMappingTest {
    private val id = DocumentId("html-source-map", "message", PartKey.Body(0))

    @Test
    fun rawHtmlTextDoesNotMapIntoItsStyleAttribute() {
        val source = "<div style=\"color:red\">red</div>"
        val doc = compile(source)

        assertEquals("red", documentSelectionText(doc))
        assertIdentity(doc, SourceSpan(0, 3), source.spanAt(source.lastIndexOf("red"), 3))
    }

    @Test
    fun decodedEntityDoesNotConsumeTheFollowingInlineCodeSource() {
        val source = "<span>&amp; `code`</span>"
        val doc = compile(source)

        assertEquals("& code", documentSelectionText(doc))
        assertReplacement(doc, SourceSpan(0, 1), source.spanAt(source.indexOf("&amp;"), 5))
        assertIdentity(doc, SourceSpan(2, 6), source.spanAt(source.indexOf("code"), 4))
    }

    @Test
    fun textAfterALinkDoesNotMapIntoItsEqualDestination() {
        val source = "<span>[a](dup)dup</span>"
        val doc = compile(source)

        assertEquals("adup", documentSelectionText(doc))
        assertIdentity(doc, SourceSpan(0, 1), source.spanAt(source.indexOf("[a]") + 1, 1))
        assertIdentity(doc, SourceSpan(1, 4), source.spanAt(source.lastIndexOf("dup"), 3))
    }

    @Test
    fun inlineCodeAfterALinkDoesNotMapIntoItsEqualDestination() {
        val source = "<span>[a](code)`code`</span>"
        val doc = compile(source)

        assertEquals("acode", documentSelectionText(doc))
        assertIdentity(doc, SourceSpan(1, 5), source.spanAt(source.lastIndexOf("code"), 4))
    }

    @Test
    fun formulaAfterAnEntityMapsAtomicallyToItsOriginalFormula() {
        val source = "<span>&amp; \$x+y\$</span>"
        val doc = compile(source)
        val formula = source.spanAt(source.indexOf('$'), 5)

        assertEquals("& \$x+y\$", documentSelectionText(doc))
        assertReplacement(doc, SourceSpan(2, 7), formula)
        // 只选原式中的 x，仍回到该原子公式的完整来源，而非宣称占位符逐字符可逆。
        assertReplacement(doc, SourceSpan(3, 4), formula)
    }

    @Test
    fun repeatedVisibleCharactersAroundAnEntityKeepSeparateOrigins() {
        val source = "<span>x&amp;x **x** [x](x)</span>"
        val doc = compile(source)

        assertEquals("x&x x x", documentSelectionText(doc))
        val origins = listOf(
            0 to source.indexOf("x&amp;"),
            2 to source.indexOf(";x").plus(1),
            4 to source.indexOf("**x**").plus(2),
            6 to source.indexOf("[x]").plus(1),
        )
        origins.forEach { (visible, original) ->
            assertIdentity(doc, SourceSpan(visible, visible + 1), source.spanAt(original, 1))
        }
        assertReplacement(doc, SourceSpan(1, 2), source.spanAt(source.indexOf("&amp;"), 5))
    }

    @Test
    fun decodedEntityEqualToItsNeighboursStillHasItsOwnAtomicOrigin() {
        val source = "<span>x&#120;x **x**</span>"
        val doc = compile(source)

        assertEquals("xxx x", documentSelectionText(doc))
        assertIdentity(doc, SourceSpan(0, 1), source.spanAt(source.indexOf("x&#120;"), 1))
        assertReplacement(doc, SourceSpan(1, 2), source.spanAt(source.indexOf("&#120;"), 6))
        assertIdentity(doc, SourceSpan(2, 3), source.spanAt(source.indexOf(";x") + 1, 1))
        assertIdentity(doc, SourceSpan(4, 5), source.spanAt(source.indexOf("**x**") + 2, 1))
    }

    @Test
    fun attributesLinkDestinationAndTitleAreExcludedFromVisibleTextOrigins() {
        val source = "<span title=\"word\" data-label=\"word\">[word](word \"word\") **word** word</span>"
        val doc = compile(source)

        assertEquals("word word word", documentSelectionText(doc))
        assertIdentity(doc, SourceSpan(0, 4), source.spanAt(source.indexOf("[word]") + 1, 4))
        assertIdentity(doc, SourceSpan(5, 9), source.spanAt(source.indexOf("**word**") + 2, 4))
        assertIdentity(doc, SourceSpan(10, 14), source.spanAt(source.lastIndexOf("word</span>"), 4))
    }

    @Test
    fun nestedHtmlFormattingKeepsEachRepeatedTextAndTheFollowingTail() {
        val source = "<span title=\"dup\"><b>dup</b> <em data-label=\"dup\">dup</em></span> tail"
        val doc = compile(source)

        assertEquals("dup dup tail", documentSelectionText(doc))
        assertIdentity(doc, SourceSpan(0, 3), source.spanAt(source.indexOf("<b>dup") + 3, 3))
        assertIdentity(doc, SourceSpan(4, 7), source.spanAt(source.indexOf("dup</em>"), 3))
        assertIdentity(doc, SourceSpan(8, 12), source.spanAt(source.lastIndexOf("tail"), 4))
    }

    @Test
    fun collapsingHtmlWhitespaceKeepsTheFollowingInlineCodeAndTailExact() {
        val source = "<span>left   mid\t\t `code` tail</span>"
        val doc = compile(source)

        assertEquals("left mid code tail", documentSelectionText(doc))
        assertIdentity(doc, SourceSpan(9, 13), source.spanAt(source.indexOf("code"), 4))
        assertIdentity(doc, SourceSpan(14, 18), source.spanAt(source.indexOf("tail"), 4))
    }

    @Test
    fun collapsedHtmlBeforeAFenceDoesNotRedirectTheCodeBodyIntoAnAttribute() {
        val source = "<div title=\"code\"> a   b </div>\n\n```text\ncode\n```"
        val doc = compile(source)
        val code = doc.blocks.filterIsInstance<DocumentBlock.CodeFence>().single()
        val original = source.spanAt(source.lastIndexOf("code"), 4)

        assertEquals("a b\ncode", documentSelectionText(doc))
        assertEquals("code", code.code)
        assertIdentity(doc, SourceSpan(4, 8), original)
        assertEquals(original, doc.sourceMap.s2ToS1(code.codeS2Span).span)
    }

    @Test
    fun htmlDisplaySwitchDoesNotChangeTheSourceOfRetainedVisibleText() {
        val source = "<span style=\"color:red\" title=\"red\">red **bold** [red](red)</span>"
        for (enabled in listOf(false, true)) {
            val doc = compile(source, htmlEnabled = enabled)
            assertEquals("red bold red", documentSelectionText(doc), "htmlEnabled=$enabled")
            assertIdentity(doc, SourceSpan(0, 3), source.spanAt(source.indexOf(">red") + 1, 3))
            assertIdentity(doc, SourceSpan(4, 8), source.spanAt(source.indexOf("**bold**") + 2, 4))
            assertIdentity(doc, SourceSpan(9, 12), source.spanAt(source.indexOf("[red]") + 1, 3))
        }
    }

    @Test
    fun removingClosedStyleAndScriptKeepsAdjacentTextAndTheirOriginalSources() {
        val source = "<div>left<style>right{color:red}</style>middle<script>middle()</script>right</div>"
        val doc = compile(source)
        assertEquals("leftmiddleright", documentSelectionText(doc))
        assertIdentity(doc, SourceSpan(0, 4), source.spanAt(source.indexOf("left"), 4))
        assertIdentity(doc, SourceSpan(4, 10), source.spanAt(source.indexOf("middle<script>"), 6))
        assertIdentity(doc, SourceSpan(10, 15), source.spanAt(source.lastIndexOf("right"), 5))
    }

    @Test
    fun unfinishedStyleOrScriptKeepsItsFollowingBodyAsText() {
        for (tag in listOf("style", "script")) {
            val source = "<div>before<$tag>after</div>"
            val doc = compile(source)
            assertEquals("beforeafter", documentSelectionText(doc), tag)
            assertIdentity(doc, SourceSpan(0, 6), source.spanAt(source.indexOf("before"), 6))
            assertIdentity(doc, SourceSpan(6, 11), source.spanAt(source.indexOf("after"), 5))
        }
    }

    @Test
    fun trimmingNestedHtmlEdgesKeepsTheTextNodeAndFollowingParagraphOrigins() {
        val source = "<div>\r\n  <span>  alpha  </span>  \r\n</div>\n\nlast"
        val doc = compile(source)
        assertEquals("alpha\nlast", documentSelectionText(doc))
        assertIdentity(doc, SourceSpan(0, 5), source.spanAt(source.indexOf("alpha"), 5))
        assertIdentity(doc, SourceSpan(6, 10), source.spanAt(source.lastIndexOf("last"), 4))
    }

    @Test
    fun rawHtmlCarriageReturnNormalizationKeepsBothNeighbouringWordsExact() {
        val source = "<div>alpha\r\nbeta</div>"
        val doc = compile(source)
        assertEquals("alpha\nbeta", documentSelectionText(doc))
        assertIdentity(doc, SourceSpan(0, 5), source.spanAt(source.indexOf("alpha"), 5))
        assertIdentity(doc, SourceSpan(6, 10), source.spanAt(source.indexOf("beta"), 4))
    }

    @Test
    fun markdownBackslashEscapesAndHtmlEntitiesKeepTheirSeparateAtomicOrigins() {
        val source = "<span>\\*literal\\* &amp; tail</span>"
        val doc = compile(source)
        assertEquals("*literal* & tail", documentSelectionText(doc))
        assertReplacement(doc, SourceSpan(0, 1), source.spanAt(source.indexOf("\\*"), 2))
        assertIdentity(doc, SourceSpan(1, 8), source.spanAt(source.indexOf("literal"), 7))
        assertReplacement(doc, SourceSpan(10, 11), source.spanAt(source.indexOf("&amp;"), 5))
        assertIdentity(doc, SourceSpan(12, 16), source.spanAt(source.indexOf("tail"), 4))
    }

    @Test
    fun nativeHtmlCodeUsesItsBodyAndDecodedCodeKeepsTheWholeAtomicBodyRange() {
        val plain = "<div title=\"code\"><code>code</code> tail</div>"
        val first = compile(plain)
        assertEquals("code tail", documentSelectionText(first))
        assertIdentity(first, SourceSpan(0, 4), plain.spanAt(plain.indexOf(">code</code>") + 1, 4))
        assertIdentity(first, SourceSpan(5, 9), plain.spanAt(plain.indexOf("tail"), 4))
        val encoded = "<div><code>code &amp; tail</code></div>"
        val second = compile(encoded)
        assertEquals("code & tail", documentSelectionText(second))
        val start = encoded.indexOf("<code>") + 6
        assertReplacement(second, SourceSpan(0, 11), SourceSpan(start, encoded.indexOf("</code>")))
    }

    @Test
    fun enablingHtmlSourceTrackingDoesNotChangeGeneratedHtml() {
        val samples = listOf(
            "plain **bold** and *emphasis*",
            "<span title=\"dup\">[dup](dup) &amp; `dup`</span>",
            "<div style=\"color:red\">red</div>",
            "alpha\r\nbeta",
            "| A | B |\n| --- | --- |\n| 1 | 2 |",
            "```kotlin\nval x = \"<&>\"\n```",
            "> quoted **bold**\n>\n> - item",
            "- [x] done\n- [ ] todo",
            "~~gone~~ https://example.org <https://example.org>",
            "escaped \\*word\\* &amp; &#120;",
        )
        for (source in samples) {
            val tree = parser.buildMarkdownTreeFromString(source)
            val defaultHtml = HtmlGenerator(source, tree, flavour).generateHtml()
            val trackedHtml = HtmlGenerator(source, tree, flavour).generateHtml(HtmlSourceMap(source))
            assertEquals(defaultHtml, trackedHtml, source)
        }
    }

    private fun compile(source: String, htmlEnabled: Boolean = true): ChatDocument =
        ChatDocumentCompiler.compileCold(
            id = id,
            stamp = SourceStamp(1L, 1L, CompletionMode.TERMINAL),
            options = DisplayOptions(latexEnabled = true, htmlEnabled = htmlEnabled),
            s1Source = source,
        )

    private fun String.spanAt(start: Int, length: Int): SourceSpan {
        assertTrue(start >= 0 && start + length <= this.length, "Invalid fixture range in $this")
        return SourceSpan(start, start + length)
    }

    private fun assertIdentity(doc: ChatDocument, visible: SourceSpan, original: SourceSpan) {
        val mapped = doc.sourceMap.s3ToS1(visible)
        assertEquals(original, mapped.span, "visible=$visible in ${doc.s1Source}")
        assertEquals(SpanRelation.IDENTITY, mapped.relation, "Unchanged visible text should preserve exact origin")
        assertEquals(original, doc.sourceMap.s3ToS0(visible).span)
    }

    private fun assertReplacement(doc: ChatDocument, visible: SourceSpan, original: SourceSpan) {
        val mapped = doc.sourceMap.s3ToS1(visible)
        assertEquals(original, mapped.span, "Atomic replacement source for visible=$visible")
        assertEquals(SpanRelation.REPLACED, mapped.relation)
        assertEquals(original, doc.sourceMap.s3ToS0(visible).span)
    }
}

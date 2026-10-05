package com.mine.minechat.core.highlight

import com.mine.minechat.core.highlight.core.HighlightEngine
import com.mine.minechat.core.highlight.languages.builtinLanguages

/**
 * A pure Kotlin syntax highlighter.
 *
 * Grammars are ported from highlight.js 11.11.1 and run on [HighlightEngine], a port of its mode
 * stack parser. An unsupported language is returned unhighlighted.
 *
 * [MineChat patch] Split out of upstream MR's `Highlighter.kt`, which also carried the Compose
 * `CodeHighlightText` composable and a `LocalCodeHighlighter` composition local. MineChat keeps this
 * module free of Android and Compose, so only the engine half is vendored here; the rendering half
 * lives in the consumer (`feature:chat` richtext) against the theme palette in `core:designsystem`.
 *
 * [MineChat patch] Thread safety does **not** come from per-call state: a pass mutates the matcher state
 * held on the *compiled* mode tree (`ResumableMultiRegex.lastIndex` / `.regexIndex` are shared by every
 * run of that language), so concurrent passes would corrupt each other and degrade silently to plain
 * text. It is [HighlightEngine]'s `passLock` that serialises passes — go through [highlight] and never
 * reach into a run directly.
 */
class CodeHighlighter {
    private val engine = HighlightEngine(builtinLanguages())

    /** Highlights [code] as [language]; an unknown or unsupported language yields one [HighlightToken.Plain]. */
    fun highlight(code: String, language: String): List<HighlightToken> {
        if (code.isEmpty()) return emptyList()

        return engine.highlight(code, language)
            ?: listOf(HighlightToken.Plain(code))
    }

    /** Is [language] one of the registered grammars? Accepts an alias and ignores surrounding space. */
    fun supports(language: String): Boolean = engine.supports(language)
}
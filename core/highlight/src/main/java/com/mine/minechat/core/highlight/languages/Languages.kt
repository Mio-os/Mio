package com.mine.minechat.core.highlight.languages

import com.mine.minechat.core.highlight.core.Language
import com.mine.minechat.core.highlight.languages.javascript.javascript
import com.mine.minechat.core.highlight.languages.json.json
import com.mine.minechat.core.highlight.languages.kotlin.kotlin
import com.mine.minechat.core.highlight.languages.python.python
import com.mine.minechat.core.highlight.languages.xml.xml

/**
 * Every grammar bundled with the highlighter.
 *
 * Each entry builds a fresh mode tree: compilation mutates modes in place, mirroring `highlight.js`.
 *
 * [MineChat patch] Upstream MR ships 30 grammars; MineChat vendors the five the chat client needs.
 * The others stay available in MR and can be added back by dropping their package in and listing it
 * here — nothing else in the engine is grammar-specific.
 *
 * ⚠ Order is load bearing. `HighlightEngine.highlightAuto` keeps the first of several equally
 * scoring candidates, so a `subLanguageList` decides ties by registry order: `<script>` lists
 * `["javascript", "handlebars", "xml"]`, and `handlebars` is no longer registered, so javascript
 * must stay ahead of xml for the usual case (a `<script>` holding real JavaScript) to win.
 */
internal fun builtinLanguages(): List<Language> = listOf(
    json(),
    javascript(),
    xml(),
    kotlin(),
    python(),
)
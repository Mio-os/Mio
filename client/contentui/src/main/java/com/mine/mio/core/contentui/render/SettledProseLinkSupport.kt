package com.mine.mio.core.contentui.render

import android.util.Log
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.TextLayoutResult

private const val MarkdownLinkLogTag = "MioMarkdown"

internal fun safeOpenMarkdownUri(url: String, openUri: (String) -> Unit): Boolean {
    val safe = sanitizeMarkdownLinkHref(url) ?: return false
    return runCatching { openUri(safe) }
        .onFailure { e -> runCatching { Log.w(MarkdownLinkLogTag, "openUri failed for $safe", e) } }
        .isSuccess
}

/**
 * Builds TalkBack [CustomAccessibilityAction] entries for every [LinkAnnotation] in [semanticsText],
 * disambiguating duplicate link labels (`Label (#2)`, `Label (#3)`, ...) so screen-reader users can
 * distinguish and activate every link inside a batched [SettledProseRunContent].
 */
internal fun buildProseLinkAccessibilityActions(
    semanticsText: AnnotatedString,
    openUri: (String) -> Unit,
): List<CustomAccessibilityAction> {
    if (semanticsText.isEmpty()) return emptyList()
    val links = semanticsText.getLinkAnnotations(0, semanticsText.length)
    if (links.isEmpty()) return emptyList()
    val actions = ArrayList<CustomAccessibilityAction>(links.size)
    val seenLabels = HashMap<String, Int>(links.size)

    fun uniqueLabel(base: String): String {
        val count = (seenLabels[base] ?: 0) + 1
        seenLabels[base] = count
        return if (count == 1) base else "$base (#$count)"
    }

    for (range in links) {
        val rawLabel = semanticsText.text.substring(range.start, range.end).trim()
        when (val item = range.item) {
            is LinkAnnotation.Url -> {
                val label = uniqueLabel(rawLabel.ifEmpty { item.url })
                actions.add(
                    CustomAccessibilityAction(label) {
                        safeOpenMarkdownUri(item.url, openUri)
                    },
                )
            }
            is LinkAnnotation.Clickable -> {
                val listener = item.linkInteractionListener ?: continue
                val label = uniqueLabel(rawLabel.ifEmpty { item.tag })
                actions.add(
                    CustomAccessibilityAction(label) {
                        runCatching { listener.onClick(item) }
                            .onFailure { e ->
                                runCatching { Log.w(MarkdownLinkLogTag, "clickable link failed for ${item.tag}", e) }
                            }
                            .isSuccess
                    },
                )
            }
        }
    }
    return actions
}

internal fun activateProseLink(
    link: LinkAnnotation,
    openUri: (String) -> Unit,
): Boolean = when (link) {
    is LinkAnnotation.Url -> safeOpenMarkdownUri(link.url, openUri)
    is LinkAnnotation.Clickable -> {
        val listener = link.linkInteractionListener
        if (listener == null) {
            false
        } else {
            runCatching { listener.onClick(link) }
                .onFailure { e ->
                    runCatching { Log.w(MarkdownLinkLogTag, "clickable link failed for ${link.tag}", e) }
                }
                .isSuccess
        }
    }
    else -> false
}

/**
 * Exact per-glyph bounding-box hit test for links on a [TextLayoutResult].
 *
 * Queries all [LinkAnnotation] ranges intersecting `[lineStart, lineEnd]` and tests exact glyph
 * rects (`box.left..box.right` & `box.top..box.bottom`), avoiding `getOffsetForPosition` boundary
 * errors on right-half final chars, 1-char `[1](url)` links, preceding spaces, trailing/leading
 * whitespace, and split BiDi hulls in both LTR and RTL layouts.
 */
internal fun hitTestTextLayoutLink(
    layout: TextLayoutResult,
    localX: Float,
    localY: Float,
): LinkAnnotation? {
    val text = layout.layoutInput.text
    if (text.isEmpty() || !text.hasLinkAnnotations(0, text.length)) return null
    if (localX < 0f || localY < 0f || localX > layout.size.width || localY > layout.size.height) {
        return null
    }
    val line = layout.getLineForVerticalPosition(localY)
    if (line < 0 || line >= layout.lineCount) return null
    if (localY < layout.getLineTop(line) || localY > layout.getLineBottom(line)) return null
    val lineLeft = layout.getLineLeft(line)
    val lineRight = layout.getLineRight(line)
    if (localX < lineLeft || localX > lineRight) return null

    val lineStart = layout.getLineStart(line)
    val lineEnd = layout.getLineEnd(line, visibleEnd = true)
    if (lineStart >= lineEnd) return null
    val candidates = text.getLinkAnnotations(lineStart, lineEnd)
    if (candidates.isEmpty()) return null
    for (range in candidates) {
        val segStart = maxOf(range.start, lineStart)
        val segEnd = minOf(range.end, lineEnd)
        if (segStart >= segEnd) continue
        for (charIdx in segStart until segEnd) {
            val box = layout.getBoundingBox(charIdx)
            if (localX >= box.left && localX <= box.right && localY >= box.top && localY <= box.bottom) {
                return range.item
            }
        }
    }
    return null
}

/**
 * Strict per-glyph link hit test across all [ProseDrawOp.Text] ops in a [SettledProseRunContent].
 */
internal fun hitTestProseLink(
    ops: List<ProseDrawOp>,
    tapOffset: Offset,
): LinkAnnotation? {
    for (op in ops) {
        if (op !is ProseDrawOp.Text) continue
        val hit = hitTestTextLayoutLink(
            layout = op.layout,
            localX = tapOffset.x - op.x,
            localY = tapOffset.y - op.y,
        )
        if (hit != null) return hit
    }
    return null
}

/**
 * Non-swallowing link tap handler for [SettledProseRunContent]:
 * - Never consumes pointer-down (preserving parent bubble long-press and outer LazyColumn scroll).
 * - Immediately exits if pointer-down lands outside any link's glyph bounds (zero interference with
 *   parent tap/long-press on whitespace or non-link text).
 * - Consumes pointer-up and opens the link ONLY when the tap finishes within touch slop, before
 *   long-press timeout, and directly on link glyphs.
 */
internal fun Modifier.proseRunLinkTap(
    holder: ProseRunLayoutHolder,
    hasLinks: Boolean,
    openUri: (String) -> Unit,
): Modifier {
    if (!hasLinks) return this
    return pointerInput(holder, openUri) {
        val touchSlop = viewConfiguration.touchSlop
        val longPressTimeoutMs = viewConfiguration.longPressTimeoutMillis
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = true)
            if (hitTestProseLink(holder.ops, down.position) == null) {
                return@awaitEachGesture
            }
            val downTime = down.uptimeMillis
            var movedPastSlop = false
            while (true) {
                val event = awaitPointerEvent()
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                if (change.isConsumed) break
                if (!change.pressed) {
                    val elapsed = change.uptimeMillis - downTime
                    if (!movedPastSlop && elapsed < longPressTimeoutMs) {
                        val upHit = hitTestProseLink(holder.ops, change.position)
                        if (upHit != null) {
                            change.consume()
                            activateProseLink(upHit, openUri)
                        }
                    }
                    break
                }
                if ((change.position - down.position).getDistance() > touchSlop) {
                    movedPastSlop = true
                    break
                }
            }
        }
    }
}

package com.mine.mio.feature.chat.message

import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.contentui.PreparedContent
import com.mine.mio.core.contentui.contentPlacement

/** A source checkpoint captured before presentation resumes, independent of publication time. */
internal class HomeTextRecovery(val beforeTail: ChatMessage?, val targetTail: ChatMessage?) {
    val hasBacklog: Boolean = targetTail != null &&
        (beforeTail?.id != targetTail.id || beforeTail.parts != targetTail.parts)
    private val deliveries = mutableStateListOf<RecoveryTextDelivery>()
    private var sourcePlaced by mutableStateOf(targetTail == null)
    val ready: Boolean get() = sourcePlaced && deliveries.isEmpty()
    private var firstPublicationPending: Boolean? = null
    private var firstPublicationTail: ChatMessage? = null
    private var publishedTail: ChatMessage? = null
    private var publishedTarget: ChatMessage? = null
    private var targetCovered = targetTail == null
    val delayed: Boolean get() = firstPublicationPending == true

    fun observePublication(shownTail: ChatMessage?) = observePublication(listOfNotNull(shownTail))

    fun observePublication(messages: List<ChatMessage>) {
        val shownTail = messages.lastOrNull()
        publishedTail = shownTail
        publishedTarget = messages.firstOrNull { it.id == targetTail?.id }
        if (targetTail != null && reaches(publishedTarget, targetTail)) targetCovered = true
        if (firstPublicationPending == null) {
            firstPublicationTail = shownTail
            firstPublicationPending = pending(shownTail)
        }
    }

    fun initialPart(part: ReadPart): ChatMessagePart? =
        firstPublicationTail?.takeIf { it.id == part.message }?.let { alignedPart(it, part, publishedTarget) }

    fun targetPart(part: ReadPart, shown: ChatMessage? = publishedTarget): ChatMessagePart? =
        targetTail?.takeIf { it.id == part.message }?.let { alignedPart(it, part, shown) }

    /** Called by the actual LazyColumn placement, after its visible children registered deliveries. */
    fun sourceLaidOut(shownTail: ChatMessage?) {
        val currentPublication = firstPublicationPending == null || shownTail === publishedTail
        if (!sourcePlaced && currentPublication && !pending(shownTail)) sourcePlaced = true
    }

    fun pending(shownTail: ChatMessage?): Boolean = !targetCovered && targetTail != null && !reaches(shownTail, targetTail)
    fun source(message: String): ChatMessage? = publishedTarget?.takeIf { it.id == message }
    fun contains(message: ChatMessage): Boolean = reaches(targetTail, message)
    fun includes(part: ReadPart): Boolean = hasBacklog && targetPart(part) is ChatMessagePart.Text

    fun targetReached(part: ReadPart, message: ChatMessage?): Boolean {
        if (message?.id != targetTail?.id) return false
        val actual = message?.parts?.getOrNull(part.part) as? ChatMessagePart.Text ?: return false
        val target = targetPart(part, message) as? ChatMessagePart.Text ?: return false
        return actual.content.startsWith(target.content)
    }

    fun begin(): RecoveryTextDelivery = RecoveryTextDelivery(this).also(deliveries::add)
    internal fun release(delivery: RecoveryTextDelivery) { deliveries.remove(delivery) }

    // finalParts removes blank Text slots. Compare the same visible source sequence and
    // ignore its terminal status decoration; neither operation is a missing publication.
    private fun reaches(actual: ChatMessage?, target: ChatMessage): Boolean {
        if (actual === target) return true
        if (actual?.id != target.id) return false
        var index = 0
        for (expected in target.parts) {
            if (expected.isBlankText()) continue
            while (actual.parts.getOrNull(index)?.isBlankText() == true) index++
            val shown = actual.parts.getOrNull(index++) ?: return false
            val reached = when {
                shown is ChatMessagePart.Text && expected is ChatMessagePart.Text -> shown.content.startsWith(expected.content)
                shown is ChatMessagePart.Thinking && expected is ChatMessagePart.Thinking -> shown.content.startsWith(expected.content)
                shown is ChatMessagePart.Tool && expected is ChatMessagePart.Tool ->
                    shown.name == expected.name && shown.toolCallId == expected.toolCallId &&
                        shown.arguments.startsWith(expected.arguments) && shown.content.startsWith(expected.content)
                shown is ChatMessagePart.A2ui && expected is ChatMessagePart.A2ui -> shown.raw.startsWith(expected.raw)
                shown is ChatMessagePart.WebSearch && expected is ChatMessagePart.WebSearch -> shown.report.channel == expected.report.channel
                else -> shown == expected
            }
            if (!reached) return false
        }
        return true
    }

    private fun alignedPart(source: ChatMessage, part: ReadPart, shown: ChatMessage?): ChatMessagePart? {
        if (shown == null) return source.parts.getOrNull(part.part)
        var ordinal = 0
        for (index in 0 until minOf(part.part, shown.parts.size)) if (!shown.parts[index].isBlankText()) ordinal++
        return source.parts.firstOrNull { !it.isBlankText() && ordinal-- == 0 }
    }
}

private fun ChatMessagePart.isBlankText(): Boolean = this is ChatMessagePart.Text && content.isBlank()

/** One mounted recovery source, completed by its parsed source and settled, placed geometry. */
internal class RecoveryTextDelivery(private val recovery: HomeTextRecovery) {
    var pending: Boolean = true
        private set
    private var target: String? = null
    private var presented: String? = null
    private var naturalHeight: Int? = null
    private var placedHeight: Int? = null
    private var targetHeight: Int? = null
    private var shrinking = false

    fun target(text: String) { if (target == null) target = text }
    fun natural(height: Int) { naturalHeight = height }
    fun placed(height: Int) { placedHeight = height; completeIfPresented() }
    fun rendered(source: String) { presented = source; completeIfPresented() }
    fun release() { pending = false; recovery.release(this) }

    private fun completeIfPresented() {
        val expected = target ?: return
        if (presented?.startsWith(expected) != true) return
        val placed = placedHeight ?: return
        if (targetHeight == null) {
            targetHeight = naturalHeight
            shrinking = naturalHeight?.let { placed > it } == true
        }
        val target = targetHeight ?: return
        if (if (shrinking) placed <= target else placed >= target) release()
    }
}

internal val LocalHomeTextRecovery = compositionLocalOf<HomeTextRecovery?> { null }
internal val LocalRecoveryTextDelivery = compositionLocalOf<RecoveryTextDelivery?> { null }

@Composable
internal fun Modifier.homeRecoveryLayout(sourceTail: ChatMessage?): Modifier {
    val recovery = LocalHomeTextRecovery.current ?: return this
    return onGloballyPositioned { recovery.sourceLaidOut(sourceTail) }
}

/** Ordinary rendering has no delivery ticket or placement observer. */
@Composable
internal fun Modifier.reportRecoveryText(source: String?): Modifier {
    val delivery = LocalRecoveryTextDelivery.current ?: return this
    if (source == null) return this
    return onGloballyPositioned { delivery.rendered(source) }
}

/** The current recovery owns this callback; a requested-but-uncommitted source cannot satisfy it. */
@Composable
internal fun Modifier.reportRecoveryContent(prepared: PreparedContent<*>?): Modifier {
    val delivery = LocalRecoveryTextDelivery.current ?: return this
    return contentPlacement(prepared) { receipt -> delivery.rendered(receipt.request.input.text) }
}

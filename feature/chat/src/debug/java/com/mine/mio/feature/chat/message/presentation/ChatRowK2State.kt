package com.mine.mio.feature.chat.message.presentation

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntOffset
import com.mine.mio.core.model.SurfaceStyleMode
import com.mine.mio.feature.chat.message.FollowState
import com.mine.mio.feature.chat.message.ListTouchFlag
import com.mine.mio.feature.chat.message.MessageInteractionState
import com.mine.mio.feature.chat.message.MessageInteraction
import com.mine.mio.feature.chat.message.MessageScrollController

private const val SampleDetachBandPx = 72f
private const val SampleAttachBandPx = 24f

internal class ChatRowK2State {
    data class Geometry(val topPx: Float, val bottomPx: Float, val viewportHeightPx: Int)
    val firstPlacements = mutableMapOf<RowKey, Geometry>()
    var scene by mutableStateOf(K2Scene.SELECTION)
    var appended by mutableStateOf(0)
    var mode by mutableStateOf(SurfaceSampleMode.SHARED)
    var styleMode by mutableStateOf(SurfaceStyleMode.Plain)
    var away by mutableStateOf(false)
        private set
    var epoch by mutableStateOf(1L)
        private set
    var list by mutableStateOf(LazyListState())
        private set
    val interaction = MessageInteractionState()
    val bridge = ChatLayoutBridge(ConsumerKey("k2", epoch))
    val foreground = mutableStateOf<Any?>(Any())
    var entryKeys by mutableStateOf(emptySet<RowKey>())
        private set
    var receipt by mutableStateOf<LayoutReceipt?>(null)
    var savedAnchor by mutableStateOf<ReadAnchor?>(null)
        private set
    var scroll by mutableStateOf(newScroll(list))
        private set
    private var wasFollowing = true
    private var savedIndex = 0
    private var savedOffset = 0
    private var targetRevision = 0L
    private var targetLength = 0

    val fixture: K2Fixture get() = k2Fixture(scene, appended)

    private fun newScroll(state: LazyListState) = MessageScrollController(state, FollowState(SampleDetachBandPx, SampleAttachBandPx), ListTouchFlag())

    fun select(row: ChatRow, anchor: IntOffset, point: Offset) {
        val fixture = fixture
        scroll.read()
        bridge.invalidateActiveRecovery()
        interaction.open(row.key.toString(), anchor, point)
        interaction.select(interaction.active as MessageInteraction.Menu,
            fixture.messages.single { it.id == row.key.messageId }, fixture.bodies.getValue(row.key.messageId))
    }

    fun append() {
        val old = fixture.rows.mapTo(HashSet()) { it.key }
        appended++
        if (!away) entryKeys = entryKeys + fixture.rows.map { it.key }.filter { it !in old }
    }

    fun resetScene() {
        interaction.active?.let(interaction::close)
        scene = if (scene == K2Scene.SELECTION) K2Scene.TOOLS else K2Scene.SELECTION
        appended = 0
        away = false
        epoch++
        foreground.value = Any()
        entryKeys = emptySet()
        bridge.updateConsumerEpoch(ConsumerKey("k2", epoch))
        list = LazyListState()
        scroll = newScroll(list)
        receipt = null
        savedAnchor = null
        firstPlacements.clear()
    }

    fun depart() {
        if (away) return
        val fixture = fixture
        savedIndex = list.firstVisibleItemIndex
        savedOffset = list.firstVisibleItemScrollOffset
        val row = fixture.rows[savedIndex]
        savedAnchor = ReadAnchor(row.key.messageId, row.key.partKey, row.key.blockSlotId, row.s1Span, viewportOffsetPx = -savedOffset)
        targetRevision = row.payloadRevision
        targetLength = fixture.bodies[row.key.messageId]?.parts?.sumOf { it.length } ?: 0
        wasFollowing = scroll.follow.isFollowing
        interaction.active?.let(interaction::close)
        scroll.foreground = false
        foreground.value = null
        away = true
    }

    fun returnToPage() {
        if (!away) return
        val anchor = checkNotNull(savedAnchor)
        val fixture = fixture
        val index = fixture.rows.indexOfFirst {
            it.key.messageId == anchor.messageId && it.key.partKey == anchor.partKey && it.key.blockSlotId == anchor.blockSlotId
        }
        check(index >= 0)
        epoch++
        bridge.updateConsumerEpoch(ConsumerKey("k2", epoch))
        bridge.beginRecovery(anchor.messageId, 1L, targetRevision, targetLength, anchor, wasFollowing,
            mapOf(fixture.rows[index].key to targetRevision))
        list = LazyListState(index, savedOffset)
        scroll = newScroll(list).also { it.restoreRead(wasFollowing) }
        foreground.value = Any()
        entryKeys = emptySet()
        receipt = null
        away = false
    }

    fun requestBottom() {
        bridge.invalidateActiveRecovery()
        scroll.requestBottom()
    }
}

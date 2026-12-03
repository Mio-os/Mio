package com.mine.mio.core.server

import com.mine.mio.core.domain.session.RuntimeTimelineUpdate
import com.mine.mio.core.domain.session.RuntimeTimelineUpdates
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.server.api.InvalidateScopes
import com.mine.mio.core.server.api.ServerEvent
import com.mine.mio.core.server.api.ServerEventEnvelope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ServerEventBusOrderingTest {

    @Test
    fun singleStreamPreservesOrderAndNeverDropsEndedWhenOverflowed() = runBlocking {
        val bus = ServerEventBus()
        try {
            val gate = CompletableDeferred<Unit>()
            val received = mutableListOf<ServerEventEnvelope>()
            val done = CompletableDeferred<Unit>()

            val collector = launch(start = CoroutineStart.UNDISPATCHED) {
                bus.events.collect { env ->
                    if (received.isEmpty()) gate.await()
                    received += env
                    if (env.event is ServerEvent.DisplayEnded) done.complete(Unit)
                }
            }

            bus.publish(ServerEvent.DisplayStarted("s1", "r1"))
            repeat(700) { idx ->
                bus.publish(ServerEvent.DisplayParts("s1", "r1", listOf(ChatMessagePart.Text("chunk-$idx"))))
            }
            bus.publish(ServerEvent.DisplayEnded("s1", "r1"))

            gate.complete(Unit)
            withTimeout(5_000) { done.await() }
            collector.cancel()

            // 全局 seq 严格单调递增，且 DisplayEnded 绝不超车到最后收到的 DisplayParts 之前
            assertTrue(received.zipWithNext().all { (a, b) -> a.seq < b.seq })
            assertTrue(received.first().event is ServerEvent.DisplayStarted)
            assertTrue(received.last().event is ServerEvent.DisplayEnded)
            val lastParts = received.mapNotNull { it.event as? ServerEvent.DisplayParts }.last()
            assertEquals("chunk-699", (lastParts.parts.single() as ChatMessagePart.Text).content)
        } finally {
            bus.close()
        }
    }

    @Test
    fun bridgeTimelineForwardsChangedAndSegmentCommitWithReplyId() = runBlocking {
        val bus = ServerEventBus()
        val source = MutableSharedFlow<RuntimeTimelineUpdate>(extraBufferCapacity = 8)
        val timeline = object : RuntimeTimelineUpdates {
            override val updates = source.asSharedFlow()
        }
        val received = mutableListOf<ServerEvent.Invalidate>()
        val done = CompletableDeferred<Unit>()

        val bridgeJob = bus.bridgeTimeline(timeline, this)
        val collector = launch(start = CoroutineStart.UNDISPATCHED) {
            bus.events.collect { env ->
                val inv = env.event as? ServerEvent.Invalidate ?: return@collect
                received += inv
                if (received.size == 2) done.complete(Unit)
            }
        }
        try {
            delay(20)
            val committed = com.mine.mio.core.model.ChatMessage(
                id = "seg1",
                role = com.mine.mio.core.model.ChatRole.Assistant,
                parts = listOf(ChatMessagePart.Text("done")),
                slotId = "seg1",
                createdAt = 100L,
                finishedAt = 200L,
            )
            source.tryEmit(RuntimeTimelineUpdate(sessionId = "s1"))
            source.tryEmit(
                RuntimeTimelineUpdate(
                    sessionId = "s1",
                    replyId = "seg1",
                    parts = committed.parts,
                    committedMessage = committed,
                    slotVersions = listOf("seg0", "seg1"),
                ),
            )
            withTimeout(3_000) { done.await() }

            assertEquals(InvalidateScopes.MESSAGES, received[0].scope)
            assertEquals("s1", received[0].id)
            assertEquals(null, received[0].replyId)
            assertEquals(null, received[0].message)

            assertEquals(InvalidateScopes.MESSAGES, received[1].scope)
            assertEquals("s1", received[1].id)
            assertEquals("seg1", received[1].replyId)
            assertEquals(committed, received[1].message)
            assertEquals(listOf("seg0", "seg1"), received[1].versions)
        } finally {
            collector.cancel()
            bridgeJob.cancel()
            bus.close()
        }
    }

    @Test
    fun wedgedSlowSubscriberNeverBlocksHealthySubscriber() = runBlocking {
        val bus = ServerEventBus()
        try {
            val wedgedForever = CompletableDeferred<Unit>()
            val healthyReceived = mutableListOf<ServerEventEnvelope>()
            val healthyDone = CompletableDeferred<Unit>()

            val slowCollector = launch(start = CoroutineStart.UNDISPATCHED) {
                bus.events.collect { wedgedForever.await() }
            }
            val healthyCollector = launch(start = CoroutineStart.UNDISPATCHED) {
                bus.events.collect { env ->
                    healthyReceived += env
                    if (env.event is ServerEvent.DisplayEnded) healthyDone.complete(Unit)
                }
            }

            bus.publish(ServerEvent.DisplayStarted("s1", "r1"))
            repeat(700) { idx ->
                bus.publish(ServerEvent.DisplayParts("s1", "r1", listOf(ChatMessagePart.Text("part-$idx"))))
            }
            bus.publish(ServerEvent.DisplayEnded("s1", "r1"))

            withTimeout(2_000) { healthyDone.await() }
            healthyCollector.cancel()
            slowCollector.cancel()

            assertTrue(healthyReceived.first().event is ServerEvent.DisplayStarted)
            assertTrue(healthyReceived.last().event is ServerEvent.DisplayEnded)
            val lastParts = healthyReceived.mapNotNull { it.event as? ServerEvent.DisplayParts }.last()
            assertEquals("part-699", (lastParts.parts.single() as ChatMessagePart.Text).content)
        } finally {
            bus.close()
        }
    }
}

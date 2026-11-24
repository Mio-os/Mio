package com.mine.mio.core.automation.trigger

import com.mine.mio.core.domain.repository.AutomationRepository
import com.mine.mio.core.model.AutomationRecipe
import com.mine.mio.core.model.AutomationTask
import com.mine.mio.core.model.AutomationTrigger
import com.mine.mio.core.model.DispatchMode
import java.lang.reflect.Proxy
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ScheduledClaimCancellationAuditTest {
    @Test
    fun `caller cancellation cannot lose delivery ownership or duplicate an in flight recipe`() = runBlocking {
        val now = System.currentTimeMillis()
        val due = AutomationTask("due", "Due recipe", anchorType = "SESSION", anchorId = "s",
            triggers = listOf(AutomationTrigger.At(now - 1_000)), nextFireAt = now - 1_000,
            recipe = AutomationRecipe("Run work", DispatchMode.SILENT))
        val needsSchedule = AutomationTask("new", "New timer", anchorType = "SESSION", anchorId = "other",
            triggers = listOf(AutomationTrigger.At(now + 60_000)), nextFireAt = null)
        val state = MutableStateFlow(listOf(due, needsSchedule))
        val advancing = CompletableDeferred<Unit>()
        val releaseSchedule = CompletableDeferred<Unit>()
        val scheduleFinished = CompletableDeferred<Unit>()
        val releaseDelivery = CompletableDeferred<Unit>()
        val deliveryFinished = CompletableDeferred<Unit>()
        val unused = Proxy.newProxyInstance(AutomationRepository::class.java.classLoader,
            arrayOf(AutomationRepository::class.java)) { _, method, _ -> error(method.name) } as AutomationRepository
        val repository = object : AutomationRepository by unused {
            override val tasks = state
            override suspend fun advanceSchedule(task: AutomationTask, nextFireAt: Long?, firedAt: Long?): Boolean {
                check(task.id == needsSchedule.id)
                advancing.complete(Unit)
                releaseSchedule.await()
                scheduleFinished.complete(Unit)
                return true
            }
        }
        var deliveries = 0
        val engine = TimeTriggerEngine(repository, onFire = {}, onDeliveryDue = { _, _, _ ->
            deliveries++
            releaseDelivery.await()
            deliveryFinished.complete(Unit)
        })
        val caller = async(start = CoroutineStart.UNDISPATCHED) { engine.tickNow(); awaitCancellation() }
        try {
            withTimeout(2_000) { advancing.await() }
            // The wakeup caller can stop while delivery and another task's Room claim are pending.
            caller.cancelAndJoin()
            assertEquals(1, deliveries, "An earlier due task must already belong to its delivery worker")
            state.value = listOf(due)
            engine.tickNow()
            assertEquals(1, deliveries, "A concurrent scan must not deliver an in-flight task twice")
        } finally {
            caller.cancelAndJoin()
            releaseSchedule.complete(Unit)
            releaseDelivery.complete(Unit)
            withTimeoutOrNull(2_000) { scheduleFinished.await(); deliveryFinished.await() }
        }
    }

    @Test
    fun `cancelled snapshot read leaves the due task retryable`() = runBlocking {
        val due = dueTask()
        val reading = CompletableDeferred<Unit>()
        var reads = 0
        val repository = object : AutomationRepository by unusedRepository() {
            override val tasks = flow {
                if (reads++ == 0) {
                    reading.complete(Unit)
                    awaitCancellation()
                }
                emit(listOf(due))
            }
        }
        var deliveries = 0
        val engine = TimeTriggerEngine(repository, onFire = {}, onDeliveryDue = { _, _, _ -> deliveries++ })
        val scan = async(start = CoroutineStart.UNDISPATCHED) { engine.tickNow() }
        reading.await()
        scan.cancelAndJoin()
        engine.tickNow()
        assertEquals(1, deliveries)
    }

    @Test
    fun `failed or cancelled delivery releases its slot for a later retry`() = runBlocking {
        for (cancel in listOf(false, true)) {
            val repository = object : AutomationRepository by unusedRepository() {
                override val tasks = flowOf(listOf(dueTask()))
            }
            var attempts = 0
            val engine = TimeTriggerEngine(repository, onFire = {}, onDeliveryDue = { _, _, _ ->
                if (++attempts == 1) {
                    if (cancel) throw CancellationException("claim cancelled")
                    else error("claim storage unavailable")
                }
            })
            engine.tickNow()
            engine.tickNow()
            assertEquals(2, attempts)
        }
    }

    @Test
    fun `legacy schedule claim and fire share ownership across caller cancellation`() = runBlocking {
        val due = dueTask().copy(recipe = null)
        val state = MutableStateFlow(listOf(due))
        val claiming = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val fired = CompletableDeferred<Unit>()
        var claims = 0
        var deliveries = 0
        val repository = object : AutomationRepository by unusedRepository() {
            override val tasks = state
            override suspend fun advanceSchedule(task: AutomationTask, nextFireAt: Long?, firedAt: Long?): Boolean {
                claims++
                claiming.complete(Unit)
                release.await()
                state.value = listOf(task.copy(nextFireAt = nextFireAt))
                return true
            }
        }
        val engine = TimeTriggerEngine(repository, onFire = { deliveries++; fired.complete(Unit) })
        val caller = async(start = CoroutineStart.UNDISPATCHED) { engine.tickNow(); awaitCancellation() }
        try {
            withTimeout(2_000) { claiming.await() }
            caller.cancelAndJoin()
            engine.tickNow()
            assertEquals(1, claims)
            release.complete(Unit)
            withTimeout(2_000) { fired.await() }
            engine.tickNow()
            assertEquals(1, deliveries, "An accepted legacy claim must fire once even after its wakeup caller stops")
        } finally {
            caller.cancelAndJoin()
            release.complete(Unit)
        }
    }

    private fun dueTask(): AutomationTask {
        val at = System.currentTimeMillis() - 1_000
        return AutomationTask("due", "Due", anchorType = "SESSION", anchorId = "s",
            triggers = listOf(AutomationTrigger.At(at)), nextFireAt = at,
            recipe = AutomationRecipe("Run work", DispatchMode.SILENT))
    }

    private fun unusedRepository() = Proxy.newProxyInstance(AutomationRepository::class.java.classLoader,
        arrayOf(AutomationRepository::class.java)) { _, method, _ -> error(method.name) } as AutomationRepository
}

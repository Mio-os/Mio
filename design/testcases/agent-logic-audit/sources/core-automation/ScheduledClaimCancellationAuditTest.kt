package com.mine.mio.core.automation.trigger

import com.mine.mio.core.domain.repository.AutomationRepository
import com.mine.mio.core.model.AutomationRecipe
import com.mine.mio.core.model.AutomationTask
import com.mine.mio.core.model.AutomationTrigger
import com.mine.mio.core.model.DispatchMode
import java.lang.reflect.Proxy
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ScheduledClaimCancellationAuditTest {
    @Test
    fun `cancelled scan does not permanently reserve an undispatched recipe`() = runBlocking {
        val now = System.currentTimeMillis()
        val due = AutomationTask("due", "Due recipe", anchorType = "SESSION", anchorId = "s",
            triggers = listOf(AutomationTrigger.At(now - 1_000)), nextFireAt = now - 1_000,
            recipe = AutomationRecipe("Run work", DispatchMode.SILENT))
        val needsSchedule = AutomationTask("new", "New timer", anchorType = "SESSION", anchorId = "other",
            triggers = listOf(AutomationTrigger.At(now + 60_000)), nextFireAt = null)
        val state = MutableStateFlow(listOf(due, needsSchedule))
        val advancing = CompletableDeferred<Unit>()
        val unused = Proxy.newProxyInstance(AutomationRepository::class.java.classLoader,
            arrayOf(AutomationRepository::class.java)) { _, method, _ -> error(method.name) } as AutomationRepository
        val repository = object : AutomationRepository by unused {
            override val tasks = state
            override suspend fun advanceSchedule(task: AutomationTask, nextFireAt: Long?, firedAt: Long?): Boolean {
                check(task.id == needsSchedule.id)
                advancing.complete(Unit)
                // A cancellable Room operation in a later task, before pending deliveries launch.
                awaitCancellation()
            }
        }
        var deliveries = 0
        val engine = TimeTriggerEngine(repository, onFire = {}, onDeliveryDue = { _, _, _ -> deliveries++ })
        val scan = async(start = CoroutineStart.UNDISPATCHED) { engine.tickNow() }
        advancing.await()
        // AutomationWakeupJob.onStopJob cancels the scan's caller in exactly this way.
        scan.cancelAndJoin()
        assertEquals(0, deliveries)

        state.value = listOf(due)
        engine.tickNow()
        assertEquals(1, deliveries,
            "A later scan must retry the due recipe; cancelled pre-dispatch reservations must be released")
    }
}

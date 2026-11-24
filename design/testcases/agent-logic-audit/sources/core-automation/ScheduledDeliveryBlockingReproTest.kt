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
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ScheduledDeliveryBlockingReproTest {
    @Test
    fun `a running scheduled recipe must not block another sessions due delivery`() = runBlocking {
        val due = System.currentTimeMillis() - 1_000L
        fun task(id: String) = AutomationTask(
            id, id, anchorType = "SESSION", anchorId = "session-$id",
            triggers = listOf(AutomationTrigger.At(due)), nextFireAt = due,
            recipe = AutomationRecipe("Run scheduled work", DispatchMode.SILENT),
        )
        val proxy = Proxy.newProxyInstance(
            AutomationRepository::class.java.classLoader, arrayOf(AutomationRepository::class.java),
        ) { _, method, _ -> error("Unexpected call: ${method.name}") } as AutomationRepository
        val repository = object : AutomationRepository by proxy {
            override val tasks = flowOf(listOf(task("first"), task("second")))
        }
        val releaseFirst = CompletableDeferred<Unit>()
        val delivered = mutableListOf<String>()
        val engine = TimeTriggerEngine(repository, onFire = {}, onDeliveryDue = { task, _, _ ->
            delivered += task.id
            // Production recipe dispatch also awaits AutomationTurnPort.submit until the run finishes.
            if (task.id == "first") releaseFirst.await()
        })
        val tick = async(start = CoroutineStart.UNDISPATCHED) { engine.tickNow() }
        try {
            yield()
            assertEquals(listOf("first", "second"), delivered,
                "Due work in another session must start while the first model task is still running")
        } finally {
            releaseFirst.complete(Unit)
            tick.await()
        }
    }
}

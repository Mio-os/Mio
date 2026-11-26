package com.mine.mio.core.contentui

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Test
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.CountDownLatch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.StandardTestDispatcher
import org.junit.jupiter.api.Assertions.assertEquals

class ContentSessionConcurrencyTest {
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test fun aLateWakeupCannotReplaceTheQueuedNewerSource() = runTest {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val caller = Executors.newSingleThreadExecutor()
        val session = ContentSession(backgroundScope, object : ContentCompiler<String> {
            override fun cached(request: ContentRequest): String? {
                if (request.input.text == "a") { entered.countDown(); check(release.await(2, TimeUnit.SECONDS)) }
                return null
            }
            override suspend fun prepare(request: ContentRequest) = request.input.text
        }, StandardTestDispatcher(testScheduler))
        try {
            val first = caller.submit { session.update(ContentInput("same", "a", false)) }
            check(entered.await(2, TimeUnit.SECONDS))
            session.update(ContentInput("same", "ab", false))
            release.countDown(); first.get(2, TimeUnit.SECONDS)
            runCurrent()
            assertEquals("ab", session.state.value.committed?.value)
        } finally { release.countDown(); session.close(); caller.shutdownNow() }
    }
    @Test fun collectorCanDisposeTheSessionWithoutWaitingForTheCommitNotificationLock() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val closeThread = Executors.newSingleThreadExecutor()
        val completed = CompletableDeferred<Unit>()
        val session = ContentSession(scope, ContentCompiler<String> { it.input.text })
        val collector = scope.launch(Dispatchers.Unconfined) {
            session.state.collect { state ->
                if (state.committed != null) {
                    try {
                        closeThread.submit { session.close() }.get(2, TimeUnit.SECONDS)
                        completed.complete(Unit)
                    } catch (failure: Exception) { completed.completeExceptionally(failure) }
                }
            }
        }
        try {
            session.update(ContentInput("dispose-race", "ready"))
            withTimeout(5000) { completed.await() }
        } finally {
            collector.cancel(); session.close(); scope.cancel(); closeThread.shutdownNow()
        }
    }
}

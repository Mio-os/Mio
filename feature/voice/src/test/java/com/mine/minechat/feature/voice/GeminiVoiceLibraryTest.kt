package com.mine.minechat.feature.voice

import com.mine.minechat.core.domain.repository.*
import com.mine.minechat.core.model.VoiceProfile
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class GeminiVoiceLibraryTest {
    private val profile = VoiceProfile(id = "a")
    private val voice = GeminiVoice("voice_1", "同名", "replicated")

    @Test fun replicationKeepsRemoteSuccessAndBlocksDuplicateSubmissions() = runTest {
        var calls = 0
        val api = object : GeminiVoicesRepository {
            override suspend fun list(profile: VoiceProfile) = listOf(voice)
            override suspend fun replicate(profile: VoiceProfile, name: String, sample: ByteArray, consent: ByteArray): GeminiVoice {
                calls++
                yield()
                if (name == "unknown") throw VoiceCreationUnconfirmed()
                return voice
            }
        }
        var allowSave = false
        val library = GeminiVoiceLibrary(this, api, profile) { _, _ -> allowSave }
        fun submit(name: String) = library.replicate(name, byteArrayOf(1), byteArrayOf(2))
        submit("new")
        submit("duplicate")
        advanceUntilIdle()
        assertEquals(1, calls)
        assertEquals(listOf(voice), library.ui.value.voices)
        assertTrue("已保存到云端" in library.ui.value.error)
        allowSave = true
        library.choose(voice)
        advanceUntilIdle()
        assertEquals(VoicePanel.Closed, library.ui.value.panel)
        submit("unknown")
        advanceUntilIdle()
        assertTrue(library.ui.value.needsRefresh)
        submit("again")
        advanceUntilIdle()
        assertEquals(2, calls)
        library.refresh()
        advanceUntilIdle()
        assertFalse(library.ui.value.needsRefresh)
        submit("success")
        advanceUntilIdle()
        assertEquals(VoicePanel.Closed, library.ui.value.panel)
        assertEquals(3, calls)
    }

    @Test fun dismissingSubmittedCreationRequiresRefresh() = runTest {
        val api = object : GeminiVoicesRepository {
            override suspend fun list(profile: VoiceProfile) = emptyList<GeminiVoice>()
            override suspend fun replicate(profile: VoiceProfile, name: String, sample: ByteArray, consent: ByteArray): GeminiVoice =
                awaitCancellation()
        }
        val library = GeminiVoiceLibrary(this, api, profile) { _, _ -> error("unexpected selection") }
        library.open(VoicePanel.Replication)
        library.replicate("复刻", byteArrayOf(1), byteArrayOf(2))
        runCurrent()
        library.dismiss(VoicePanel.Picker)
        advanceUntilIdle()
        assertFalse(library.ui.value.busy)
        assertTrue(library.ui.value.needsRefresh)
        assertEquals(VoicePanel.Picker, library.ui.value.panel)
    }

    @Test fun refreshDoesNotSelectAndDisposedConnectionDropsLateResponse() = runTest {
        val result = CompletableDeferred<List<GeminiVoice>>()
        val api = object : GeminiVoicesRepository {
            override suspend fun list(profile: VoiceProfile) = result.await()
            override suspend fun replicate(profile: VoiceProfile, name: String, sample: ByteArray, consent: ByteArray) = error("unused")
        }
        var selected = 0
        val owner = CoroutineScope(coroutineContext + Job())
        val old = GeminiVoiceLibrary(owner, api, profile) { _, _ -> selected++; true }
        old.refresh()
        runCurrent()
        owner.cancel()
        result.complete(listOf(voice))
        advanceUntilIdle()
        assertNull(old.ui.value.voices)
        val fresh = GeminiVoiceLibrary(this, api, profile.copy(apiKey = "other")) { _, _ -> selected++; true }
        fresh.refresh()
        advanceUntilIdle()
        assertEquals(listOf(voice), fresh.ui.value.voices)
        assertEquals(0, selected)
        fresh.choose(voice)
        advanceUntilIdle()
        assertEquals(1, selected)
    }
}

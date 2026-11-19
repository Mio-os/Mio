package com.mine.minechat.feature.voice

import com.mine.minechat.core.audio.VoiceSampleKind
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class VoiceSampleDraftTest {
    @Test fun importsBothSlotsAndKeepsValidSampleOnFailedReplacement() = runTest {
        val draft = VoiceSampleDraft(this)
        val reference = ByteArray(44 + 480000)
        val consent = ByteArray(44 + 48000)
        draft.error = "未获得录音权限"
        draft.import(VoiceSampleKind.Reference) { reference }
        advanceUntilIdle()
        draft.import(VoiceSampleKind.Consent) { consent }
        advanceUntilIdle()
        assertSame(reference, draft.sample)
        assertSame(consent, draft.consent)
        assertEquals("", draft.error)
        draft.import(VoiceSampleKind.Reference) { ByteArray(0) }
        advanceUntilIdle()
        assertSame(reference, draft.sample)
        assertTrue(draft.error.isNotEmpty())
    }

    @Test fun dismissCancelsImportBeforeDraftIsUpdated() = runTest {
        val scope = CoroutineScope(coroutineContext + Job())
        val draft = VoiceSampleDraft(scope)
        val deferred = CompletableDeferred<ByteArray>()
        draft.import(VoiceSampleKind.Consent) { deferred.await() }
        runCurrent()
        scope.cancel()
        deferred.complete(ByteArray(48))
        advanceUntilIdle()
        assertNull(draft.consent)
        assertNull(draft.active)
    }
}

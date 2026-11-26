package com.mine.mio.core.contentui

import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class PreparedCodeStoreTest {
    @Test fun exactPreparedCodeSurvivesADifferentDisplayIdentity() = runTest {
        val source = "{\"remount_unique_fixture\": [1, 2]}"
        val first = ContentRequest(ContentInput("first", source, true), 1, 1)
        val prepared = JsonContentCompiler.prepare(first)
        val returned = first.copy(input = first.input.copy(documentKey = "returned", sourceFinished = true))
        assertSame(prepared, JsonContentCompiler.cached(returned))
        assertNull(JsonContentCompiler.cached(returned.copy(input = returned.input.copy(text = source + " "))))
    }

    @Test fun streamingDraftDoesNotEnterTheFinishedCodeCache() = runTest {
        val source = "{\"draft_fixture\":1}"
        val draft = JsonContentCompiler.prepare(ContentRequest(ContentInput("draft", source, false), 1, 1))
        assertNull(JsonContentCompiler.cached(ContentRequest(ContentInput("returned", source, true), 1, 1)))
        assertSame(draft, JsonContentCompiler.cached(ContentRequest(ContentInput("draft", source, true), 1, 2)))
        assertSame(draft, JsonContentCompiler.cached(ContentRequest(ContentInput("returned", source, true), 1, 1)))
    }

    @Test fun bytesAndEntryCountBoundTheCacheAndAccessRefreshesItsOrder() {
        val store = PreparedCodeStore(maxBytes = 16, maxEntries = 2)
        val a = PreparedCode("aa", "aa", "json")
        val b = PreparedCode("bb", "bb", "json")
        store.put(a); store.put(b)
        assertSame(a, store.get("aa"))
        store.put(PreparedCode("cc", "cc", "json"))
        assertNull(store.get("bb"))
        store.put(PreparedCode("large", "formatted text exceeds the byte budget", "json"))
        assertNull(store.get("large"))
        assertSame(a, store.get("aa"))
    }
}

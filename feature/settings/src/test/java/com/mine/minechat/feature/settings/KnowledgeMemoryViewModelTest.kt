package com.mine.minechat.feature.settings

import androidx.lifecycle.SavedStateHandle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class KnowledgeMemoryViewModelTest {
    @BeforeEach
    fun setUp() { Dispatchers.setMain(UnconfinedTestDispatcher()) }

    @AfterEach
    fun tearDown() { Dispatchers.resetMain() }

    @Test
    fun oldMemoryEntryStartsOnMemory() {
        val model = KnowledgeMemoryViewModel(1, SavedStateHandle())
        assertEquals(1, model.uiState.value.selectedTab)
    }

    @Test
    fun restoredSelectionTakesPrecedenceOverEntryDefault() {
        val saved = SavedStateHandle()
        val first = KnowledgeMemoryViewModel(0, saved)
        first.selectTab(1)
        assertEquals(1, first.uiState.value.selectedTab)
        val restored = KnowledgeMemoryViewModel(0, SavedStateHandle(mapOf("selectedTab" to saved.get<Int>("selectedTab"))))
        assertEquals(1, restored.uiState.value.selectedTab)
    }

    @Test
    fun settingsEntryStartsOnKnowledge() {
        assertEquals(0, KnowledgeMemoryViewModel(0, SavedStateHandle()).uiState.value.selectedTab)
    }
}

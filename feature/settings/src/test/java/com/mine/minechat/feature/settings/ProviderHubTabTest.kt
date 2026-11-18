package com.mine.minechat.feature.settings

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ProviderHubTabTest {
    @Test
    fun `four peer tabs use a three item window`() {
        assertEquals(listOf("GENERAL", "IMAGE", "ASR", "TTS"), ProviderHubTab.entries.map { it.name })
        assertEquals(3, ProviderHubVisibleTabs)
    }

    @Test
    fun `add always dispatches once to the current capability after any tab change`() {
        for (first in ProviderHubTab.entries) for (second in ProviderHubTab.entries) {
            val calls = mutableListOf<String>()
            for (tab in listOf(first, second)) {
                tab.create({ calls.add("GENERAL") }, { calls.add("IMAGE") }, { calls.add(it.name) })
            }
            assertEquals(listOf(first.name, second.name), calls)
        }
    }
}

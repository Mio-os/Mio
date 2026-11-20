package com.mine.minechat.feature.chat.message.parts

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class WorkspaceChangePageTest {
    @Test fun showsThreeInitiallyAndAddsAtMostThreePerTap() {
        for ((total, expected) in mapOf(2 to listOf(2), 3 to listOf(3), 5 to listOf(3,5), 8 to listOf(3,6,8))) {
            val counts = mutableListOf<Int>()
            var shown = 0
            while (nextChangePage(shown, total) > 0) {
                shown += nextChangePage(shown, total)
                counts.add(shown)
            }
            assertEquals(expected, counts)
        }
    }
}

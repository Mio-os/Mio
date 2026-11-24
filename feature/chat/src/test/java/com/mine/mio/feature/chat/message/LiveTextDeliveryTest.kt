package com.mine.mio.feature.chat.message

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveTextDeliveryTest {
    @Test fun aParsedPrefixCanAdvanceWhileANewerSnapshotIsStillParsing() {
        val delivery = LiveTextDelivery().apply {
            source = "already parsed"
            presented = 4
            measured = 4
            settled = true
        }
        assertTrue(delivery.canAdvance("already parsed plus newer input"))
        assertFalse(delivery.canAdvance("replaced input"))
        delivery.settled = false
        assertFalse(delivery.canAdvance("already parsed plus newer input"))
        delivery.settled = true
        delivery.presented = 8
        assertFalse(delivery.canAdvance("already parsed plus newer input"))
    }
}

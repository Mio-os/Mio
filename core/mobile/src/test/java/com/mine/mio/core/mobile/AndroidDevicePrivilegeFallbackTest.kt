package com.mine.mio.core.mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AndroidDevicePrivilegeFallbackTest {

    @Test
    fun parseForegroundComponent_parsesWindowAndActivityDumps() {
        val winOut = "  mCurrentFocus=Window{fa0b0ca u0 com.topjohnwu.magisk/com.topjohnwu.magisk.ui.MainActivity}\n"
        assertEquals(
            "com.topjohnwu.magisk" to "com.topjohnwu.magisk.ui.MainActivity",
            AndroidDevicePrivilegeFallback.parseForegroundComponent(winOut),
        )

        val shortAct = "  mResumedActivity: ActivityRecord{abc u0 com.mine.mio/.MainActivity t12}"
        assertEquals(
            "com.mine.mio" to "com.mine.mio.MainActivity",
            AndroidDevicePrivilegeFallback.parseForegroundComponent(shortAct),
        )

        assertNull(AndroidDevicePrivilegeFallback.parseForegroundComponent("mCurrentFocus=null"))
    }

    @Test
    fun parseWmSize_prefersOverrideOverPhysical() {
        assertEquals(
            1080 to 2400,
            AndroidDevicePrivilegeFallback.parseWmSize("Physical size: 1080x2400\n"),
        )
        assertEquals(
            720 to 1600,
            AndroidDevicePrivilegeFallback.parseWmSize("Physical size: 1080x2400\nOverride size: 720x1600\n"),
        )
        assertNull(AndroidDevicePrivilegeFallback.parseWmSize("unknown"))
    }
}

package com.mine.minechat.feature.chat.component

import com.mine.minechat.core.model.DaylightSchedule
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class DayNightSkyTest {

    @Test
    fun defaultBoundariesAreSixAndEighteen() {
        assertEquals(360f, DEFAULT_SUNRISE_MINUTE_OF_DAY)
        assertEquals(1080f, DEFAULT_SUNSET_MINUTE_OF_DAY)
        assertEquals("06:00", formatHhMm(DaylightSchedule.Default.sunriseMinute))
        assertEquals("18:00", formatHhMm(DaylightSchedule.Default.sunsetMinute))
        assertEquals("00:00", formatHhMm(0f))
    }

    @Test
    fun exactBoundaryAndMidpointProgressAreAccurate() {
        val exactSunrise = dayNightAt(6 * 60f)
        assertFalse(exactSunrise.isNight)
        assertEquals(0f, exactSunrise.progress, 1e-4f)

        val noon = dayNightAt(12 * 60f)
        assertFalse(noon.isNight)
        assertEquals(0.5f, noon.progress, 1e-4f)

        val exactSunset = dayNightAt(18 * 60f)
        assertTrue(exactSunset.isNight)
        assertEquals(0f, exactSunset.progress, 1e-4f)

        val midnight = dayNightAt(0f)
        assertTrue(midnight.isNight)
        assertEquals(0.5f, midnight.progress, 1e-4f)
    }

    @Test
    fun dynamicSunriseSunsetDrivesSegmentAndProgress() {
        // 自定义日出 05:00（300m）、日落 19:00（1140m）→ 日长 840m，12:00（720m）正好过半
        val noon = dayNightAt(minuteOfDay = 720f, sunriseMinute = 300f, sunsetMinute = 1140f)
        assertFalse(noon.isNight)
        assertEquals(0.5f, noon.progress, 1e-4f)

        // 05:30 在动态日出 05:00 下已属白天（默认 06:00 下仍属黑夜）
        assertFalse(dayNightAt(minuteOfDay = 330f, sunriseMinute = 300f, sunsetMinute = 1140f).isNight)
        assertTrue(dayNightAt(minuteOfDay = 330f).isNight)
    }
}

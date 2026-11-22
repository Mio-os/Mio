package com.mine.minechat.core.domain.daylight

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs

class SolarCalculatorTest {

    @Test
    fun beijingSummerAndWinterSolsticeWithinAstronomicalBounds() {
        val zone = ZoneId.of("Asia/Shanghai")
        // 北京（39.90°N, 116.41°E）：夏至日出约 04:45（285m）、日落约 19:46（1186m）
        val summer = SolarCalculator.calculate(LocalDate.of(2026, 6, 21), 39.90, 116.41, zone)
        assertNotNull(summer)
        assertTrue(summer!!.localized)
        assertTrue(abs(summer.sunriseMinute - (4 * 60 + 45)) <= 3f, "Beijing summer sunrise=${summer.sunriseMinute}")
        assertTrue(abs(summer.sunsetMinute - (19 * 60 + 46)) <= 3f, "Beijing summer sunset=${summer.sunsetMinute}")

        // 北京冬至：日出约 07:33（453m）、日落约 16:53（1013m）
        val winter = SolarCalculator.calculate(LocalDate.of(2026, 12, 21), 39.90, 116.41, zone)
        assertNotNull(winter)
        assertTrue(abs(winter!!.sunriseMinute - (7 * 60 + 33)) <= 3f, "Beijing winter sunrise=${winter.sunriseMinute}")
        assertTrue(abs(winter.sunsetMinute - (16 * 60 + 53)) <= 3f, "Beijing winter sunset=${winter.sunsetMinute}")
    }

    @Test
    fun shanghaiEquinoxAndSouthernHemisphereAndDst() {
        // 上海春分（31.23°N, 121.47°E）：约 05:57 / 18:06
        val shanghai = SolarCalculator.calculate(
            LocalDate.of(2026, 3, 20),
            31.23,
            121.47,
            ZoneId.of("Asia/Shanghai"),
        )
        assertNotNull(shanghai)
        assertTrue(abs(shanghai!!.sunriseMinute - (5 * 60 + 57)) <= 4f, "Shanghai equinox sunrise=${shanghai.sunriseMinute}")
        assertTrue(abs(shanghai.sunsetMinute - (18 * 60 + 6)) <= 4f, "Shanghai equinox sunset=${shanghai.sunsetMinute}")

        // 纽约夏令时（40.71°N, -74.01°W，EDT=UTC-4）：6月21日约 05:25 / 20:31
        val nyc = SolarCalculator.calculate(
            LocalDate.of(2026, 6, 21),
            40.71,
            -74.01,
            ZoneId.of("America/New_York"),
        )
        assertNotNull(nyc)
        assertTrue(abs(nyc!!.sunriseMinute - (5 * 60 + 25)) <= 4f, "NYC summer sunrise=${nyc.sunriseMinute}")
        assertTrue(abs(nyc.sunsetMinute - (20 * 60 + 31)) <= 4f, "NYC summer sunset=${nyc.sunsetMinute}")

        // 悉尼南半球冬至（-33.87°S, 151.21°E，AEST=UTC+10）：6月21日约 07:00 / 16:54
        val sydney = SolarCalculator.calculate(
            LocalDate.of(2026, 6, 21),
            -33.87,
            151.21,
            ZoneId.of("Australia/Sydney"),
        )
        assertNotNull(sydney)
        assertTrue(abs(sydney!!.sunriseMinute - (7 * 60 + 0)) <= 4f, "Sydney winter sunrise=${sydney.sunriseMinute}")
        assertTrue(abs(sydney.sunsetMinute - (16 * 60 + 54)) <= 4f, "Sydney winter sunset=${sydney.sunsetMinute}")
    }

    @Test
    fun polarDayPolarNightAndInvalidCoordinatesReturnNull() {
        val utc = ZoneId.of("UTC")
        // 朗伊尔城（78.22°N）：夏至极昼、冬至极夜均无日出日落
        assertNull(SolarCalculator.calculate(LocalDate.of(2026, 6, 21), 78.22, 15.63, utc))
        assertNull(SolarCalculator.calculate(LocalDate.of(2026, 12, 21), 78.22, 15.63, utc))
        assertNull(SolarCalculator.calculate(LocalDate.of(2026, 6, 21), 95.0, 0.0, utc))
        assertNull(SolarCalculator.calculate(LocalDate.of(2026, 6, 21), Double.NaN, 116.0, utc))
    }

    @Test
    fun roundCoarseCoordinateAndHaversineDistance() {
        assertEquals(31.23, SolarCalculator.roundCoarseCoordinate(31.23456), 1e-9)
        assertEquals(-74.01, SolarCalculator.roundCoarseCoordinate(-74.006), 1e-9)

        // 北京 ↔ 上海约 1068 km
        val km = SolarCalculator.haversineKm(39.90, 116.41, 31.23, 121.47)
        assertTrue(km in 1050.0..1090.0, "Beijing-Shanghai distance=$km")
        assertEquals(0.0, SolarCalculator.haversineKm(31.23, 121.47, 31.23, 121.47), 1e-6)
    }
}

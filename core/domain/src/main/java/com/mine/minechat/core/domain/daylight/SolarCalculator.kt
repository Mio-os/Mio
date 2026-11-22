package com.mine.minechat.core.domain.daylight

import com.mine.minechat.core.model.DaylightSchedule
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.round
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

// 本地太阳位置与日出日落计算（NOAA 天文算法，零网络、误差约 ±1 分钟；极昼/极夜返回 null 交调用方回退默认 06:00/18:00）。
object SolarCalculator {

    private const val MINUTES_PER_DAY = 1440.0
    private const val ZENITH_DEG = 90.833 // 太阳半径 16' + 大气折射 34'
    private const val EARTH_RADIUS_KM = 6371.0
    private const val EPOCH_JD_MIDNIGHT = 2440587.5 // 1970-01-01 00:00 UTC

    fun calculate(
        date: LocalDate,
        latitude: Double,
        longitude: Double,
        zone: ZoneId = ZoneId.systemDefault(),
    ): DaylightSchedule? {
        if (!latitude.isFinite() || !longitude.isFinite()) return null
        if (latitude !in -90.0..90.0 || longitude !in -180.0..180.0) return null

        val offsetMinutes = date.atTime(12, 0).atZone(zone).offset.totalSeconds / 60.0
        val jdMidnightUtc = date.toEpochDay() + EPOCH_JD_MIDNIGHT
        val jdLocalNoon = jdMidnightUtc + (720.0 - offsetMinutes) / MINUTES_PER_DAY

        val initial = solveAt(jdLocalNoon, latitude, longitude, offsetMinutes) ?: return null
        // 以初算日出/日落时刻各自迭代一次，把赤纬和均时差日内漂移收进 ~10 秒内
        val refinedRise = solveAt(
            jdMidnightUtc + (initial.sunriseMin - offsetMinutes) / MINUTES_PER_DAY,
            latitude,
            longitude,
            offsetMinutes,
        )?.sunriseMin ?: initial.sunriseMin
        val refinedSet = solveAt(
            jdMidnightUtc + (initial.sunsetMin - offsetMinutes) / MINUTES_PER_DAY,
            latitude,
            longitude,
            offsetMinutes,
        )?.sunsetMin ?: initial.sunsetMin

        val sunrise = normalizeMinute(refinedRise)
        val sunset = normalizeMinute(refinedSet)
        if (!sunrise.isFinite() || !sunset.isFinite() || sunrise == sunset) return null
        return DaylightSchedule(
            sunriseMinute = sunrise,
            sunsetMinute = sunset,
            localized = true,
        )
    }

    // 粗定位坐标脱敏兼防抖：保留两位小数（约 1.1 km 精度）
    fun roundCoarseCoordinate(value: Double): Double = round(value * 100.0) / 100.0

    // 两点球面大圆距离（km），用于判断跨城位移
    fun haversineKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val dLat = toRad(lat2 - lat1)
        val dLon = toRad(lon2 - lon1)
        val a = sin(dLat / 2.0).let { it * it } +
            cos(toRad(lat1)) * cos(toRad(lat2)) * sin(dLon / 2.0).let { it * it }
        val c = 2.0 * atan2(sqrt(a.coerceIn(0.0, 1.0)), sqrt((1.0 - a).coerceIn(0.0, 1.0)))
        return EARTH_RADIUS_KM * c
    }

    private data class SolarPass(val sunriseMin: Double, val sunsetMin: Double)

    private fun solveAt(
        jd: Double,
        latitude: Double,
        longitude: Double,
        offsetMinutes: Double,
    ): SolarPass? {
        val t = (jd - 2451545.0) / 36525.0
        val l0 = ((280.46646 + t * (36000.76983 + 0.0003032 * t)) % 360.0 + 360.0) % 360.0
        val m = 357.52911 + t * (35999.05029 - 0.0001537 * t)
        val e = 0.016708634 - t * (0.000042037 + 0.0000001267 * t)
        val mRad = toRad(m)
        val c = sin(mRad) * (1.914602 - t * (0.004817 + 0.000014 * t)) +
            sin(2.0 * mRad) * (0.019993 - 0.000101 * t) +
            sin(3.0 * mRad) * 0.000289
        val omega = 125.04 - 1934.136 * t
        val lambda = (l0 + c) - 0.00569 - 0.00478 * sin(toRad(omega))
        val obliq0 = 23.0 + (26.0 + (21.448 - t * (46.815 + t * (0.00059 - t * 0.001813))) / 60.0) / 60.0
        val obliq = obliq0 + 0.00256 * cos(toRad(omega))
        val decl = asin(sin(toRad(obliq)) * sin(toRad(lambda)))

        val y = tan(toRad(obliq / 2.0)).let { it * it }
        val l0Rad = toRad(l0)
        val eqTime = 4.0 * toDeg(
            y * sin(2.0 * l0Rad) -
                2.0 * e * sin(mRad) +
                4.0 * e * y * sin(mRad) * cos(2.0 * l0Rad) -
                0.5 * y * y * sin(4.0 * l0Rad) -
                1.25 * e * e * sin(2.0 * mRad),
        )

        val latRad = toRad(latitude)
        val cosHa = (cos(toRad(ZENITH_DEG)) / (cos(latRad) * cos(decl))) - tan(latRad) * tan(decl)
        if (!cosHa.isFinite() || cosHa > 1.0 || cosHa < -1.0) return null
        val haDeg = toDeg(acos(cosHa))

        val solarNoon = 720.0 - 4.0 * longitude - eqTime + offsetMinutes
        return SolarPass(
            sunriseMin = solarNoon - 4.0 * haDeg,
            sunsetMin = solarNoon + 4.0 * haDeg,
        )
    }

    private fun normalizeMinute(minute: Double): Float {
        val wrapped = ((minute % MINUTES_PER_DAY) + MINUTES_PER_DAY) % MINUTES_PER_DAY
        return wrapped.toFloat()
    }

    private fun toRad(deg: Double): Double = deg * PI / 180.0
    private fun toDeg(rad: Double): Double = rad * 180.0 / PI
}

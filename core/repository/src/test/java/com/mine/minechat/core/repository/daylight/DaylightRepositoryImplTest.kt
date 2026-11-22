package com.mine.minechat.core.repository.daylight

import com.mine.minechat.core.model.DaylightSchedule
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Path
import java.time.LocalDate
import java.time.ZoneId

class DaylightRepositoryImplTest {

    @TempDir
    lateinit var tempDir: Path

    private class FakeLocationSource(
        var permitted: Boolean = false,
        var lastKnown: CoarseFix? = null,
        var fresh: CoarseFix? = null,
    ) : CoarseLocationSource {
        var freshCalls = 0
            private set

        override fun hasLocationPermission(): Boolean = permitted
        override fun lastKnownLocation(): CoarseFix? = if (permitted) lastKnown else null
        override suspend fun requestFreshLocation(): CoarseFix? {
            freshCalls += 1
            return if (permitted) fresh else null
        }
    }

    @Test
    fun withoutPermissionStaysDefaultSixAndEighteen() = runBlocking {
        val source = FakeLocationSource(permitted = false)
        val cache = DaylightCacheStore(tempDir.resolve("daylight_cache.json").toFile())
        val repo = DaylightRepositoryImpl(
            locationSource = source,
            cacheStore = cache,
            clock = { 1_000_000L },
            today = { LocalDate.of(2026, 6, 21) },
            zone = { ZoneId.of("Asia/Shanghai") },
            ioDispatcher = Dispatchers.Unconfined,
        )

        repo.refreshIfNeeded()

        assertEquals(DaylightSchedule.Default, repo.schedule.value)
        assertEquals(360f, repo.schedule.value.sunriseMinute)
        assertEquals(1080f, repo.schedule.value.sunsetMinute)
        assertFalse(repo.schedule.value.localized)
        assertEquals(0, source.freshCalls)
    }

    @Test
    fun usesLastKnownAndPersistsCacheThenRecalculatesOnDateRolloverWithoutFreshFix() = runBlocking {
        var nowMs = 10_000_000L
        var date = LocalDate.of(2026, 6, 21)
        val cacheFile = tempDir.resolve("daylight_cache.json").toFile()
        val source = FakeLocationSource(
            permitted = true,
            lastKnown = CoarseFix(latitude = 39.9042, longitude = 116.4074, timestampMillis = nowMs - 1_000L),
            fresh = CoarseFix(latitude = 39.9042, longitude = 116.4074, timestampMillis = nowMs),
        )
        val repo = DaylightRepositoryImpl(
            locationSource = source,
            cacheStore = DaylightCacheStore(cacheFile),
            clock = { nowMs },
            today = { date },
            zone = { ZoneId.of("Asia/Shanghai") },
            ioDispatcher = Dispatchers.Unconfined,
        )

        // 首次拿到 lastKnown，未满 24h 不主动触发 fresh
        repo.refreshIfNeeded()
        val summer = repo.schedule.value
        assertTrue(summer.localized)
        assertEquals(0, source.freshCalls)
        assertTrue(cacheFile.exists())

        // 2 小时后跨天（仍在 24h 内）：零定位请求，本地按新日期重算
        nowMs += 2L * 60 * 60 * 1000L
        date = LocalDate.of(2026, 12, 21)
        repo.refreshIfNeeded()
        val winter = repo.schedule.value
        assertTrue(winter.localized)
        assertEquals(0, source.freshCalls)
        assertNotEquals(summer.sunriseMinute, winter.sunriseMinute)
        assertTrue(winter.sunriseMinute > summer.sunriseMinute)

        // 满 24h 后才触发主动粗定位刷新
        nowMs += DaylightRepositoryImpl.LOCATION_REFRESH_INTERVAL_MS
        repo.refreshIfNeeded()
        assertEquals(1, source.freshCalls)
    }

    @Test
    fun crossCityLastKnownMoveUpdatesImmediately() = runBlocking {
        var nowMs = 50_000_000L
        val cacheFile = tempDir.resolve("daylight_cache.json").toFile()
        val source = FakeLocationSource(
            permitted = true,
            lastKnown = CoarseFix(39.90, 116.41, nowMs - 10_000L), // 北京
        )
        val repo = DaylightRepositoryImpl(
            locationSource = source,
            cacheStore = DaylightCacheStore(cacheFile),
            clock = { nowMs },
            today = { LocalDate.of(2026, 6, 21) },
            zone = { ZoneId.of("Asia/Shanghai") },
            ioDispatcher = Dispatchers.Unconfined,
        )

        repo.refreshIfNeeded()
        val beijing = repo.schedule.value

        // 1 小时后系统 lastKnown 落到乌鲁木齐（远超 30km）
        nowMs += 60L * 60 * 1000L
        source.lastKnown = CoarseFix(43.82, 87.62, nowMs)
        repo.refreshIfNeeded()
        val urumqi = repo.schedule.value

        assertEquals(0, source.freshCalls)
        assertTrue(urumqi.sunriseMinute > beijing.sunriseMinute + 90f)
    }

    @Test
    fun failureCooldownRespectedAndBypassedByForce() = runBlocking {
        var nowMs = 100_000_000L
        val source = FakeLocationSource(permitted = true, lastKnown = null, fresh = null)
        val repo = DaylightRepositoryImpl(
            locationSource = source,
            cacheStore = DaylightCacheStore(tempDir.resolve("daylight_cache.json").toFile()),
            clock = { nowMs },
            today = { LocalDate.of(2026, 6, 21) },
            zone = { ZoneId.of("Asia/Shanghai") },
            ioDispatcher = Dispatchers.Unconfined,
        )

        repo.refreshIfNeeded(force = false)
        assertEquals(1, source.freshCalls)
        assertEquals(DaylightSchedule.Default, repo.schedule.value)

        // 5 分钟内处于 15m 冷却期，不重复发请求
        nowMs += 5L * 60 * 1000L
        repo.refreshIfNeeded(force = false)
        assertEquals(1, source.freshCalls)

        // force=true 跳过冷却
        source.fresh = CoarseFix(31.23, 121.47, nowMs)
        repo.refreshIfNeeded(force = true)
        assertEquals(2, source.freshCalls)
        assertTrue(repo.schedule.value.localized)
    }

    @Test
    fun corruptCacheIgnoredAndPermissionRevocationResetsDefault() = runBlocking {
        val cacheFile: File = tempDir.resolve("daylight_cache.json").toFile()
        cacheFile.writeText("{corrupt json")

        val source = FakeLocationSource(
            permitted = true,
            lastKnown = CoarseFix(31.23, 121.47, 10_000L),
        )
        val repo = DaylightRepositoryImpl(
            locationSource = source,
            cacheStore = DaylightCacheStore(cacheFile),
            clock = { 20_000L },
            today = { LocalDate.of(2026, 6, 21) },
            zone = { ZoneId.of("Asia/Shanghai") },
            ioDispatcher = Dispatchers.Unconfined,
        )

        repo.refreshIfNeeded()
        assertTrue(repo.schedule.value.localized)

        // 用户在系统设置撤销权限：清缓存并回退 06:00 / 18:00
        source.permitted = false
        repo.refreshIfNeeded()
        assertEquals(DaylightSchedule.Default, repo.schedule.value)
        assertFalse(cacheFile.exists())
    }
}

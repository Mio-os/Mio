package com.mine.minechat.core.repository.daylight

import com.mine.minechat.core.domain.daylight.SolarCalculator
import com.mine.minechat.core.domain.repository.DaylightRepository
import com.mine.minechat.core.model.DaylightSchedule
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId

// 昼夜日出日落仓库实现：系统粗定位 + cacheDir 派生缓存 + 本地 NOAA 天文重算。
// 周期：定位 24h 刷新一次（期间先查零功耗 lastKnown，跨城 >30km 立即更新）；跨天零网络重算；失败 15m 冷却。
internal class DaylightRepositoryImpl(
    private val locationSource: CoarseLocationSource,
    private val cacheStore: DaylightCacheStore,
    private val clock: () -> Long = System::currentTimeMillis,
    private val today: () -> LocalDate = LocalDate::now,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : DaylightRepository {

    private val _schedule = MutableStateFlow(DaylightSchedule.Default)
    override val schedule: StateFlow<DaylightSchedule> = _schedule.asStateFlow()

    private val refreshMutex = Mutex()
    private var cachedLocation: CachedCoarseLocation? = null
    private var cacheLoaded: Boolean = false
    private var lastAttemptFailedAt: Long = 0L
    private var lastComputedDate: LocalDate? = null

    override fun hasLocationPermission(): Boolean = locationSource.hasLocationPermission()

    override suspend fun refreshIfNeeded(force: Boolean) {
        withContext(ioDispatcher) {
            refreshMutex.withLock {
                if (!locationSource.hasLocationPermission()) {
                    resetToDefault()
                    return@withLock
                }

                ensureCacheLoaded()
                adoptLastKnownIfNewer()

                val now = clock()
                val existing = cachedLocation
                val cacheExpired = existing == null || (now - existing.updatedAtMillis) >= LOCATION_REFRESH_INTERVAL_MS
                val inCooldown = !force && lastAttemptFailedAt > 0L && (now - lastAttemptFailedAt) < FAILURE_COOLDOWN_MS

                if ((force || cacheExpired) && !inCooldown) {
                    val fresh = locationSource.requestFreshLocation()
                    if (fresh != null) {
                        persistAndApply(fresh.latitude, fresh.longitude, updatedAtMillis = now)
                        lastAttemptFailedAt = 0L
                    } else {
                        lastAttemptFailedAt = now
                    }
                }

                recomputeForTodayIfNeeded()
            }
        }
    }

    private fun resetToDefault() {
        cachedLocation = null
        cacheLoaded = true
        lastAttemptFailedAt = 0L
        lastComputedDate = null
        cacheStore.clear()
        _schedule.value = DaylightSchedule.Default
    }

    private fun ensureCacheLoaded() {
        if (cacheLoaded) return
        cachedLocation = cacheStore.read()
        cacheLoaded = true
        cachedLocation?.let { applySchedule(it) }
    }

    // 零功耗检查系统最近一次定位：无缓存直接采用；已有缓存仅在跨城（≥30km）且更新时采用。
    private fun adoptLastKnownIfNewer() {
        val lastKnown = locationSource.lastKnownLocation() ?: return
        val lat = SolarCalculator.roundCoarseCoordinate(lastKnown.latitude)
        val lon = SolarCalculator.roundCoarseCoordinate(lastKnown.longitude)
        val current = cachedLocation
        val shouldAdopt = when {
            current == null -> true
            lastKnown.timestampMillis > current.updatedAtMillis &&
                SolarCalculator.haversineKm(current.latitude, current.longitude, lat, lon) >= SIGNIFICANT_MOVE_KM -> true
            else -> false
        }
        if (shouldAdopt) {
            persistAndApply(lat, lon, updatedAtMillis = lastKnown.timestampMillis)
        }
    }

    private fun persistAndApply(latitude: Double, longitude: Double, updatedAtMillis: Long) {
        val rounded = CachedCoarseLocation(
            latitude = SolarCalculator.roundCoarseCoordinate(latitude),
            longitude = SolarCalculator.roundCoarseCoordinate(longitude),
            updatedAtMillis = updatedAtMillis,
        )
        cachedLocation = rounded
        cacheStore.write(rounded)
        applySchedule(rounded)
    }

    private fun recomputeForTodayIfNeeded() {
        val loc = cachedLocation ?: run {
            _schedule.value = DaylightSchedule.Default
            lastComputedDate = null
            return
        }
        val currentDate = today()
        if (lastComputedDate != currentDate || !_schedule.value.localized) {
            applySchedule(loc, currentDate)
        }
    }

    private fun applySchedule(loc: CachedCoarseLocation, date: LocalDate = today()) {
        val computed = SolarCalculator.calculate(
            date = date,
            latitude = loc.latitude,
            longitude = loc.longitude,
            zone = zone(),
        )
        _schedule.value = computed ?: DaylightSchedule.Default
        lastComputedDate = date
    }

    internal companion object {
        const val LOCATION_REFRESH_INTERVAL_MS = 24L * 60L * 60L * 1000L
        const val FAILURE_COOLDOWN_MS = 15L * 60L * 1000L
        const val SIGNIFICANT_MOVE_KM = 30.0
    }
}

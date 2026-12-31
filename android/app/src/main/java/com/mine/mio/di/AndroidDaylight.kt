package com.mine.mio.di

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Looper
import androidx.annotation.RequiresApi
import com.mine.mio.core.domain.daylight.SolarCalculator
import com.mine.mio.core.domain.repository.DaylightRepository
import com.mine.mio.core.model.DaylightSchedule
import com.mine.mio.core.model.log.MineLog
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import kotlin.coroutines.resume
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

internal data class CoarseFix(
    val latitude: Double,
    val longitude: Double,
    val timestampMillis: Long,
)

internal interface CoarseLocationSource {
    fun hasLocationPermission(): Boolean
    fun lastKnownLocation(): CoarseFix?
    suspend fun requestFreshLocation(): CoarseFix?
}

@Serializable
internal data class CachedCoarseLocation(
    val latitude: Double,
    val longitude: Double,
    val updatedAtMillis: Long,
)

internal class DaylightCacheStore(private val file: File) {
    private val json = Json { ignoreUnknownKeys = true }

    fun read(): CachedCoarseLocation? {
        if (!file.exists()) return null
        return runCatching {
            val decoded = json.decodeFromString<CachedCoarseLocation>(file.readText())
            if (decoded.latitude in -90.0..90.0 && decoded.longitude in -180.0..180.0) decoded else null
        }.getOrNull()
    }

    fun write(location: CachedCoarseLocation) {
        runCatching {
            file.parentFile?.mkdirs()
            val encoded = json.encodeToString(CachedCoarseLocation.serializer(), location)
            val tmp = File(file.parentFile, "${file.name}.tmp")
            try {
                tmp.writeText(encoded)
                if (!tmp.renameTo(file)) {
                    file.writeText(encoded)
                }
            } finally {
                if (tmp.exists()) runCatching { tmp.delete() }
            }
        }
    }

    fun clear() {
        runCatching { if (file.exists()) file.delete() }
    }
}

// 原生 LocationManager 粗定位适配（零 GMS 依赖）：优先 FUSED / NETWORK，超时即放弃，不阻塞调用方。
internal class AndroidCoarseLocationSource(
    private val context: Context,
) : CoarseLocationSource {

    private val locationManager: LocationManager?
        get() = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager

    override fun hasLocationPermission(): Boolean {
        val coarse = context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        val fine = context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        return coarse || fine
    }

    @SuppressLint("MissingPermission")
    override fun lastKnownLocation(): CoarseFix? {
        if (!hasLocationPermission()) return null
        val manager = locationManager ?: return null
        val candidates = passiveProviders().mapNotNull { provider ->
            runCatching { manager.getLastKnownLocation(provider) }.getOrNull()
        }
        val freshest = candidates.maxByOrNull { it.time } ?: return null
        return freshest.toCoarseFix()
    }

    @SuppressLint("MissingPermission")
    override suspend fun requestFreshLocation(): CoarseFix? {
        if (!hasLocationPermission()) return null
        val manager = locationManager ?: return null
        val provider = pickActiveProvider(manager) ?: return null
        return withTimeoutOrNull(LOCATION_TIMEOUT_MS) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                requestApi30(manager, provider)
            } else {
                requestLegacy(manager, provider)
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.R)
    @SuppressLint("MissingPermission")
    private suspend fun requestApi30(manager: LocationManager, provider: String): CoarseFix? =
        suspendCancellableCoroutine { cont ->
            val signal = CancellationSignal()
            cont.invokeOnCancellation { signal.cancel() }
            runCatching {
                manager.getCurrentLocation(provider, signal, context.mainExecutor) { location ->
                    if (cont.isActive) cont.resume(location?.toCoarseFix())
                }
            }.onFailure { error ->
                MineLog.w(TAG, "粗定位请求失败（API30+ provider=$provider）", error)
                if (cont.isActive) cont.resume(null)
            }
        }

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    private suspend fun requestLegacy(manager: LocationManager, provider: String): CoarseFix? =
        suspendCancellableCoroutine { cont ->
            val listener = object : LocationListener {
                override fun onLocationChanged(location: Location) {
                    if (cont.isActive) cont.resume(location.toCoarseFix())
                }

                override fun onProviderDisabled(provider: String) {
                    if (cont.isActive) cont.resume(null)
                }

                override fun onProviderEnabled(provider: String) = Unit

                @Deprecated("Android legacy callback")
                override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
            }
            cont.invokeOnCancellation {
                runCatching { manager.removeUpdates(listener) }
            }
            runCatching {
                manager.requestSingleUpdate(provider, listener, Looper.getMainLooper())
            }.onFailure { error ->
                MineLog.w(TAG, "粗定位请求失败（legacy provider=$provider）", error)
                if (cont.isActive) cont.resume(null)
            }
        }

    private fun passiveProviders(): List<String> = buildList {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) add(LocationManager.FUSED_PROVIDER)
        add(LocationManager.NETWORK_PROVIDER)
        add(LocationManager.PASSIVE_PROVIDER)
        add(LocationManager.GPS_PROVIDER)
    }

    private fun pickActiveProvider(manager: LocationManager): String? {
        val preferred = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) add(LocationManager.FUSED_PROVIDER)
            add(LocationManager.NETWORK_PROVIDER)
            add(LocationManager.GPS_PROVIDER)
        }
        return preferred.firstOrNull { provider ->
            runCatching { manager.isProviderEnabled(provider) }.getOrDefault(false)
        }
    }

    private fun Location.toCoarseFix(): CoarseFix? {
        if (!latitude.isFinite() || !longitude.isFinite()) return null
        val ts = if (time > 0L) time else System.currentTimeMillis()
        return CoarseFix(latitude = latitude, longitude = longitude, timestampMillis = ts)
    }

    private companion object {
        const val TAG = "DaylightLocation"
        const val LOCATION_TIMEOUT_MS = 5_000L
    }
}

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

    private companion object {
        const val LOCATION_REFRESH_INTERVAL_MS = 24L * 60L * 60L * 1000L
        const val FAILURE_COOLDOWN_MS = 15L * 60L * 1000L
        const val SIGNIFICANT_MOVE_KM = 30.0
    }
}

package dev.statuscraft.oneui9.overlay

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import androidx.core.content.ContextCompat
import dev.statuscraft.oneui9.model.WeatherBadgeConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

data class LiveWeatherSnapshot(
    val tempC: Float = 22f,
    val condition: String = "partly_cloudy",
    val locationName: String = "",
    val updatedAtMs: Long = 0L,
    val isFetching: Boolean = false,
    val lastError: String = "",
    val hasLiveData: Boolean = false
)

data class GeocodedCity(
    val latitude: Double,
    val longitude: Double,
    val displayName: String
)

object LiveWeatherRepository {
    private const val PREFS_NAME = "statuscraft_weather_cache"
    private const val KEY_TEMP_C = "temp_c"
    private const val KEY_CONDITION = "condition"
    private const val KEY_LOCATION_NAME = "location_name"
    private const val KEY_UPDATED_AT = "updated_at"
    private const val KEY_HAS_LIVE = "has_live"
    private const val KEY_LAST_LAT = "last_lat"
    private const val KEY_LAST_LON = "last_lon"

    private val executor = Executors.newSingleThreadExecutor()
    private val listeners = CopyOnWriteArraySet<() -> Unit>()
    private val _stateFlow = MutableStateFlow(LiveWeatherSnapshot())
    val stateFlow: StateFlow<LiveWeatherSnapshot> = _stateFlow

    val current: LiveWeatherSnapshot
        get() = _stateFlow.value

    @Volatile
    private var loadedFromDisk = false

    fun addListener(listener: () -> Unit) {
        listeners.add(listener)
    }

    fun removeListener(listener: () -> Unit) {
        listeners.remove(listener)
    }

    private fun notifyListeners() {
        listeners.forEach { cb ->
            try {
                cb()
            } catch (_: Throwable) {
            }
        }
    }

    fun ensureLoaded(context: Context) {
        if (loadedFromDisk) return
        synchronized(this) {
            if (loadedFromDisk) return
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val hasLive = prefs.getBoolean(KEY_HAS_LIVE, false)
            if (hasLive) {
                _stateFlow.value = LiveWeatherSnapshot(
                    tempC = prefs.getFloat(KEY_TEMP_C, 22f),
                    condition = prefs.getString(KEY_CONDITION, "partly_cloudy") ?: "partly_cloudy",
                    locationName = prefs.getString(KEY_LOCATION_NAME, "") ?: "",
                    updatedAtMs = prefs.getLong(KEY_UPDATED_AT, 0L),
                    isFetching = false,
                    lastError = "",
                    hasLiveData = true
                )
            }
            loadedFromDisk = true
        }
    }

    fun hasLocationPermission(context: Context): Boolean {
        val coarse = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val fine = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        return coarse || fine
    }

    fun wmoCodeToCondition(code: Int, isDay: Boolean): String = when {
        code == 0 -> if (isDay) "clear_day" else "clear_night"
        code == 1 || code == 2 -> if (isDay) "partly_cloudy" else "partly_cloudy_night"
        code == 3 -> "cloudy"
        code == 45 || code == 48 -> "fog"
        code in 51..67 || code in 80..82 -> "rain"
        code in 71..77 || code in 85..86 -> "snow"
        code >= 95 -> "storm"
        else -> if (isDay) "partly_cloudy" else "partly_cloudy_night"
    }

    fun geocodeCityAsync(query: String, onDone: (Result<GeocodedCity>) -> Unit) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            onDone(Result.failure(IllegalArgumentException("Enter a city name or ZIP code.")))
            return
        }
        executor.execute {
            val result = runCatching { geocodeCityBlocking(trimmed) }
            onDone(result)
        }
    }

    fun fetchWeather(
        context: Context,
        weatherCfg: WeatherBadgeConfig,
        force: Boolean = false,
        onDone: ((Result<LiveWeatherSnapshot>) -> Unit)? = null
    ) {
        val appCtx = context.applicationContext
        ensureLoaded(appCtx)
        val snapNow = _stateFlow.value
        val minAgeMs = (weatherCfg.refreshIntervalMinutes.coerceIn(15, 120) * 60_000L) - 15_000L
        if (!force && snapNow.hasLiveData && (System.currentTimeMillis() - snapNow.updatedAtMs) < minAgeMs) {
            onDone?.invoke(Result.success(snapNow))
            return
        }

        executor.execute {
            _stateFlow.value = _stateFlow.value.copy(isFetching = true, lastError = "")
            val result = runCatching {
                val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                val (lat, lon, locLabel) = if (weatherCfg.locationMode == "manual") {
                    when {
                        weatherCfg.latitude != null && weatherCfg.longitude != null -> {
                            Triple(
                                weatherCfg.latitude,
                                weatherCfg.longitude,
                                weatherCfg.resolvedLocationName.ifBlank { weatherCfg.manualCity.ifBlank { "Manual Location" } }
                            )
                        }
                        weatherCfg.manualCity.isNotBlank() -> {
                            val geo = geocodeCityBlocking(weatherCfg.manualCity.trim())
                            Triple(geo.latitude, geo.longitude, geo.displayName)
                        }
                        else -> error("Enter a city or ZIP code in Manual Location.")
                    }
                } else {
                    val detected = resolveCoarseLocationBlocking(appCtx)
                    if (detected != null) {
                        val areaName = reverseGeocodeLabel(appCtx, detected.first, detected.second)
                            ?: "Current Area"
                        Triple(detected.first, detected.second, areaName)
                    } else if (weatherCfg.latitude != null && weatherCfg.longitude != null) {
                        Triple(
                            weatherCfg.latitude,
                            weatherCfg.longitude,
                            weatherCfg.resolvedLocationName.ifBlank { "Saved Location" }
                        )
                    } else if (prefs.contains(KEY_LAST_LAT) && prefs.contains(KEY_LAST_LON)) {
                        val savedLat = prefs.getString(KEY_LAST_LAT, null)?.toDoubleOrNull()
                        val savedLon = prefs.getString(KEY_LAST_LON, null)?.toDoubleOrNull()
                        if (savedLat != null && savedLon != null) {
                            Triple(
                                savedLat,
                                savedLon,
                                prefs.getString(KEY_LOCATION_NAME, "Last Area") ?: "Last Area"
                            )
                        } else {
                            error("Location unavailable — grant Location permission or switch to Manual City.")
                        }
                    } else {
                        error("Location unavailable — grant Location permission or switch to Manual City.")
                    }
                }

                val urlStr = String.format(
                    Locale.US,
                    "https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f&current=temperature_2m,weather_code,is_day&timezone=auto",
                    lat,
                    lon
                )
                val body = httpGetString(urlStr)
                val root = JSONObject(body)
                val currentObj = root.optJSONObject("current")
                    ?: error("Weather API returned no current forecast.")
                val tempC = currentObj.optDouble("temperature_2m", 22.0).toFloat()
                val wmo = currentObj.optInt("weather_code", 2)
                val isDay = currentObj.optInt("is_day", 1) == 1
                val condition = wmoCodeToCondition(wmo, isDay)
                val nowMs = System.currentTimeMillis()

                prefs.edit()
                    .putFloat(KEY_TEMP_C, tempC)
                    .putString(KEY_CONDITION, condition)
                    .putString(KEY_LOCATION_NAME, locLabel)
                    .putLong(KEY_UPDATED_AT, nowMs)
                    .putBoolean(KEY_HAS_LIVE, true)
                    .putString(KEY_LAST_LAT, lat.toString())
                    .putString(KEY_LAST_LON, lon.toString())
                    .apply()

                LiveWeatherSnapshot(
                    tempC = tempC,
                    condition = condition,
                    locationName = locLabel,
                    updatedAtMs = nowMs,
                    isFetching = false,
                    lastError = "",
                    hasLiveData = true
                )
            }

            result.fold(
                onSuccess = { snap ->
                    _stateFlow.value = snap
                    notifyListeners()
                    onDone?.invoke(Result.success(snap))
                },
                onFailure = { err ->
                    _stateFlow.value = _stateFlow.value.copy(
                        isFetching = false,
                        lastError = err.message ?: "Weather refresh failed"
                    )
                    onDone?.invoke(Result.failure(err))
                }
            )
        }
    }

    private fun geocodeCityBlocking(query: String): GeocodedCity {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val url = "https://geocoding-api.open-meteo.com/v1/search?name=$encoded&count=1&language=en&format=json"
        val body = httpGetString(url)
        val root = JSONObject(body)
        val results = root.optJSONArray("results")
        if (results == null || results.length() == 0) {
            error("No matching city or ZIP found for '$query'.")
        }
        val first = results.getJSONObject(0)
        val lat = first.getDouble("latitude")
        val lon = first.getDouble("longitude")
        val name = first.optString("name", query)
        val admin1 = first.optString("admin1", "")
        val countryCode = first.optString("country_code", "")
        val label = buildString {
            append(name)
            if (admin1.isNotBlank() && !admin1.equals(name, ignoreCase = true)) {
                append(", ")
                append(admin1)
            } else if (countryCode.isNotBlank()) {
                append(", ")
                append(countryCode)
            }
        }
        return GeocodedCity(latitude = lat, longitude = lon, displayName = label)
    }

    @SuppressLint("MissingPermission")
    private fun resolveCoarseLocationBlocking(context: Context): Pair<Double, Double>? {
        if (!hasLocationPermission(context)) return null
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
        val candidates = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            candidates.add(LocationManager.FUSED_PROVIDER)
        }
        candidates.add(LocationManager.NETWORK_PROVIDER)
        candidates.add(LocationManager.PASSIVE_PROVIDER)
        candidates.add(LocationManager.GPS_PROVIDER)

        var best: Location? = null
        for (provider in candidates) {
            val loc = try {
                if (lm.isProviderEnabled(provider) || provider == LocationManager.PASSIVE_PROVIDER) {
                    lm.getLastKnownLocation(provider)
                } else {
                    null
                }
            } catch (_: Throwable) {
                null
            }
            if (loc != null && (best == null || loc.time > best.time)) {
                best = loc
            }
        }
        if (best != null) {
            return best.latitude to best.longitude
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val activeProvider = candidates.firstOrNull { provider ->
                try {
                    provider != LocationManager.PASSIVE_PROVIDER && lm.isProviderEnabled(provider)
                } catch (_: Throwable) {
                    false
                }
            } ?: return null
            val ref = AtomicReference<Location?>(null)
            val latch = CountDownLatch(1)
            val signal = CancellationSignal()
            try {
                lm.getCurrentLocation(activeProvider, signal, { r -> r.run() }) { loc ->
                    ref.set(loc)
                    latch.countDown()
                }
                latch.await(5, TimeUnit.SECONDS)
                signal.cancel()
            } catch (_: Throwable) {
            }
            val fresh = ref.get()
            if (fresh != null) {
                return fresh.latitude to fresh.longitude
            }
        }
        return null
    }

    @Suppress("DEPRECATION")
    private fun reverseGeocodeLabel(context: Context, lat: Double, lon: Double): String? {
        if (!Geocoder.isPresent()) return null
        return try {
            val geocoder = Geocoder(context, Locale.getDefault())
            val list = geocoder.getFromLocation(lat, lon, 1)
            val addr = list?.firstOrNull() ?: return null
            val city = addr.locality ?: addr.subAdminArea ?: addr.adminArea ?: return null
            val state = addr.adminArea
            if (!state.isNullOrBlank() && !state.equals(city, ignoreCase = true)) {
                "$city, $state"
            } else {
                city
            }
        } catch (_: Throwable) {
            null
        }
    }

    private val ALLOWED_WEATHER_HOSTS = setOf(
        "api.open-meteo.com",
        "geocoding-api.open-meteo.com"
    )

    private fun httpGetString(urlString: String): String {
        val parsed = URL(urlString)
        val host = parsed.host?.lowercase(Locale.US).orEmpty()
        if (!parsed.protocol.equals("https", ignoreCase = true) || host !in ALLOWED_WEATHER_HOSTS) {
            throw IllegalArgumentException("Blocked non-allowlisted weather endpoint.")
        }
        val conn = (parsed.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 9000
            readTimeout = 9000
            instanceFollowRedirects = false
            setRequestProperty("User-Agent", "StatusCraftStudio/1.0")
            setRequestProperty("Accept", "application/json")
        }
        return try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val maxChars = 256 * 1024
            val body = stream?.let { s ->
                val sb = StringBuilder()
                BufferedReader(InputStreamReader(s, Charsets.UTF_8)).use { reader ->
                    val buf = CharArray(4096)
                    while (true) {
                        val n = reader.read(buf)
                        if (n <= 0) break
                        if (sb.length + n > maxChars) {
                            throw IllegalStateException("Weather response exceeded 256 KB limit")
                        }
                        sb.append(buf, 0, n)
                    }
                }
                sb.toString()
            }.orEmpty()
            if (code !in 200..299) {
                error("HTTP $code from weather service")
            }
            body
        } finally {
            conn.disconnect()
        }
    }
}

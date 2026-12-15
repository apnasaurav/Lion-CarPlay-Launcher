package com.liondrive.launcher

import android.content.Context
import android.location.Address
import android.location.Geocoder
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.annotation.DrawableRes
import org.json.JSONObject
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/**
 * Single zero-key Open-Meteo API client using HttpURLConnection and org.json.
 * Resolves city/locality via Android Geocoder -> HTTP reverse-geocode fallback -> GPS coords.
 */
class WeatherService(
    private val context: Context,
    private val prefs: PrefsManager,
    private val executor: ExecutorService = Executors.newSingleThreadExecutor(),
    private val openConnection: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection }
) {

    data class HourlyForecastSlot(
        val timeLabel: String,
        val temperatureC: Int,
        val weatherCode: Int,
        val isDay: Boolean
    )

    data class WeatherSnapshot(
        val temperatureC: Double,
        val windSpeedKmh: Double,
        val humidityPercent: Int,
        val weatherCode: Int,
        val isDay: Boolean,
        val uvLabel: String,
        val locality: String,
        val hourlySlots: List<HourlyForecastSlot>,
        val timestampMs: Long
    )

    private val mainHandler = Handler(Looper.getMainLooper())

    var isFetching = false
        private set
    private var retryAfterMs = 0L

    fun shouldRefresh(nowMs: Long = System.currentTimeMillis()): Boolean {
        if (isFetching || SystemClock.elapsedRealtime() < retryAfterMs) return false
        val cached = prefs.getCachedWeatherJson() ?: return true
        if (cached.locality.isBlank() || cached.locality.equals("LOCAL AREA", ignoreCase = true)) {
            return true
        }
        return (nowMs - cached.timestampMs) >= REFRESH_INTERVAL_MS
    }

    fun getCachedSnapshot(): WeatherSnapshot? {
        val cached = prefs.getCachedWeatherJson() ?: return null
        val displayLocality = cached.locality.takeIf {
            it.isNotBlank() && !it.equals("LOCAL AREA", ignoreCase = true)
        } ?: formatCoords(cached.latitude, cached.longitude)
        return parseSnapshot(cached.rawJson, displayLocality, cached.timestampMs)
    }

    fun fetchWeather(
        latitude: Double,
        longitude: Double,
        force: Boolean = false,
        onResult: (WeatherSnapshot?) -> Unit
    ) {
        if (isFetching) return
        if (!force && !shouldRefresh()) {
            onResult(getCachedSnapshot())
            return
        }
        isFetching = true

        executor.execute {
            var snapshot: WeatherSnapshot? = null
            var connection: HttpURLConnection? = null
            try {
                val urlString = String.format(
                    Locale.US,
                    "https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f" +
                        "&current=temperature_2m,relative_humidity_2m,weather_code,wind_speed_10m" +
                        "&hourly=temperature_2m,weather_code&daily=uv_index_max&forecast_days=1&timezone=auto",
                    latitude,
                    longitude
                )
                connection = openConnection(URL(urlString)).apply {
                    requestMethod = "GET"
                    connectTimeout = 8000
                    readTimeout = 8000
                    setRequestProperty("Accept", "application/json")
                }

                val responseCode = connection.responseCode
                if (responseCode in 200..299) {
                    val body = BufferedReader(InputStreamReader(connection.inputStream)).use {
                        it.readText()
                    }
                    val locality = resolveLocalityWithFallbacks(latitude, longitude)
                    val ts = System.currentTimeMillis()
                    snapshot = parseSnapshot(body, locality, ts)
                    if (snapshot != null) {
                        prefs.saveCachedWeatherJson(
                            PrefsManager.CachedWeatherJson(
                                rawJson = body,
                                locality = locality,
                                timestampMs = ts,
                                latitude = latitude,
                                longitude = longitude
                            )
                        )
                    } else {
                        Log.w(TAG, "Weather response did not contain a usable forecast")
                    }
                } else {
                    Log.w(TAG, "Weather request returned HTTP $responseCode")
                }
            } catch (error: IOException) {
                Log.w(TAG, "Weather service unavailable: ${error.javaClass.simpleName}")
            } catch (_: SecurityException) {
                Log.w(TAG, "Weather request blocked by Android")
            } finally {
                connection?.disconnect()
            }

            mainHandler.post {
                isFetching = false
                if (executor.isShutdown) return@post
                // A failed request must not be retried on every 500 ms GPS update.
                retryAfterMs = if (snapshot == null) SystemClock.elapsedRealtime() + RETRY_INTERVAL_MS else 0L
                onResult(snapshot ?: getCachedSnapshot())
            }
        }
    }

    fun shutdown() {
        executor.shutdownNow()
    }

    private fun resolveLocalityWithFallbacks(latitude: Double, longitude: Double): String {
        resolveAndroidGeocoder(latitude, longitude)?.let { return it }
        resolveHttpReverseGeocode(latitude, longitude)?.let { return it }
        val cachedValid = prefs.getCachedWeatherJson()?.locality?.takeIf {
            it.isNotBlank() && !it.equals("LOCAL AREA", ignoreCase = true)
        }
        return cachedValid ?: formatCoords(latitude, longitude)
    }

    private fun resolveAndroidGeocoder(latitude: Double, longitude: Double): String? {
        if (!Geocoder.isPresent()) return null
        val geocoder = Geocoder(context, Locale.getDefault())
        return try {
            val addresses: List<Address>? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                var result: List<Address>? = null
                val latch = CountDownLatch(1)
                geocoder.getFromLocation(latitude, longitude, 1) { list ->
                    result = list
                    latch.countDown()
                }
                latch.await(3, TimeUnit.SECONDS)
                result
            } else {
                @Suppress("DEPRECATION")
                geocoder.getFromLocation(latitude, longitude, 1)
            }

            val addr = addresses?.firstOrNull() ?: return null
            val primary = addr.locality ?: addr.subAdminArea ?: addr.adminArea ?: addr.countryName
            val secondary = addr.subLocality?.takeIf {
                it.isNotBlank() && !it.equals(primary, ignoreCase = true)
            }
            when {
                primary != null && secondary != null -> "$primary / $secondary"
                primary != null -> primary
                else -> null
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun resolveHttpReverseGeocode(latitude: Double, longitude: Double): String? {
        return try {
            val urlString = String.format(
                Locale.US,
                "https://api.bigdatacloud.net/data/reverse-geocode-client?latitude=%.4f&longitude=%.4f&localityLanguage=en",
                latitude,
                longitude
            )
            val conn = openConnection(URL(urlString)).apply {
                requestMethod = "GET"
                connectTimeout = 4500
                readTimeout = 4500
                setRequestProperty("Accept", "application/json")
            }
            val code = conn.responseCode
            val result = if (code in 200..299) {
                val jsonText = BufferedReader(InputStreamReader(conn.inputStream)).use { it.readText() }
                val json = JSONObject(jsonText)
                val city = json.optString("city", "").trim()
                val locality = json.optString("locality", "").trim()
                val region = json.optString("principalSubdivision", "").trim()
                when {
                    city.isNotEmpty() && locality.isNotEmpty() && !city.equals(locality, ignoreCase = true) ->
                        "$city / $locality"
                    city.isNotEmpty() -> city
                    locality.isNotEmpty() -> locality
                    region.isNotEmpty() -> region
                    else -> null
                }
            } else {
                null
            }
            conn.disconnect()
            result
        } catch (_: Exception) {
            null
        }
    }

    private fun parseSnapshot(
        rawJson: String,
        locality: String,
        timestampMs: Long
    ): WeatherSnapshot? {
        return try {
            val root = JSONObject(rawJson)
            val current = root.getJSONObject("current")
            val tempC = current.getDouble("temperature_2m")
            val humidity = current.optInt("relative_humidity_2m", 0)
            val weatherCode = current.optInt("weather_code", 0)
            val windSpeed = current.optDouble("wind_speed_10m", 0.0)
            val currentHour = extractHour(current.optString("time", ""))
                ?: Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
            val isDay = currentHour in 6..18

            val daily = root.optJSONObject("daily")
            val uvArray = daily?.optJSONArray("uv_index_max")
            val uvValue = if (uvArray != null && uvArray.length() > 0) {
                uvArray.optDouble(0, 0.0)
            } else {
                0.0
            }

            val hourlySlots = parseHourlySlots(
                hourly = root.optJSONObject("hourly"),
                currentHour = currentHour,
                fallbackCode = weatherCode
            )

            WeatherSnapshot(
                temperatureC = tempC,
                windSpeedKmh = windSpeed,
                humidityPercent = humidity,
                weatherCode = weatherCode,
                isDay = isDay,
                uvLabel = formatUvIndex(uvValue),
                locality = locality,
                hourlySlots = hourlySlots,
                timestampMs = timestampMs
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun parseHourlySlots(
        hourly: JSONObject?,
        currentHour: Int,
        fallbackCode: Int
    ): List<HourlyForecastSlot> {
        if (hourly == null) return emptyList()
        val times = hourly.optJSONArray("time") ?: return emptyList()
        val temps = hourly.optJSONArray("temperature_2m") ?: return emptyList()
        val codes = hourly.optJSONArray("weather_code")
        val count = minOf(times.length(), temps.length())
        if (count == 0) return emptyList()

        val pickedIndices = ArrayList<Int>(3)
        for (i in 0 until count) {
            val h = extractHour(times.optString(i, "")) ?: continue
            if (h > currentHour && h % 3 == 0) {
                pickedIndices.add(i)
                if (pickedIndices.size == 3) break
            }
        }

        if (pickedIndices.size < 3) {
            pickedIndices.clear()
            for (i in 0 until count) {
                val h = extractHour(times.optString(i, "")) ?: continue
                if (h > currentHour) {
                    pickedIndices.add(i)
                    if (pickedIndices.size == 3) break
                }
            }
        }

        if (pickedIndices.isEmpty()) {
            val start = (count - 3).coerceAtLeast(0)
            for (i in start until count) {
                pickedIndices.add(i)
            }
        }

        return pickedIndices.take(3).map { idx ->
            val timeIso = times.optString(idx, "")
            val hhMm = if (timeIso.length >= 16) timeIso.substring(11, 16) else "--:--"
            val hour = extractHour(timeIso) ?: 12
            val code = if (codes != null && idx < codes.length()) {
                codes.optInt(idx, fallbackCode)
            } else {
                fallbackCode
            }
            HourlyForecastSlot(
                timeLabel = hhMm,
                temperatureC = temps.optDouble(idx, 0.0).roundToInt(),
                weatherCode = code,
                isDay = hour in 6..18
            )
        }
    }

    private fun extractHour(isoTime: String): Int? {
        val tIndex = isoTime.indexOf('T')
        if (tIndex < 0 || isoTime.length < tIndex + 3) return null
        return isoTime.substring(tIndex + 1, tIndex + 3).toIntOrNull()
    }

    private fun formatCoords(latitude: Double, longitude: Double): String {
        return String.format(Locale.US, "%.2f°, %.2f°", latitude, longitude)
    }

    companion object {
        private const val TAG = "WeatherService"
        private const val RETRY_INTERVAL_MS = 60_000L
        const val REFRESH_INTERVAL_MS = 30L * 60L * 1000L

        fun formatUvIndex(uvMax: Double): String {
            return when {
                uvMax < 3.0 -> "LOW"
                uvMax < 6.0 -> "MOD"
                uvMax < 8.0 -> "HIGH"
                else -> "V.HIGH"
            }
        }

        fun describeWeatherCode(code: Int): String {
            return when (code) {
                0 -> "CLEAR SKY"
                1 -> "MAINLY CLEAR"
                2 -> "PARTLY CLOUDY"
                3 -> "CLOUDY"
                45, 48 -> "FOGGY"
                51, 53, 55, 56, 57 -> "DRIZZLE"
                61, 63, 65, 66, 67 -> "RAIN"
                71, 73, 75, 77 -> "SNOW"
                80, 81, 82 -> "RAIN SHOWERS"
                85, 86 -> "SNOW SHOWERS"
                95, 96, 99 -> "THUNDERSTORM"
                else -> "FAIR"
            }
        }

        @DrawableRes
        fun iconForWeatherCode(code: Int, isDay: Boolean): Int {
            return when (code) {
                0, 1 -> if (isDay) R.drawable.ic_weather_clear else R.drawable.ic_weather_clear_night
                2 -> R.drawable.ic_weather_partly_cloudy
                3 -> R.drawable.ic_weather_cloudy
                45, 48 -> R.drawable.ic_weather_fog
                51, 53, 55, 56, 57, 61, 63, 65, 66, 67, 80, 81, 82 -> R.drawable.ic_weather_rain
                71, 73, 75, 77, 85, 86 -> R.drawable.ic_weather_snow
                95, 96, 99 -> R.drawable.ic_weather_storm
                else -> R.drawable.ic_weather_clear
            }
        }
    }
}
